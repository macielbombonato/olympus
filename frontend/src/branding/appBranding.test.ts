import { describe, expect, it } from 'vitest';
import { resolveBranding } from './appBranding';

const tenantA = { appName: 'Acme', paletteId: 'forest' };
const tenantB = { appName: 'Globex', paletteId: 'sunset' };
const defaults = { appName: 'Olympus', paletteId: 'olympus' };

describe('resolveBranding', () => {
  it('uses the signed-in tenant over every other source', () => {
    expect(
      resolveBranding({ sessionTenant: tenantB, sessionCache: tenantA, loginPreview: tenantA, defaultTenant: defaults }),
    ).toEqual(tenantB);
  });

  it('switching tenant replaces name and palette entirely', () => {
    expect(resolveBranding({ sessionTenant: tenantA })).toEqual(tenantA);
    expect(resolveBranding({ sessionTenant: tenantB })).toEqual(tenantB);
  });

  it('uses the cached session branding only while the session resumes', () => {
    expect(resolveBranding({ sessionResuming: true, sessionCache: tenantA, defaultTenant: defaults })).toEqual(tenantA);
    expect(resolveBranding({ sessionResuming: false, sessionCache: tenantA, defaultTenant: defaults })).toEqual(defaults);
  });

  it('before login shows the typed tenant, otherwise the default tenant', () => {
    expect(resolveBranding({ loginPreview: tenantB, defaultTenant: defaults })).toEqual(tenantB);
    expect(resolveBranding({ loginPreview: null, defaultTenant: { appName: 'Default Co', paletteId: 'slate' } })).toEqual({
      appName: 'Default Co',
      paletteId: 'slate',
    });
    expect(resolveBranding({})).toEqual(defaults);
  });

  it('sanitizes unknown palettes coming from the server', () => {
    expect(resolveBranding({ sessionTenant: { appName: 'Acme', paletteId: 'neon' } })).toEqual({
      appName: 'Acme',
      paletteId: 'olympus',
    });
  });
});
