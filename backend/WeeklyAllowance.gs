/**
 * Family Allowance Manager — Minimal Bound Weekly Trigger Script
 *
 * Paste into Extensions -> Apps Script in your family Google Sheet.
 * No Web App (doGet/doPost) is used or required.
 *
 * Setup:
 *   1. Run `runManualDryCheck()` once to authorize and preview candidates.
 *   2. Run `installDailyTrigger()` once to schedule the daily check
 *      (defaults to 00:00 in the family timezone; Sunday = ISO day 7).
 */

const SHEET_SETTINGS = 'Settings';
const SHEET_CHILDREN = 'Children';
const SHEET_TRANSACTIONS = 'Transactions';

const DEFAULT_TIMEZONE = 'Asia/Jerusalem';
const DEFAULT_TRIGGER_HOUR = 0; // 00:00
const SYSTEM_ACTOR_EMAIL = 'system@weekly-trigger';

const TX_COL_COUNT = 14;

/**
 * Computes deterministic ISO-8601 week key "YYYY-Www" from calendar date parts.
 * Avoids Utilities.formatDate(..., "YYYY-ww") US Sunday-first week-numbering bugs.
 *
 * @param {number} year  4-digit year
 * @param {number} month 1..12
 * @param {number} day   1..31
 * @return {string} e.g. "2026-W52"
 */
function computeIsoWeekKey(year, month, day) {
  const dateUtc = new Date(Date.UTC(year, month - 1, day));
  const isoDay = dateUtc.getUTCDay() === 0 ? 7 : dateUtc.getUTCDay();
  // Shift to Thursday of the same ISO week
  dateUtc.setUTCDate(dateUtc.getUTCDate() + (4 - isoDay));
  const isoYear = dateUtc.getUTCFullYear();
  const yearStart = new Date(Date.UTC(isoYear, 0, 1));
  const diffDays = Math.floor((dateUtc - yearStart) / 86400000);
  const isoWeek = Math.floor(diffDays / 7) + 1;
  return isoYear + '-W' + String(isoWeek).padStart(2, '0');
}

/**
 * Extracts calendar parts and ISO day-of-week (1=Mon .. 7=Sun) in the given timezone.
 *
 * @param {Date} date
 * @param {string} timezone
 */
function getDatePartsInTimezone(date, timezone) {
  const tz = timezone || DEFAULT_TIMEZONE;
  let formatted;
  try {
    formatted = Utilities.formatDate(date, tz, "yyyy-MM-dd'T'HH:mm:ssXXX");
  } catch (err) {
    Logger.log('Invalid timezone "' + tz + '"; falling back to ' + DEFAULT_TIMEZONE + '. Error: ' + err);
    formatted = Utilities.formatDate(date, DEFAULT_TIMEZONE, "yyyy-MM-dd'T'HH:mm:ssXXX");
  }
  const datePart = formatted.slice(0, 10);
  const parts = datePart.split('-');
  const year = Number(parts[0]);
  const month = Number(parts[1]);
  const day = Number(parts[2]);
  const utcCheck = new Date(Date.UTC(year, month - 1, day));
  const jsDow = utcCheck.getUTCDay();
  const isoDayOfWeek = jsDow === 0 ? 7 : jsDow;
  const monthKey = String(year) + '-' + String(month).padStart(2, '0');
  return {
    year: year,
    month: month,
    day: day,
    isoDayOfWeek: isoDayOfWeek,
    monthKey: monthKey,
    isoTimestamp: formatted,
    isoWeekKey: computeIsoWeekKey(year, month, day),
  };
}

function parseBoolean(value) {
  if (typeof value === 'boolean') return value;
  if (typeof value === 'number') return value !== 0;
  if (value === null || value === undefined) return false;
  const normalized = String(value).trim().toUpperCase();
  return normalized === 'TRUE' || normalized === '1' || normalized === 'YES';
}

