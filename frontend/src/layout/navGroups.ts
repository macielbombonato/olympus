import type { MenuItem, UiModule } from '../api/types';
import { normalizeSubpath } from '../modules-host/bridge';

/** localStorage key of the per-group open/closed state of the sidebar. */
export const NAV_GROUPS_STORAGE_KEY = 'olympus.sidebar.groups';

/** `groupId → open`. Groups without an entry are open. */
export type NavGroupsState = Record<string, boolean>;

export interface ModuleNavItem {
  to: string;
  label: string;
  icon: string | null;
}

export interface ModuleNavGroup {
  id: string;
  key: string;
  name: string;
  icon: string | null;
  items: ModuleNavItem[];
}

export const staticGroupId = (sectionId: string) => `section:${sectionId}`;
export const moduleGroupId = (moduleKey: string) => `module:${moduleKey}`;

export function isPathActive(pathname: string, to: string, end = false): boolean {
  if (end) return pathname === to;
  return pathname === to || pathname.startsWith(`${to.replace(/\/+$/, '')}/`);
}

export function isGroupOpen(state: NavGroupsState, groupId: string): boolean {
  return state[groupId] !== false;
}

export function toggleGroup(state: NavGroupsState, groupId: string): NavGroupsState {
  return { ...state, [groupId]: !isGroupOpen(state, groupId) };
}

/** Returns `state` unchanged (same reference) when every group in `groupIds` is already open. */
export function openGroups(state: NavGroupsState, groupIds: readonly string[]): NavGroupsState {
  const closed = groupIds.filter((id) => !isGroupOpen(state, id));
  if (closed.length === 0) return state;
  const next = { ...state };
  closed.forEach((id) => {
    next[id] = true;
  });
  return next;
}

/** Ids of the groups that contain a link matching `pathname`. */
export function activeGroupIds(
  groups: readonly { id: string; items: readonly { to: string; end?: boolean }[] }[],
  pathname: string,
): string[] {
  return groups.filter((g) => g.items.some((it) => isPathActive(pathname, it.to, it.end))).map((g) => g.id);
}

/** Guards against corrupted / foreign values in localStorage. */
export function sanitizeGroupsState(value: unknown): NavGroupsState {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return {};
  const out: NavGroupsState = {};
  Object.entries(value as Record<string, unknown>).forEach(([k, v]) => {
    if (typeof v === 'boolean') out[k] = v;
  });
  return out;
}

/**
 * One block per module, alphabetically by name (then key). A module without menu items but with a UI gets a
 * single item pointing at its root.
 */
export function buildModuleGroups(
  modules: readonly UiModule[],
  labelOf: (moduleKey: string, item: MenuItem) => string,
): ModuleNavGroup[] {
  return [...modules]
    .sort((a, b) => a.name.localeCompare(b.name, undefined, { sensitivity: 'base' }) || a.key.localeCompare(b.key))
    .map((m) => {
      const menu: MenuItem[] = m.menuItems.length ? m.menuItems : m.uiUrl ? [{ label: m.name, path: '' }] : [];
      const items = menu.map((item) => {
        const sub = normalizeSubpath(item.path);
        return {
          to: `/m/${m.key}${sub ? `/${sub}` : ''}`,
          label: labelOf(m.key, item),
          icon: item.icon ?? m.icon,
        };
      });
      return { id: moduleGroupId(m.key), key: m.key, name: m.name, icon: m.icon, items };
    })
    .filter((g) => g.items.length > 0);
}
