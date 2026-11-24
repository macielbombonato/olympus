import { describe, expect, it } from 'vitest';
import { activeTenants } from './activeTenants';

describe('activeTenants', () => {
  const active = { id: 'a', status: 'ACTIVE', name: 'Acme' };
  const locked = { id: 'b', status: 'LOCKED', name: 'Old' };

  it('keeps only active tenants for the move select', () => {
    expect(activeTenants([locked, active, { id: 'c', status: 'LOCKED', name: 'Frozen' }])).toEqual([active]);
  });

  it('drops children blocked by a locked master even when their own status is active', () => {
    const blocked = { id: 'd', status: 'ACTIVE', effectiveStatus: 'LOCKED', name: 'Child' };
    const child = { id: 'e', status: 'ACTIVE', effectiveStatus: 'ACTIVE', name: 'Open child' };
    expect(activeTenants([blocked, child, active])).toEqual([child, active]);
  });

  it('returns an empty list when there is nothing to filter', () => {
    expect(activeTenants(undefined)).toEqual([]);
    expect(activeTenants(null)).toEqual([]);
    expect(activeTenants([])).toEqual([]);
  });
});
