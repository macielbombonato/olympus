import { describe, expect, it } from 'vitest';
import { APP_ICON_IDS, DEFAULT_ICON_ID, getAppIcon, isAppIconId } from './icons';

describe('app icons', () => {
  it('has unique ids and includes the default Olympus mark', () => {
    expect(new Set(APP_ICON_IDS).size).toBe(APP_ICON_IDS.length);
    expect(APP_ICON_IDS.length).toBeGreaterThanOrEqual(16);
    expect(APP_ICON_IDS.length).toBeLessThanOrEqual(24);
    expect(APP_ICON_IDS).toContain(DEFAULT_ICON_ID);
    expect(isAppIconId(DEFAULT_ICON_ID)).toBe(true);
    expect(isAppIconId('tabler-bolt')).toBe(false);
    expect(getAppIcon(undefined).id).toBe(DEFAULT_ICON_ID);
    expect(getAppIcon('retired').id).toBe(DEFAULT_ICON_ID);
    expect(getAppIcon('bolt').id).toBe('bolt');
  });
});