function readSettingsMap(settingsRows) {
  const map = {};
  for (let i = 1; i < settingsRows.length; i++) {
    const row = settingsRows[i];
    const key = row[0] !== undefined && row[0] !== null ? String(row[0]).trim() : '';
    if (key) {
      map[key] = row[1];
    }
  }
  return map;
}

/**
 * Collects idempotency keys from all non-deleted transactions.
 * Soft-deleted rows (is_deleted = TRUE) do not block re-issuing.
 */
function buildExistingIdempotencyKeys(txRows) {
  const keys = new Set();
  for (let i = 1; i < txRows.length; i++) {
    const row = txRows[i];
    const isDeleted = parseBoolean(row[11]);
    if (isDeleted) continue;
    const key = row[10] !== undefined && row[10] !== null ? String(row[10]).trim() : '';
    if (key) {
      keys.add(key);
    }
  }
  return keys;
}

/**
 * Pure evaluation function returning rows to append and diagnostic logs.
 *
 * Children columns:
 *   0: child_id, 1: name, 2: email, 3: weekly_amount, 4: weekly_day,
 *   5: weekly_enabled, 6: has_avatar, 7: status, 8: created_at, 9: updated_at
 *
 * Transactions columns (14):
 *   0: tx_id, 1: timestamp_iso, 2: month_key, 3: child_id, 4: type,
 *   5: amount, 6: signed_amount, 7: category_code, 8: description,
 *   9: actor_email, 10: idempotency_key, 11: is_deleted,
 *   12: updated_at, 13: updated_by
 */
function evaluateWeeklyDeposits(settingsMap, childRows, txRows, now, uuidFn) {
  const initialized = parseBoolean(settingsMap.initialized);
  if (!initialized) {
    return {
      skippedReason: 'Sheet is not initialized (Settings.initialized != TRUE).',
      rowsToAppend: [],
      decisions: [],
    };
  }

  const timezone = settingsMap.timezone ? String(settingsMap.timezone).trim() : DEFAULT_TIMEZONE;
  const dateParts = getDatePartsInTimezone(now || new Date(), timezone);
  const existingKeys = buildExistingIdempotencyKeys(txRows);
  const nextUuid = uuidFn || function () { return Utilities.getUuid(); };

  const rowsToAppend = [];
  const decisions = [];

  for (let i = 1; i < childRows.length; i++) {
    const row = childRows[i];
    const childId = row[0] !== undefined && row[0] !== null ? String(row[0]).trim() : '';
    if (!childId) continue;

    const childName = row[1] ? String(row[1]).trim() : childId;
    const weeklyAmount = Number(row[3]);
    const weeklyDay = Number(row[4]);
    const weeklyEnabled = parseBoolean(row[5]);
    const status = row[7] ? String(row[7]).trim().toLowerCase() : 'active';
    const idempotencyKey = 'AUTO_WEEKLY:' + childId + ':' + dateParts.isoWeekKey;

    if (status !== 'active') {
      decisions.push({ childId: childId, childName: childName, action: 'SKIP', reason: 'status=' + status });
      continue;
    }
    if (!weeklyEnabled) {
      decisions.push({ childId: childId, childName: childName, action: 'SKIP', reason: 'weekly_enabled=FALSE' });
      continue;
    }
    if (!Number.isFinite(weeklyAmount) || weeklyAmount <= 0) {
      decisions.push({ childId: childId, childName: childName, action: 'SKIP', reason: 'weekly_amount<=0' });
      continue;
    }
    if (weeklyDay !== dateParts.isoDayOfWeek) {
      decisions.push({
        childId: childId,
        childName: childName,
        action: 'SKIP',
        reason: 'day_mismatch (child=' + weeklyDay + ', today=' + dateParts.isoDayOfWeek + ')',
      });
      continue;
    }
    if (existingKeys.has(idempotencyKey)) {
      decisions.push({ childId: childId, childName: childName, action: 'SKIP', reason: 'already_deposited (' + idempotencyKey + ')' });
      continue;
    }

    const txRow = [
      nextUuid(),
      dateParts.isoTimestamp,
      dateParts.monthKey,
      childId,
      'AUTO_WEEKLY',
      weeklyAmount,
      weeklyAmount, // signed_amount is positive for credits
      '',
      'Weekly allowance (' + dateParts.isoWeekKey + ')',
      SYSTEM_ACTOR_EMAIL,
      idempotencyKey,
      false,
      dateParts.isoTimestamp,
      SYSTEM_ACTOR_EMAIL,
    ];

    existingKeys.add(idempotencyKey);
    rowsToAppend.push(txRow);
    decisions.push({
      childId: childId,
      childName: childName,
      action: 'DEPOSIT',
      amount: weeklyAmount,
      idempotencyKey: idempotencyKey,
    });
  }

  return {
    skippedReason: null,
    dateParts: dateParts,
    rowsToAppend: rowsToAppend,
    decisions: decisions,
  };
}

