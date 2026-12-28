import { describe, it, expect, beforeEach, vi } from 'vitest';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const script = require('../WeeklyAllowance.gs');

function makeUtilitiesMock() {
  let seq = 0;
  return {
    getUuid: () => `uuid-${++seq}`,
    formatDate: (date, tz, pattern) => {
      // Format using Intl.DateTimeFormat for deterministic timezone tests
      const fmt = new Intl.DateTimeFormat('en-CA', {
        timeZone: tz,
        year: 'numeric',
        month: '2-digit',
        day: '2-digit',
        hour: '2-digit',
        minute: '2-digit',
        second: '2-digit',
        hour12: false,
      });
      const parts = Object.fromEntries(fmt.formatToParts(date).map((p) => [p.type, p.value]));
      const h = parts.hour === '24' ? '00' : parts.hour;
      if (pattern === "yyyy-MM-dd'T'HH:mm:ssXXX") {
        return `${parts.year}-${parts.month}-${parts.day}T${h}:${parts.minute}:${parts.second}+02:00`;
      }
      return `${parts.year}-${parts.month}-${parts.day}`;
    },
  };
}

function makeFakeSpreadsheet({ settingsRows, childrenRows, txRows }) {
  const sheets = {
    Settings: makeSheet(settingsRows),
    Children: makeSheet(childrenRows),
    Transactions: makeSheet(txRows),
  };
  return {
    getSheetByName: (name) => sheets[name] || null,
    _sheets: sheets,
  };
}

function makeSheet(initialRows) {
  const rows = initialRows.map((r) => [...r]);
  return {
    getDataRange: () => ({
      getValues: () => rows.map((r) => [...r]),
    }),
    getLastRow: () => rows.length,
    getRange: (startRow, startCol, numRows, numCols) => ({
      setValues: (newValues) => {
        for (let r = 0; r < numRows; r++) {
          const targetIdx = startRow - 1 + r;
          rows[targetIdx] = newValues[r].slice(0, numCols);
        }
      },
    }),
    _rows: rows,
  };
}

