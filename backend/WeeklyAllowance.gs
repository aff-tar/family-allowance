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
const SHEET_CATEGORIES = 'Categories';
const SHEET_TRANSACTIONS = 'Transactions';
const SHEET_QUICK_ENTRY = 'QuickEntry';

const QUICK_ENTRY_SUBMIT_ROW = 7;
const QUICK_ENTRY_SUBMIT_COL = 2; // B7
const QUICK_ENTRY_ACTOR_FALLBACK = 'sheet-quick-entry@parent';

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
      for (let i = 0; i < result.rowsToAppend.length; i++) {
        appendTransactionRowToSheet(txSheet, result.rowsToAppend[i]);
      }
      if (typeof SpreadsheetApp.flush === 'function') {
        SpreadsheetApp.flush();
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

/**
 * Parses a positive amount from numeric or string input (handles thousands separators
 * such as "1,000" or "1,250.50" as well as decimal commas like "25,50").
 */
function parsePositiveAmount(raw) {
  if (typeof raw === 'number') {
    if (!Number.isFinite(raw) || raw <= 0) return null;
    const rounded = Math.round(raw * 100) / 100;
    return rounded > 0 ? rounded : null;
  }
  if (raw === null || raw === undefined) return null;
  let cleaned = String(raw).trim().replace(/[\s\u00A0]/g, '');
  if (!cleaned) return null;
  const hasComma = cleaned.indexOf(',') !== -1;
  const hasDot = cleaned.indexOf('.') !== -1;
  if (hasComma && hasDot) {
    if (cleaned.lastIndexOf(',') > cleaned.lastIndexOf('.')) {
      cleaned = cleaned.replace(/\./g, '').replace(',', '.');
    } else {
      cleaned = cleaned.replace(/,/g, '');
    }
  } else if (hasComma) {
    if (/^\d{1,3}(,\d{3})+$/.test(cleaned)) {
      cleaned = cleaned.replace(/,/g, '');
    } else {
      cleaned = cleaned.replace(',', '.');
    }
  }
  const num = Number(cleaned);
  if (!Number.isFinite(num) || num <= 0) return null;
  const rounded = Math.round(num * 100) / 100;
  return rounded > 0 ? rounded : null;
}

/**
 * Escapes strings before writing with Apps Script USER_ENTERED semantics so
 * formula characters (=, +, -, @, tab, CR) cannot execute as live formulas.
 */
function escapeSheetText(value) {
  if (typeof value !== 'string') return value;
  if (/^[=+\-@\t\r]/.test(value)) {
    return "'" + value;
  }
  return value;
}

/**
 * Pure validator/builder for the QuickEntry tab.
 * Resolves child name/ID and category code/EN/HE labels into a 14-column Transactions row.
 */
function evaluateQuickEntry(settingsMap, childRows, categoryRows, formValues, now, actorEmail, uuidFn) {
  if (!parseBoolean(settingsMap.initialized)) {
    return { ok: false, error: 'Sheet is not initialized (Settings.initialized != TRUE).' };
  }

  const childInput = formValues && formValues.childInput !== undefined && formValues.childInput !== null
    ? String(formValues.childInput).trim()
    : '';
  if (!childInput) {
    return { ok: false, error: 'Please select a child.' };
  }

  const childLower = childInput.toLowerCase();
  let matchedChild = null;
  for (let i = 1; i < childRows.length; i++) {
    const row = childRows[i];
    const id = row[0] !== undefined && row[0] !== null ? String(row[0]).trim() : '';
    const name = row[1] !== undefined && row[1] !== null ? String(row[1]).trim() : '';
    const status = row[7] ? String(row[7]).trim().toLowerCase() : 'active';
    if (!id || status !== 'active') continue;
    if (id === childInput || name.toLowerCase() === childLower) {
      matchedChild = { childId: id, name: name || id };
      break;
    }
  }
  if (!matchedChild) {
    return { ok: false, error: 'Active child not found: ' + childInput };
  }

  const rawType = formValues && formValues.typeInput ? String(formValues.typeInput).trim().toUpperCase() : '';
  let txType = '';
  if (rawType === 'SPEND' || rawType === 'EXPENSE' || rawType === 'DEBIT') {
    txType = 'SPEND';
  } else if (rawType === 'DEPOSIT' || rawType === 'CREDIT') {
    txType = 'DEPOSIT';
  } else {
    return { ok: false, error: 'Type must be SPEND or DEPOSIT.' };
  }

  const amount = parsePositiveAmount(formValues ? formValues.amountInput : null);
  if (amount === null) {
    return { ok: false, error: 'Enter a positive amount.' };
  }

  let categoryCode = '';
  let fallbackDesc = '';
  if (txType === 'SPEND') {
    const rawCat = formValues && formValues.categoryInput !== undefined && formValues.categoryInput !== null
      ? String(formValues.categoryInput).trim()
      : '';
    if (!rawCat || rawCat.toLowerCase() === 'custom' || rawCat === 'מותאם אישית') {
      categoryCode = 'custom';
    } else {
      const catLower = rawCat.toLowerCase();
      let foundCode = null;
      for (let i = 1; i < (categoryRows || []).length; i++) {
        const cRow = categoryRows[i];
        const isActive = cRow[4] === undefined || cRow[4] === '' ? true : parseBoolean(cRow[4]);
        if (!isActive) continue;
        const code = cRow[1] !== undefined && cRow[1] !== null ? String(cRow[1]).trim().toLowerCase() : '';
        const labelEn = cRow[2] !== undefined && cRow[2] !== null ? String(cRow[2]).trim().toLowerCase() : '';
        const labelHe = cRow[3] !== undefined && cRow[3] !== null ? String(cRow[3]).trim().toLowerCase() : '';
        if (code && (code === catLower || labelEn === catLower || labelHe === catLower)) {
          foundCode = code;
          break;
        }
      }
      if (foundCode) {
        categoryCode = foundCode;
      } else {
        categoryCode = 'custom';
        fallbackDesc = rawCat;
      }
    }
  }

  const rawDescription = formValues && formValues.descriptionInput !== undefined && formValues.descriptionInput !== null
    ? String(formValues.descriptionInput).trim()
    : '';
  const description = rawDescription || fallbackDesc;

  const timezone = settingsMap.timezone ? String(settingsMap.timezone).trim() : DEFAULT_TIMEZONE;
  const currencySymbol = settingsMap.currency_symbol ? String(settingsMap.currency_symbol).trim() : '₪';
  const dateParts = getDatePartsInTimezone(now || new Date(), timezone);
  const nextUuid = uuidFn || function () { return Utilities.getUuid(); };
  const actor = actorEmail ? String(actorEmail).trim().toLowerCase() : QUICK_ENTRY_ACTOR_FALLBACK;
  const signedAmount = txType === 'SPEND' ? -amount : amount;

  const row = [
    nextUuid(),
    dateParts.isoTimestamp,
    dateParts.monthKey,
    matchedChild.childId,
    txType,
    amount,
    signedAmount,
    categoryCode,
    description,
    actor,
    '',
    false,
    dateParts.isoTimestamp,
    actor,
  ];

  const signStr = txType === 'SPEND' ? '-' : '+';
  const timeShort = dateParts.isoTimestamp.slice(0, 16).replace('T', ' ');
  const summaryText = '✓ Recorded ' + signStr + currencySymbol + amount.toFixed(2) + ' for ' + matchedChild.name + ' (' + timeShort + ')';
  return { ok: true, row: row, summaryText: summaryText };
}

function appendTransactionRowToSheet(txSheet, row) {
  const copy = row.map(function (cell, idx) {
    if (idx === 2 && typeof cell === 'string' && /^\d{4}-\d{2}$/.test(cell)) {
      return "'" + cell;
    }
    return escapeSheetText(cell);
  });
  if (typeof txSheet.appendRow === 'function') {
    txSheet.appendRow(copy);
  } else {
    const startRow = txSheet.getLastRow() + 1;
    const neededRows = startRow;
    if (typeof txSheet.getMaxRows === 'function' && typeof txSheet.insertRowsAfter === 'function') {
      const maxRows = txSheet.getMaxRows();
      if (neededRows > maxRows) {
        txSheet.insertRowsAfter(maxRows, neededRows - maxRows);
      }
    }
    txSheet.getRange(startRow, 1, 1, TX_COL_COUNT).setValues([copy]);
  }
}

/**
 * Reads QuickEntry!B2:B6, validates, appends a 14-column row to Transactions,
 * clears Amount & Description, unchecks Submit (B7), and writes status to B8.
 */
function submitQuickEntry(e, requireChecked) {
  const lock = LockService.getScriptLock();
  lock.waitLock(30000);
  let quickSheet = null;
  try {
    const ss = SpreadsheetApp.getActiveSpreadsheet();
    if (!ss) {
      Logger.log('No active spreadsheet bound to this Apps Script project.');
      return { ok: false, error: 'No active spreadsheet.' };
    }
    quickSheet = ss.getSheetByName(SHEET_QUICK_ENTRY);
    const settingsSheet = ss.getSheetByName(SHEET_SETTINGS);
    const childrenSheet = ss.getSheetByName(SHEET_CHILDREN);
    const categoriesSheet = ss.getSheetByName(SHEET_CATEGORIES);
    const txSheet = ss.getSheetByName(SHEET_TRANSACTIONS);

    if (!quickSheet || !settingsSheet || !childrenSheet || !txSheet) {
      Logger.log('QuickEntry submit skipped: missing required tab.');
      return { ok: false, error: 'Missing required tab.' };
    }

    // Re-check B7 inside the lock so queued duplicate triggers (mobile lag / dual owners) exit cleanly
    if (requireChecked && !parseBoolean(quickSheet.getRange('B7').getValue())) {
      return null;
    }

    const values = quickSheet.getRange('B2:B6').getValues();
    const formValues = {
      childInput: values[0][0],
      typeInput: values[1][0],
      amountInput: values[2][0],
      categoryInput: values[3][0],
      descriptionInput: values[4][0],
    };

    let actorEmail = '';
    try {
      if (e && e.user && typeof e.user.getEmail === 'function') {
        actorEmail = e.user.getEmail() || '';
      }
      if (!actorEmail && typeof Session !== 'undefined' && Session.getActiveUser) {
        actorEmail = Session.getActiveUser().getEmail() || '';
      }
    } catch (_err) {
      actorEmail = '';
    }

    const settingsMap = readSettingsMap(settingsSheet.getDataRange().getValues());
    const childRows = childrenSheet.getDataRange().getValues();
    const categoryRows = categoriesSheet ? categoriesSheet.getDataRange().getValues() : [];

    const res = evaluateQuickEntry(settingsMap, childRows, categoryRows, formValues, new Date(), actorEmail);
    if (!res.ok) {
      quickSheet.getRange('B7').setValue(false);
      quickSheet.getRange('B8').setValue('Error: ' + res.error);
      if (typeof SpreadsheetApp.flush === 'function') SpreadsheetApp.flush();
      return res;
    }

    appendTransactionRowToSheet(txSheet, res.row);
    quickSheet.getRange('B4').clearContent();
    quickSheet.getRange('B6').clearContent();
    quickSheet.getRange('B7').setValue(false);
    quickSheet.getRange('B8').setValue(res.summaryText);
    if (typeof SpreadsheetApp.flush === 'function') SpreadsheetApp.flush();
    return res;
  } catch (err) {
    const msg = err && err.message ? err.message : String(err);
    Logger.log('QuickEntry submit error: ' + msg);
    if (quickSheet) {
      try {
        quickSheet.getRange('B7').setValue(false);
        quickSheet.getRange('B8').setValue('Error: ' + msg);
        if (typeof SpreadsheetApp.flush === 'function') SpreadsheetApp.flush();
      } catch (_inner) {
        // Ignore secondary error reporting failure
      }
    }
    return { ok: false, error: msg };
  } finally {
    lock.releaseLock();
  }
}

/**
 * Installable onEdit trigger handler for the QuickEntry Submit checkbox (B7).
 * Works on both desktop web and the Google Sheets mobile app.
 */
function onQuickEntryEdit(e) {
  if (!e || !e.range) return null;
  const sheet = e.range.getSheet();
  if (!sheet || sheet.getName() !== SHEET_QUICK_ENTRY) return null;
  if (typeof e.range.getNumRows === 'function' && (e.range.getNumRows() !== 1 || e.range.getNumColumns() !== 1)) {
    return null;
  }
  if (e.range.getRow() !== QUICK_ENTRY_SUBMIT_ROW || e.range.getColumn() !== QUICK_ENTRY_SUBMIT_COL) {
    return null;
  }
  const checked = parseBoolean(e.value !== undefined ? e.value : e.range.getValue());
  if (!checked) return null;
  return submitQuickEntry(e, true);
}

/**
 * Adds a desktop menu in Google Sheets for quick recording and one-click setup.
 */
function onOpen() {
  try {
    SpreadsheetApp.getUi()
      .createMenu('Family Allowance')
      .addItem('Record Quick Entry', 'submitQuickEntry')
      .addItem('Setup QuickEntry Tab & Trigger', 'setupQuickEntryTab')
      .addToUi();
  } catch (_err) {
    // Ignore when executed outside spreadsheet UI context
  }
}

/**
 * Creates/formats the QuickEntry tab with live dropdowns, Submit checkbox (B7),
 * and installs a single installable onEdit trigger for `onQuickEntryEdit`.
 */
function setupQuickEntryTab() {
  const ss = SpreadsheetApp.getActiveSpreadsheet();
  if (!ss) {
    throw new Error('No active spreadsheet bound to this Apps Script project. Open Extensions -> Apps Script from your Sheet.');
  }

  let quickSheet = ss.getSheetByName(SHEET_QUICK_ENTRY);
  const isNew = !quickSheet;
  if (isNew) {
    quickSheet = ss.insertSheet(SHEET_QUICK_ENTRY);
  }

  const labelRows = [
    ['Family Allowance — Quick Entry'],
    ['Child'],
    ['Type'],
    ['Amount'],
    ['Category (Spend)'],
    ['Description'],
    ['Submit'],
    ['Status'],
  ];
  quickSheet.getRange('A1:A8').setValues(labelRows);
  if (isNew) {
    quickSheet.getRange('B2:B8').setValues([
      [''],
      ['SPEND'],
      [''],
      [''],
      [''],
      [false],
      ['Ready'],
    ]);
  }
  quickSheet.getRange('A1:B1').setFontWeight('bold');
  quickSheet.getRange('A2:A8').setFontWeight('bold');
  quickSheet.getRange('B7').insertCheckboxes();
  quickSheet.getRange('B7').setValue(false);

  // Clear helper range first so stale values never cause a FILTER #REF! spill error
  const helperClear = quickSheet.getRange('D2:E50');
  if (typeof helperClear.clearContent === 'function') helperClear.clearContent();
  quickSheet.getRange('D1:E2').setValues([
    ['_active_children', '_active_categories'],
    [
      '=IFERROR(FILTER(Children!B2:B, Children!H2:H="active"), "")',
      '=IFERROR({FILTER(Categories!C2:C, Categories!E2:E=TRUE); "Custom"}, "Custom")',
    ],
  ]);
  quickSheet.hideColumns(4, 2);

  const childRule = SpreadsheetApp.newDataValidation()
    .requireValueInRange(quickSheet.getRange('D2:D50'), true)
    .setAllowInvalid(false)
    .build();
  const typeRule = SpreadsheetApp.newDataValidation()
    .requireValueInList(['SPEND', 'DEPOSIT'], true)
    .setAllowInvalid(false)
    .build();
  const catRule = SpreadsheetApp.newDataValidation()
    .requireValueInRange(quickSheet.getRange('E2:E50'), true)
    .setAllowInvalid(true)
    .build();

  quickSheet.getRange('B2').setDataValidation(childRule);
  quickSheet.getRange('B3').setDataValidation(typeRule);
  quickSheet.getRange('B5').setDataValidation(catRule);

  // Create new installable onEdit trigger FIRST, then remove duplicates
  const existing = ScriptApp.getProjectTriggers();
  const toDelete = [];
  for (let i = 0; i < existing.length; i++) {
    if (existing[i].getHandlerFunction() === 'onQuickEntryEdit') {
      toDelete.push(existing[i]);
    }
  }

  ScriptApp.newTrigger('onQuickEntryEdit')
    .forSpreadsheet(ss)
    .onEdit()
    .create();

  for (let j = 0; j < toDelete.length; j++) {
    ScriptApp.deleteTrigger(toDelete[j]);
  }

  Logger.log('QuickEntry tab and onQuickEntryEdit trigger configured.');
  return { tab: SHEET_QUICK_ENTRY, triggerInstalled: true };
}

if (typeof module !== 'undefined' && module.exports) {
  module.exports = {
    computeIsoWeekKey,
    getDatePartsInTimezone,
    parseBoolean,
    parsePositiveAmount,
    escapeSheetText,
    readSettingsMap,
    buildExistingIdempotencyKeys,
    evaluateWeeklyDeposits,
    evaluateQuickEntry,
    runWeeklyAllowances,
    runManualDryCheck,
    installDailyTrigger,
    submitQuickEntry,
    onQuickEntryEdit,
    setupQuickEntryTab,
    onOpen,
  };
}