/**
 * Main time-driven entry point. Acquires ScriptLock, evaluates due weekly deposits,
 * and appends any missing AUTO_WEEKLY transactions atomically.
 */
function runWeeklyAllowances() {
  const lock = LockService.getScriptLock();
  lock.waitLock(30000);
  try {
    const ss = SpreadsheetApp.getActiveSpreadsheet();
    if (!ss) {
      Logger.log('No active spreadsheet bound to this Apps Script project.');
      return { appendedCount: 0, skippedReason: 'No active spreadsheet.' };
    }
    const settingsSheet = ss.getSheetByName(SHEET_SETTINGS);
    const childrenSheet = ss.getSheetByName(SHEET_CHILDREN);
    const txSheet = ss.getSheetByName(SHEET_TRANSACTIONS);

    if (!settingsSheet || !childrenSheet || !txSheet) {
      Logger.log('Missing required tabs (Settings, Children, or Transactions).');
      return { appendedCount: 0, skippedReason: 'Missing required tabs.' };
    }

    const settingsMap = readSettingsMap(settingsSheet.getDataRange().getValues());
    const childRows = childrenSheet.getDataRange().getValues();
    const txRows = txSheet.getDataRange().getValues();

    const result = evaluateWeeklyDeposits(settingsMap, childRows, txRows, new Date());
    if (result.skippedReason) {
      Logger.log('Skipped weekly run: ' + result.skippedReason);
      return { appendedCount: 0, skippedReason: result.skippedReason };
    }

    if (result.rowsToAppend.length > 0) {
      // Prefix month_key ("YYYY-MM") with an apostrophe so Sheets USER_ENTERED stores literal text
      // instead of auto-converting it into a Date serial number.
      const sheetRows = result.rowsToAppend.map(function (row) {
        const copy = row.slice();
        if (typeof copy[2] === 'string' && /^\d{4}-\d{2}$/.test(copy[2])) {
          copy[2] = "'" + copy[2];
        }
        return copy;
      });
      if (typeof txSheet.appendRow === 'function') {
        for (let i = 0; i < sheetRows.length; i++) {
          txSheet.appendRow(sheetRows[i]);
        }
      } else {
        const startRow = txSheet.getLastRow() + 1;
        const neededRows = startRow + sheetRows.length - 1;
        if (typeof txSheet.getMaxRows === 'function' && typeof txSheet.insertRowsAfter === 'function') {
          const maxRows = txSheet.getMaxRows();
          if (neededRows > maxRows) {
            txSheet.insertRowsAfter(maxRows, neededRows - maxRows);
          }
        }
        txSheet
          .getRange(startRow, 1, sheetRows.length, TX_COL_COUNT)
          .setValues(sheetRows);
      }
    }

    Logger.log(
      'Weekly run (' +
        result.dateParts.isoWeekKey +
        '): appended ' +
        result.rowsToAppend.length +
        ' row(s). Decisions: ' +
        JSON.stringify(result.decisions)
    );
    return { appendedCount: result.rowsToAppend.length, decisions: result.decisions };
  } finally {
    lock.releaseLock();
  }
}

