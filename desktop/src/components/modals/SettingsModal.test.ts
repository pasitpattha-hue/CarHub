import { describe, expect, it } from 'vitest';
import { DEFAULT_SPREADSHEET_ID } from '../../utils/constants';
import { shouldCollapseDesktopSyncFallback } from './SettingsModal';

describe('SettingsModal ECRS progressive disclosure', () => {
  it('auto-expands advanced GAS/Sheet inputs when neither Gmail nor Spreadsheet ID is configured', () => {
    expect(shouldCollapseDesktopSyncFallback(false, '')).toBe(false);
    expect(shouldCollapseDesktopSyncFallback(false, DEFAULT_SPREADSHEET_ID)).toBe(false);
    expect(
      shouldCollapseDesktopSyncFallback(
        false,
        'https://script.google.com/macros/s/AKfycb1234567890/exec'
      )
    ).toBe(false);
  });

  it('collapses advanced GAS/Sheet inputs whenever Gmail is signed in or a valid Spreadsheet ID is set', () => {
    expect(shouldCollapseDesktopSyncFallback(true, '')).toBe(true);
    expect(
      shouldCollapseDesktopSyncFallback(false, '1AbCdEfGhIjKlMnOpQrStUvWxYz0123456789')
    ).toBe(true);
  });
});
