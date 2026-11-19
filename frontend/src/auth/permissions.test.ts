import { describe, expect, it } from 'vitest';
import { canMoveUsersBetweenTenants, effectivePermissions, hasAnyPermission, hasPermission } from './permissions';

describe('hasPermission', () => {
  it('denies when there is no subject', () => {
    expect(hasPermission(null, 'USER_LIST')).toBe(false);
    expect(hasPermission(undefined, 'USER_LIST')).toBe(false);
  });

  it('grants everything to root', () => {
    expect(hasPermission({ root: true, permissions: [] }, 'ANYTHING')).toBe(true);
  });

  it('checks the effective permission set otherwise', () => {
    const me = { root: false, permissions: ['USER_LIST', 'EXAMPLE_TASK_READ'] };
    expect(hasPermission(me, 'USER_LIST')).toBe(true);
    expect(hasPermission(me, 'EXAMPLE_TASK_READ')).toBe(true);
    expect(hasPermission(me, 'USER_REMOVE')).toBe(false);
  });
});

describe('hasAnyPermission', () => {
  it('passes when at least one permission matches', () => {
    const me = { root: false, permissions: ['AUDIT_LIST'] };
    expect(hasAnyPermission(me, ['USER_LIST', 'AUDIT_LIST'])).toBe(true);
    expect(hasAnyPermission(me, ['USER_LIST'])).toBe(false);
    expect(hasAnyPermission(me, [])).toBe(false);
  });

  it('always passes for root', () => {
    expect(hasAnyPermission({ root: true, permissions: [] }, [])).toBe(true);
  });
});

describe('effectivePermissions', () => {
  it('is the union of direct and ACTIVE group permissions, sorted and deduplicated', () => {
    const result = effectivePermissions(
      ['USER_LIST'],
      [
        { status: 'ACTIVE', permissions: ['GROUP_LIST', 'USER_LIST'] },
        { status: 'LOCKED', permissions: ['TENANT_REMOVE'] },
      ],
    );
    expect(result).toEqual(['GROUP_LIST', 'USER_LIST']);
  });
});

describe('canMoveUsersBetweenTenants', () => {
  it('needs both TENANT_LIST and TENANT_EDIT', () => {
    expect(canMoveUsersBetweenTenants({ root: false, permissions: ['TENANT_LIST', 'TENANT_EDIT'] })).toBe(true);
    expect(canMoveUsersBetweenTenants({ root: false, permissions: ['TENANT_LIST'] })).toBe(false);
    expect(canMoveUsersBetweenTenants({ root: false, permissions: ['TENANT_EDIT'] })).toBe(false);
    expect(canMoveUsersBetweenTenants({ root: false, permissions: ['TENANT_MANAGER', 'USER_EDIT'] })).toBe(false);
    expect(canMoveUsersBetweenTenants(null)).toBe(false);
  });

  it('is always allowed for root', () => {
    expect(canMoveUsersBetweenTenants({ root: true, permissions: [] })).toBe(true);
  });
});