describe('WeeklyAllowance.gs', () => {
  beforeEach(() => {
    globalThis.Utilities = makeUtilitiesMock();
    globalThis.Logger = { log: vi.fn() };
  });

  it('computes ISO-8601 week keys accurately across year boundaries', () => {
    expect(script.computeIsoWeekKey(2026, 1, 1)).toBe('2026-W01');
    expect(script.computeIsoWeekKey(2025, 12, 29)).toBe('2026-W01');
    expect(script.computeIsoWeekKey(2026, 12, 31)).toBe('2026-W53');
    expect(script.computeIsoWeekKey(2026, 12, 27)).toBe('2026-W52');
  });

  it('resolves timezone boundary (UTC Saturday 22:30 == Asia/Jerusalem Sunday 00:30)', () => {
    const utcSatNight = new Date('2026-12-26T22:30:00Z');
    const parts = script.getDatePartsInTimezone(utcSatNight, 'Asia/Jerusalem');
    expect(parts.year).toBe(2026);
    expect(parts.month).toBe(12);
    expect(parts.day).toBe(27);
    expect(parts.isoDayOfWeek).toBe(7); // Sunday
    expect(parts.monthKey).toBe('2026-12');
    expect(parts.isoWeekKey).toBe('2026-W52');
  });

  it('appends AUTO_WEEKLY only once per ISO week (idempotent across repeated runs)', () => {
    const settingsRows = [
      ['key', 'value', 'updated_at', 'updated_by'],
      ['initialized', true, '', ''],
      ['timezone', 'Asia/Jerusalem', '', ''],
      ['weekly_trigger_hour', 0, '', ''],
    ];
    const childrenRows = [
      ['child_id', 'name', 'email', 'weekly_amount', 'weekly_day', 'weekly_enabled', 'has_avatar', 'status', 'created_at', 'updated_at'],
      ['c1', 'Child 1', 'c1@example.com', 50, 7, true, false, 'active', '', ''],
      ['c2', 'Child 2', 'c2@example.com', 30, 1, true, false, 'active', '', ''], // Monday != Sunday
      ['c3', 'Child 3', 'c3@example.com', 40, 7, false, false, 'active', '', ''], // disabled
      ['c4', 'Child 4', 'c4@example.com', 40, 7, true, false, 'archived', '', ''], // archived
    ];
    const txRows = [
      ['tx_id', 'timestamp_iso', 'month_key', 'child_id', 'type', 'amount', 'signed_amount', 'category_code', 'description', 'actor_email', 'idempotency_key', 'is_deleted', 'updated_at', 'updated_by'],
    ];

    const fakeSs = makeFakeSpreadsheet({ settingsRows, childrenRows, txRows });
    const releaseLock = vi.fn();
    globalThis.LockService = {
      getScriptLock: () => ({ waitLock: vi.fn(), releaseLock }),
    };
    globalThis.SpreadsheetApp = { getActiveSpreadsheet: () => fakeSs };

    // Force Sunday 2026-12-27 00:05 Asia/Jerusalem (= 2026-12-26T22:05:00Z)
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-26T22:05:00Z'));

    const first = script.runWeeklyAllowances();
    expect(first.appendedCount).toBe(1);
    expect(fakeSs._sheets.Transactions._rows).toHaveLength(2);
    const appended = fakeSs._sheets.Transactions._rows[1];
    expect(appended).toHaveLength(14);
    expect(appended[3]).toBe('c1');
    expect(appended[4]).toBe('AUTO_WEEKLY');
    expect(appended[5]).toBe(50);
    expect(appended[6]).toBe(50); // positive signed_amount
    expect(appended[10]).toBe('AUTO_WEEKLY:c1:2026-W52');
    expect(appended[11]).toBe(false);

    // Second run same ISO week -> 0 appended
    const second = script.runWeeklyAllowances();
    expect(second.appendedCount).toBe(0);
    expect(fakeSs._sheets.Transactions._rows).toHaveLength(2);
    expect(releaseLock).toHaveBeenCalledTimes(2);

    vi.useRealTimers();
  });

  it('re-issues deposit if prior AUTO_WEEKLY row in same week was soft-deleted', () => {
    const settings = { initialized: true, timezone: 'Asia/Jerusalem' };
    const childrenRows = [
      ['child_id', 'name', 'email', 'weekly_amount', 'weekly_day', 'weekly_enabled', 'has_avatar', 'status'],
      ['c1', 'Child 1', 'c1@example.com', 25, 7, true, false, 'active'],
    ];
    const txRows = [
      ['tx_id', 'timestamp_iso', 'month_key', 'child_id', 'type', 'amount', 'signed_amount', 'category_code', 'description', 'actor_email', 'idempotency_key', 'is_deleted'],
      ['old-tx', '2026-12-27T00:00:00+02:00', '2026-12', 'c1', 'AUTO_WEEKLY', 25, 25, '', '', 'system@weekly-trigger', 'AUTO_WEEKLY:c1:2026-W52', true],
    ];

    const res = script.evaluateWeeklyDeposits(settings, childrenRows, txRows, new Date('2026-12-26T22:05:00Z'));
    expect(res.rowsToAppend).toHaveLength(1);
    expect(res.rowsToAppend[0][10]).toBe('AUTO_WEEKLY:c1:2026-W52');
  });

  it('skips when Settings.initialized is not TRUE', () => {
    const res = script.evaluateWeeklyDeposits(
      { initialized: false },
      [['child_id'], ['c1', 'Child 1', '', 50, 7, true, false, 'active']],
      [['tx_id']],
      new Date('2026-12-26T22:05:00Z')
    );
    expect(res.rowsToAppend).toHaveLength(0);
    expect(res.skippedReason).toContain('not initialized');
  });

  it('runManualDryCheck logs decisions without modifying Transactions', () => {
    const fakeSs = makeFakeSpreadsheet({
      settingsRows: [
        ['key', 'value'],
        ['initialized', true],
        ['timezone', 'Asia/Jerusalem'],
      ],
      childrenRows: [
        ['child_id', 'name', 'email', 'weekly_amount', 'weekly_day', 'weekly_enabled', 'has_avatar', 'status'],
        ['c1', 'Child 1', 'c1@example.com', 50, 7, true, false, 'active'],
      ],
      txRows: [['tx_id']],
    });
    globalThis.SpreadsheetApp = { getActiveSpreadsheet: () => fakeSs };
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-26T22:05:00Z'));

    const res = script.runManualDryCheck();
    expect(res.rowsToAppend).toHaveLength(1);
    expect(fakeSs._sheets.Transactions._rows).toHaveLength(1); // untouched
    expect(globalThis.Logger.log).toHaveBeenCalled();

    vi.useRealTimers();
  });

  it('installDailyTrigger removes duplicates and schedules at Settings hour (default 0)', () => {
    const fakeSs = makeFakeSpreadsheet({
      settingsRows: [
        ['key', 'value'],
        ['timezone', 'Asia/Jerusalem'],
        ['weekly_trigger_hour', 0],
      ],
      childrenRows: [['child_id']],
      txRows: [['tx_id']],
    });
    globalThis.SpreadsheetApp = { getActiveSpreadsheet: () => fakeSs };

    const callOrder = [];
    const deleteTrigger = vi.fn(() => callOrder.push('delete'));
    const create = vi.fn(() => callOrder.push('create'));
    const inTimezone = vi.fn(() => ({ create }));
    const atHour = vi.fn(() => ({ inTimezone }));
    const everyDays = vi.fn(() => ({ atHour }));
    const timeBased = vi.fn(() => ({ everyDays }));

    globalThis.ScriptApp = {
      getProjectTriggers: () => [
        { getHandlerFunction: () => 'runWeeklyAllowances' },
        { getHandlerFunction: () => 'otherHandler' },
      ],
      deleteTrigger,
      newTrigger: vi.fn(() => ({ timeBased })),
    };

    const res = script.installDailyTrigger();
    expect(deleteTrigger).toHaveBeenCalledTimes(1);
    expect(callOrder).toEqual(['create', 'delete']);
    expect(everyDays).toHaveBeenCalledWith(1);
    expect(atHour).toHaveBeenCalledWith(0);
    expect(inTimezone).toHaveBeenCalledWith('Asia/Jerusalem');
    expect(create).toHaveBeenCalledTimes(1);
    expect(res).toEqual({ triggerHour: 0, timezone: 'Asia/Jerusalem' });
  });

  it('parseBoolean accepts TRUE, YES, and 1 (parity with Android SheetMapper)', () => {
    expect(script.parseBoolean(true)).toBe(true);
    expect(script.parseBoolean('true')).toBe(true);
    expect(script.parseBoolean('YES')).toBe(true);
    expect(script.parseBoolean('1')).toBe(true);
    expect(script.parseBoolean(1)).toBe(true);
    expect(script.parseBoolean('FALSE')).toBe(false);
    expect(script.parseBoolean('0')).toBe(false);
    expect(script.parseBoolean(null)).toBe(false);
  });

  it('handles missing active spreadsheet and invalid timezone safely', () => {
    globalThis.SpreadsheetApp = { getActiveSpreadsheet: () => null };
    globalThis.LockService = {
      getScriptLock: () => ({ waitLock: vi.fn(), releaseLock: vi.fn() }),
    };

    expect(script.runWeeklyAllowances().appendedCount).toBe(0);
    expect(script.runManualDryCheck()).toBeNull();
    expect(() => script.installDailyTrigger()).toThrow(/No active spreadsheet/);

    const parts = script.getDatePartsInTimezone(new Date('2026-12-26T22:30:00Z'), 'Invalid/Zone');
    expect(parts.year).toBe(2026);
    expect(parts.isoDayOfWeek).toBe(7);
  });

  it('uses atomic appendRow when available to avoid overwriting concurrent parent appends', () => {
    const appendRow = vi.fn();
    const txSheet = {
      getDataRange: () => ({ getValues: () => [['tx_id']] }),
      appendRow,
    };
    const fakeSs = {
      getSheetByName: (name) => {
        if (name === 'Settings') {
          return makeSheet([
            ['key', 'value'],
            ['initialized', true],
            ['timezone', 'Asia/Jerusalem'],
          ]);
        }
        if (name === 'Children') {
          return makeSheet([
            ['child_id', 'name', 'email', 'weekly_amount', 'weekly_day', 'weekly_enabled', 'has_avatar', 'status'],
            ['c1', 'Child 1', '', 50, 7, true, false, 'active'],
          ]);
        }
        if (name === 'Transactions') return txSheet;
        return null;
      },
    };
    globalThis.SpreadsheetApp = { getActiveSpreadsheet: () => fakeSs };
    globalThis.LockService = {
      getScriptLock: () => ({ waitLock: vi.fn(), releaseLock: vi.fn() }),
    };
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-26T22:05:00Z'));

    const res = script.runWeeklyAllowances();
    expect(res.appendedCount).toBe(1);
    expect(appendRow).toHaveBeenCalledTimes(1);
    const appendedRow = appendRow.mock.calls[0][0];
    expect(appendedRow).toHaveLength(14);
    expect(appendedRow[2]).toBe("'2026-12"); // apostrophe prevents Sheets date auto-conversion

    vi.useRealTimers();
  });

  it('expands Transactions sheet via insertRowsAfter when max rows would be exceeded', () => {
    const insertRowsAfter = vi.fn();
    const txSheet = {
      getDataRange: () => ({ getValues: () => [['tx_id']] }),
      getLastRow: () => 1000,
      getMaxRows: () => 1000,
      insertRowsAfter,
      getRange: () => ({ setValues: vi.fn() }),
    };
    const fakeSs = {
      getSheetByName: (name) => {
        if (name === 'Settings') {
          return makeSheet([
            ['key', 'value'],
            ['initialized', true],
            ['timezone', 'Asia/Jerusalem'],
          ]);
        }
        if (name === 'Children') {
          return makeSheet([
            ['child_id', 'name', 'email', 'weekly_amount', 'weekly_day', 'weekly_enabled', 'has_avatar', 'status'],
            ['c1', 'Child 1', '', 50, 7, true, false, 'active'],
          ]);
        }
        if (name === 'Transactions') return txSheet;
        return null;
      },
    };
    globalThis.SpreadsheetApp = { getActiveSpreadsheet: () => fakeSs };
    globalThis.LockService = {
      getScriptLock: () => ({ waitLock: vi.fn(), releaseLock: vi.fn() }),
    };
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-26T22:05:00Z'));

    const res = script.runWeeklyAllowances();
    expect(res.appendedCount).toBe(1);
    expect(insertRowsAfter).toHaveBeenCalledWith(1000, 1);

    vi.useRealTimers();
  });

  it('evaluateQuickEntry resolves active child, localized categories, commas, and validates inputs', () => {
    const settings = { initialized: true, timezone: 'Asia/Jerusalem', currency_symbol: '₪' };
    const childrenRows = [
      ['child_id', 'name', 'email', 'weekly_amount', 'weekly_day', 'weekly_enabled', 'has_avatar', 'status'],
      ['c1', 'Child One', '', 50, 7, true, false, 'active'],
      ['c2', 'Archived Kid', '', 20, 7, false, false, 'archived'],
    ];
    const categoryRows = [
      ['category_id', 'code', 'label_en', 'label_he', 'is_active', 'sort_order', 'updated_at'],
      ['cat1', 'cash', 'Cash', 'מזומן', true, 1, ''],
      ['cat2', 'digital_goods', 'Digital Goods', 'מוצרים דיגיטליים', true, 2, ''],
    ];
    const now = new Date('2026-12-28T17:15:00Z');
    const uuid = () => 'qe-uuid';

    const spendRes = script.evaluateQuickEntry(
      settings,
      childrenRows,
      categoryRows,
      { childInput: 'child one', typeInput: 'SPEND', amountInput: '25,50', categoryInput: 'מזומן', descriptionInput: 'Snack' },
      now,
      'parent@example.com',
      uuid
    );
    expect(spendRes.ok).toBe(true);
    expect(spendRes.row).toHaveLength(14);
    expect(spendRes.row[3]).toBe('c1');
    expect(spendRes.row[4]).toBe('SPEND');
    expect(spendRes.row[5]).toBe(25.5);
    expect(spendRes.row[6]).toBe(-25.5);
    expect(spendRes.row[7]).toBe('cash');
    expect(spendRes.summaryText).toContain('✓ Recorded -₪25.50 for Child One');

    const depositRes = script.evaluateQuickEntry(
      settings,
      childrenRows,
      categoryRows,
      { childInput: 'c1', typeInput: 'deposit', amountInput: '1,000', categoryInput: 'Cash', descriptionInput: 'Gift' },
      now,
      'parent@example.com',
      uuid
    );
    expect(depositRes.ok).toBe(true);
    expect(depositRes.row[4]).toBe('DEPOSIT');
    expect(depositRes.row[5]).toBe(1000);
    expect(depositRes.row[6]).toBe(1000);
    expect(depositRes.row[7]).toBe('');

    const archErr = script.evaluateQuickEntry(
      settings, childrenRows, categoryRows,
      { childInput: 'Archived Kid', typeInput: 'SPEND', amountInput: '10' },
      now, '', uuid
    );
    expect(archErr.ok).toBe(false);

    const zeroErr = script.evaluateQuickEntry(
      settings, childrenRows, categoryRows,
      { childInput: 'Child One', typeInput: 'SPEND', amountInput: '0' },
      now, '', uuid
    );
    expect(zeroErr.ok).toBe(false);

    const uninitErr = script.evaluateQuickEntry(
      { initialized: false }, childrenRows, categoryRows,
      { childInput: 'Child One', typeInput: 'SPEND', amountInput: '10' },
      now, '', uuid
    );
    expect(uninitErr.ok).toBe(false);
  });

  it('onQuickEntryEdit ignores unrelated edits and submits when B7 is checked', () => {
    const cellValues = {
      'B2:B6': [['Child One'], ['SPEND'], [30], ['Cash'], ['=SUM(1,2)']],
      B7: true,
      B8: '',
    };
    const clearContentB4 = vi.fn();
    const clearContentB6 = vi.fn();
    const quickSheet = {
      getName: () => 'QuickEntry',
      getRange: (a1) => ({
        getValues: () => cellValues[a1],
        getValue: () => cellValues[a1],
        setValue: (v) => { cellValues[a1] = v; },
        clearContent: () => {
          if (a1 === 'B4') clearContentB4();
          if (a1 === 'B6') clearContentB6();
        },
      }),
    };
    const appendRow = vi.fn();
    const flush = vi.fn();
    const txSheet = { getDataRange: () => ({ getValues: () => [['tx_id']] }), appendRow };
    const fakeSs = {
      getSheetByName: (name) => {
        if (name === 'QuickEntry') return quickSheet;
        if (name === 'Settings') return makeSheet([['key', 'value'], ['initialized', true], ['timezone', 'Asia/Jerusalem'], ['currency_symbol', '₪']]);
        if (name === 'Children') return makeSheet([['child_id', 'name', 'e', 'wa', 'wd', 'we', 'ha', 'status'], ['c1', 'Child One', '', 50, 7, true, false, 'active']]);
        if (name === 'Categories') return makeSheet([['id', 'code', 'en', 'he', 'is_active'], ['cat1', 'cash', 'Cash', 'מזומן', true]]);
        if (name === 'Transactions') return txSheet;
        return null;
      },
    };
    globalThis.SpreadsheetApp = { getActiveSpreadsheet: () => fakeSs, flush };
    globalThis.LockService = { getScriptLock: () => ({ waitLock: vi.fn(), releaseLock: vi.fn() }) };
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-28T17:15:00Z'));

    // Unrelated edit / multi-cell drag / uncheck -> ignored
    expect(script.onQuickEntryEdit({ range: { getSheet: () => ({ getName: () => 'Transactions' }), getRow: () => 7, getColumn: () => 2 }, value: 'TRUE' })).toBeNull();
    expect(script.onQuickEntryEdit({ range: { getSheet: () => quickSheet, getNumRows: () => 2, getNumColumns: () => 1, getRow: () => 7, getColumn: () => 2 }, value: 'TRUE' })).toBeNull();
    expect(script.onQuickEntryEdit({ range: { getSheet: () => quickSheet, getRow: () => 7, getColumn: () => 2 }, value: 'FALSE' })).toBeNull();
    expect(appendRow).not.toHaveBeenCalled();

    // Check B7 -> appends row with formula-escaped description, clears B4 & B6, resets B7, sets B8 status, flushes
    const res = script.onQuickEntryEdit({
      range: { getSheet: () => quickSheet, getNumRows: () => 1, getNumColumns: () => 1, getRow: () => 7, getColumn: () => 2, getValue: () => true },
      value: 'TRUE',
      user: { getEmail: () => 'parent@example.com' },
    });
    expect(res.ok).toBe(true);
    expect(appendRow).toHaveBeenCalledTimes(1);
    expect(appendRow.mock.calls[0][0][2]).toBe("'2026-12");
    expect(appendRow.mock.calls[0][0][8]).toBe("'=SUM(1,2)"); // formula injection neutralized
    expect(clearContentB4).toHaveBeenCalledTimes(1);
    expect(clearContentB6).toHaveBeenCalledTimes(1);
    expect(cellValues.B7).toBe(false);
    expect(cellValues.B8).toContain('✓ Recorded -₪30.00');
    expect(flush).toHaveBeenCalled();

    // Queued duplicate trigger sees B7 is now false inside lock -> exits cleanly without overwriting B8!
    const dup = script.onQuickEntryEdit({
      range: { getSheet: () => quickSheet, getNumRows: () => 1, getNumColumns: () => 1, getRow: () => 7, getColumn: () => 2, getValue: () => true },
      value: 'TRUE',
    });
    expect(dup).toBeNull();
    expect(appendRow).toHaveBeenCalledTimes(1);
    expect(cellValues.B8).toContain('✓ Recorded -₪30.00');

    vi.useRealTimers();
  });

  it('rejects sub-cent amounts rounding to zero and skips inactive categories in QuickEntry', () => {
    expect(script.parsePositiveAmount(0.004)).toBeNull();
    expect(script.parsePositiveAmount('0.004')).toBeNull();
    expect(script.parsePositiveAmount(0.005)).toBe(0.01);
    expect(script.escapeSheetText('=IMPORTXML("x","y")')).toBe("'=IMPORTXML(\"x\",\"y\")");
    expect(script.escapeSheetText('+2 bonus')).toBe("'+2 bonus");
    expect(script.escapeSheetText('Pizza')).toBe('Pizza');

    const res = script.evaluateQuickEntry(
      { initialized: true, timezone: 'Asia/Jerusalem', currency_symbol: '₪' },
      [['child_id', 'name', 'e', 'wa', 'wd', 'we', 'ha', 'status'], ['c1', 'Child One', '', 50, 7, true, false, 'active']],
      [['id', 'code', 'en', 'he', 'is_active'], ['cat1', 'old_cat', 'Toys', 'צעצועים', false]],
      { childInput: 'Child One', typeInput: 'SPEND', amountInput: 10, categoryInput: 'Toys', descriptionInput: '' },
      new Date('2026-12-28T17:15:00Z'),
      'p@example.com',
      () => 'id-1'
    );
    expect(res.ok).toBe(true);
    expect(res.row[7]).toBe('custom');
    expect(res.row[8]).toBe('Toys'); // preserved since description was blank
  });

  it('submitQuickEntry resets B7 and writes error to B8 when append throws', () => {
    const cellValues = {
      'B2:B6': [['Child One'], ['SPEND'], [15], ['Cash'], ['Test']],
      B7: true,
      B8: 'Old status',
    };
    const quickSheet = {
      getName: () => 'QuickEntry',
      getRange: (a1) => ({
        getValues: () => cellValues[a1],
        getValue: () => cellValues[a1],
        setValue: (v) => { cellValues[a1] = v; },
        clearContent: vi.fn(),
      }),
    };
    const fakeSs = {
      getSheetByName: (name) => {
        if (name === 'QuickEntry') return quickSheet;
        if (name === 'Settings') return makeSheet([['key', 'value'], ['initialized', true], ['timezone', 'Asia/Jerusalem']]);
        if (name === 'Children') return makeSheet([['child_id', 'name', 'e', 'wa', 'wd', 'we', 'ha', 'status'], ['c1', 'Child One', '', 50, 7, true, false, 'active']]);
        if (name === 'Categories') return makeSheet([['id', 'code', 'en', 'he', 'is_active']]);
        if (name === 'Transactions') return { appendRow: () => { throw new Error('Quota exceeded'); } };
        return null;
      },
    };
    globalThis.SpreadsheetApp = { getActiveSpreadsheet: () => fakeSs, flush: vi.fn() };
    globalThis.LockService = { getScriptLock: () => ({ waitLock: vi.fn(), releaseLock: vi.fn() }) };

    const res = script.submitQuickEntry(null, true);
    expect(res.ok).toBe(false);
    expect(cellValues.B7).toBe(false);
    expect(cellValues.B8).toContain('Quota exceeded');
  });

  it('setupQuickEntryTab creates tab, hides helper cols, and installs trigger before deleting duplicates', () => {
    const hideColumns = vi.fn();
    const insertCheckboxes = vi.fn();
    const quickSheet = {
      getRange: () => ({
        setValues: vi.fn(),
        setFontWeight: vi.fn(),
        insertCheckboxes,
        setValue: vi.fn(),
        setDataValidation: vi.fn(),
      }),
      hideColumns,
    };
    const insertSheet = vi.fn(() => quickSheet);
    const fakeSs = { getSheetByName: () => null, insertSheet };

    const callOrder = [];
    const deleteTrigger = vi.fn(() => callOrder.push('delete'));
    const create = vi.fn(() => callOrder.push('create'));
    const onEdit = vi.fn(() => ({ create }));
    const forSpreadsheet = vi.fn(() => ({ onEdit }));

    globalThis.SpreadsheetApp = {
      getActiveSpreadsheet: () => fakeSs,
      newDataValidation: () => ({
        requireValueInRange: () => ({ setAllowInvalid: () => ({ build: () => ({}) }) }),
        requireValueInList: () => ({ setAllowInvalid: () => ({ build: () => ({}) }) }),
      }),
    };
    globalThis.ScriptApp = {
      getProjectTriggers: () => [{ getHandlerFunction: () => 'onQuickEntryEdit' }],
      deleteTrigger,
      newTrigger: vi.fn(() => ({ forSpreadsheet })),
    };

    const res = script.setupQuickEntryTab();
    expect(res).toEqual({ tab: 'QuickEntry', triggerInstalled: true });
    expect(insertSheet).toHaveBeenCalledWith('QuickEntry');
    expect(hideColumns).toHaveBeenCalledWith(4, 2);
    expect(insertCheckboxes).toHaveBeenCalledTimes(1);
    expect(callOrder).toEqual(['create', 'delete']);
  });
});
