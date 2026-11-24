import { describe, expect, it } from 'vitest';
import { subtreeIds, tenantOptionLabel, tenantOptions } from './tenantTree';

const acme = { id: 'acme', name: 'Acme', key: 'acme', depth: 0, parentTenantId: null };
const brazil = { id: 'br', name: 'Brazil', key: 'acme-br', depth: 1, parentTenantId: 'acme' };
const sao = { id: 'sp', name: 'Sao Paulo', key: 'acme-sp', depth: 2, parentTenantId: 'br' };
const zeta = { id: 'zeta', name: 'Zeta', key: 'zeta', depth: 0, parentTenantId: null };

describe('tenantTree', () => {
  it('indents labels by depth', () => {
    expect(tenantOptionLabel(acme)).toBe('Acme (acme)');
    expect(tenantOptionLabel(brazil)).toBe('↳ Brazil (acme-br)');
    expect(tenantOptionLabel(sao)).toBe('\u2003↳ Sao Paulo (acme-sp)');
    expect(tenantOptionLabel({ id: 'x', name: 'X', key: 'x' })).toBe('X (x)');
    expect(tenantOptionLabel({ id: 'x', name: 'X', key: 'x', depth: -3 })).toBe('X (x)');
  });

  it('collects a tenant and all of its descendants, even with a loop in the data', () => {
    const tenants = [acme, brazil, sao, zeta];
    expect([...subtreeIds(tenants, 'acme')]).toEqual(['acme', 'br', 'sp']);
    expect([...subtreeIds(tenants, 'zeta')]).toEqual(['zeta']);
    const loopA = { id: 'a', name: 'A', key: 'a', parentTenantId: 'b' };
    const loopB = { id: 'b', name: 'B', key: 'b', parentTenantId: 'a' };
    expect([...subtreeIds([loopA, loopB], 'a')]).toEqual(['a', 'b']);
  });

  it('builds options in the given order without the excluded ids', () => {
    expect(tenantOptions([acme, brazil, zeta], new Set(['br']))).toEqual([
      { value: 'acme', label: 'Acme (acme)' },
      { value: 'zeta', label: 'Zeta (zeta)' },
    ]);
    expect(tenantOptions([zeta])).toEqual([{ value: 'zeta', label: 'Zeta (zeta)' }]);
    expect(tenantOptions(undefined)).toEqual([]);
  });
});
