import { describe, expect, it } from 'vitest';
import type { MenuItem, UiModule } from '../api/types';
import {
  activeGroupIds,
  buildModuleGroups,
  isGroupOpen,
  isPathActive,
  moduleGroupId,
  openGroups,
  sanitizeGroupsState,
  toggleGroup,
} from './navGroups';

const mod = (key: string, name: string, menuItems: MenuItem[], uiUrl: string | null = '/ui/'): UiModule => ({
  key,
  name,
  icon: `icon-${key}`,
  routePrefix: key,
  uiUrl,
  menuItems,
  i18n: null,
});

const labelOf = (_key: string, item: MenuItem) => item.label;

describe('buildModuleGroups', () => {
  it('builds one block per module, sorted alphabetically by name (case/accent-insensitive)', () => {
    const groups = buildModuleGroups(
      [
        mod('zeta', 'zeta', [{ label: 'Z', path: '' }]),
        mod('crm', 'CRM', [{ label: 'Leads', path: 'leads' }]),
        mod('agenda', 'Ágenda', [{ label: 'Hoje', path: 'today' }]),
      ],
      labelOf,
    );
    expect(groups.map((g) => g.name)).toEqual(['Ágenda', 'CRM', 'zeta']);
    expect(groups[1]).toMatchObject({ id: 'module:crm', key: 'crm', icon: 'icon-crm' });
  });

  it('always produces a named block, even for a single module', () => {
    const groups = buildModuleGroups([mod('example', 'Example', [{ label: 'Tasks', path: '/tasks/' }])], labelOf);
    expect(groups).toHaveLength(1);
    expect(groups[0].name).toBe('Example');
    expect(groups[0].items).toEqual([{ to: '/m/example/tasks', label: 'Tasks', icon: 'icon-example' }]);
  });

  it('falls back to a root item for UI modules without menu items and drops API-only modules', () => {
    const groups = buildModuleGroups([mod('ui', 'UI only', []), mod('api', 'API only', [], null)], labelOf);
    expect(groups.map((g) => g.key)).toEqual(['ui']);
    expect(groups[0].items).toEqual([{ to: '/m/ui', label: 'UI only', icon: 'icon-ui' }]);
  });

  it('uses the item icon when present and the label resolver for labels', () => {
    const groups = buildModuleGroups(
      [mod('m', 'M', [{ label: 'raw', labelKey: 'menu.x', path: 'x', icon: 'list' }])],
      (key, item) => `${key}:${item.labelKey}`,
    );
    expect(groups[0].items[0]).toEqual({ to: '/m/m/x', label: 'm:menu.x', icon: 'list' });
  });
});

describe('group open state', () => {
  it('treats unknown groups as open and toggles them', () => {
    expect(isGroupOpen({}, 'section:administration')).toBe(true);
    const closed = toggleGroup({}, 'section:administration');
    expect(closed).toEqual({ 'section:administration': false });
    expect(toggleGroup(closed, 'section:administration')).toEqual({ 'section:administration': true });
  });

  it('opens closed groups and keeps the same reference when nothing changes', () => {
    const state = { 'module:crm': false, 'section:platform': true };
    expect(openGroups(state, ['module:crm'])).toEqual({ 'module:crm': true, 'section:platform': true });
    expect(openGroups(state, ['section:platform', 'module:other'])).toBe(state);
  });

  it('sanitizes values read from storage', () => {
    expect(sanitizeGroupsState(null)).toEqual({});
    expect(sanitizeGroupsState([true])).toEqual({});
    expect(sanitizeGroupsState({ a: false, b: 'x', c: true })).toEqual({ a: false, c: true });
  });
});

describe('active route', () => {
  it('matches exact and nested paths', () => {
    expect(isPathActive('/', '/', true)).toBe(true);
    expect(isPathActive('/users', '/', true)).toBe(false);
    expect(isPathActive('/users/42', '/users')).toBe(true);
    expect(isPathActive('/users-archive', '/users')).toBe(false);
  });

  it('finds the groups containing the current route', () => {
    const groups = [
      { id: 'section:main', items: [{ to: '/', end: true }] },
      { id: 'section:administration', items: [{ to: '/users' }, { to: '/groups' }] },
      { id: moduleGroupId('crm'), items: [{ to: '/m/crm/leads' }] },
    ];
    expect(activeGroupIds(groups, '/groups/7')).toEqual(['section:administration']);
    expect(activeGroupIds(groups, '/m/crm/leads/3')).toEqual(['module:crm']);
    expect(activeGroupIds(groups, '/profile')).toEqual([]);
  });
});