/**
 * Read-only diagnostic helper. Logs what `runWeeklyAllowances` would do right now
 * without modifying the Spreadsheet.
 */
function runManualDryCheck() {
  const ss = SpreadsheetApp.getActiveSpreadsheet();
  if (!ss) {
    Logger.log('Dry check failed: no active spreadsheet bound to this Apps Script project.');
    return null;
  }
  const settingsSheet = ss.getSheetByName(SHEET_SETTINGS);
  const childrenSheet = ss.getSheetByName(SHEET_CHILDREN);
  const txSheet = ss.getSheetByName(SHEET_TRANSACTIONS);

  if (!settingsSheet || !childrenSheet || !txSheet) {
    Logger.log('Dry check failed: missing Settings, Children, or Transactions tab.');
    return null;
  }

  const settingsMap = readSettingsMap(settingsSheet.getDataRange().getValues());
  const childRows = childrenSheet.getDataRange().getValues();
  const txRows = txSheet.getDataRange().getValues();
  const result = evaluateWeeklyDeposits(settingsMap, childRows, txRows, new Date());

  Logger.log('Dry check result: ' + JSON.stringify(result));
  return result;
}

/**
 * Installs (or replaces) the single daily time-driven trigger for `runWeeklyAllowances`.
 * Reads `weekly_trigger_hour` (default 0 -> 00:00) and `timezone` (default Asia/Jerusalem)
 * from the Settings tab.
 */
function installDailyTrigger() {
  const ss = SpreadsheetApp.getActiveSpreadsheet();
  if (!ss) {
    throw new Error('No active spreadsheet bound to this Apps Script project. Open Extensions -> Apps Script from your Sheet.');
  }
  const settingsSheet = ss.getSheetByName(SHEET_SETTINGS);
  const settingsMap = settingsSheet ? readSettingsMap(settingsSheet.getDataRange().getValues()) : {};

  const timezone = settingsMap.timezone ? String(settingsMap.timezone).trim() : DEFAULT_TIMEZONE;
  const parsedHour = Number(settingsMap.weekly_trigger_hour);
  const triggerHour =
    Number.isInteger(parsedHour) && parsedHour >= 0 && parsedHour <= 23
      ? parsedHour
      : DEFAULT_TRIGGER_HOUR;

  const existing = ScriptApp.getProjectTriggers();
  const toDelete = [];
  for (let i = 0; i < existing.length; i++) {
    if (existing[i].getHandlerFunction() === 'runWeeklyAllowances') {
      toDelete.push(existing[i]);
    }
  }

  // Create replacement trigger FIRST so an invalid timezone never leaves zero active triggers
  ScriptApp.newTrigger('runWeeklyAllowances')
    .timeBased()
    .everyDays(1)
    .atHour(triggerHour)
    .inTimezone(timezone)
    .create();

  for (let j = 0; j < toDelete.length; j++) {
    ScriptApp.deleteTrigger(toDelete[j]);
  }

  Logger.log('Installed daily trigger for runWeeklyAllowances at hour ' + triggerHour + ' (' + timezone + ').');
  if (triggerHour === 0) {
    Logger.log('Tip: Apps Script atHour(0) can jitter near midnight; set weekly_trigger_hour=1 in Settings if Sunday deposits ever shift across midnight.');
  }
  return { triggerHour: triggerHour, timezone: timezone };
}

if (typeof module !== 'undefined' && module.exports) {
  module.exports = {
    computeIsoWeekKey,
    getDatePartsInTimezone,
    parseBoolean,
    readSettingsMap,
    buildExistingIdempotencyKeys,
    evaluateWeeklyDeposits,
    runWeeklyAllowances,
    runManualDryCheck,
    installDailyTrigger,
  };
}
