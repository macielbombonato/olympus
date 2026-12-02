import {
  IconApps,
  IconBuildingSkyscraper,
  IconForms,
  IconHistory,
  IconKey,
  IconLayoutDashboard,
  IconSettings,
  IconUsers,
  IconUsersGroup,
  type Icon,
} from '@tabler/icons-react';
import { P, SETTINGS_PERMISSIONS } from '../auth/permissions';

export interface NavEntry {
  to: string;
  labelKey: string;
  icon: Icon;
  permission?: string;
  /** Visible with ANY of these permissions (root always). Combined with `permission` when both are set. */
  anyOf?: readonly string[];
}

export interface NavSection {
  /** Stable id, used as the key of the persisted open/closed state. */
  id: string;
  /** Sections with a title are collapsible; untitled ones are always visible. */
  titleKey?: string;
  items: NavEntry[];
}

export const STATIC_NAV: NavSection[] = [
  { id: 'main', items: [{ to: '/', labelKey: 'common:nav.dashboard', icon: IconLayoutDashboard }] },
  {
    id: 'administration',
    titleKey: 'common:nav.administration',
    items: [
      { to: '/users', labelKey: 'common:nav.users', icon: IconUsers, permission: P.USER_LIST },
      { to: '/groups', labelKey: 'common:nav.groups', icon: IconUsersGroup, permission: P.GROUP_LIST },
      { to: '/tenants', labelKey: 'common:nav.tenants', icon: IconBuildingSkyscraper, permission: P.TENANT_LIST },
      { to: '/custom-fields', labelKey: 'common:nav.customFields', icon: IconForms, permission: P.CUSTOM_FIELD_MANAGE },
      { to: '/audit', labelKey: 'common:nav.audit', icon: IconHistory, permission: P.AUDIT_LIST },
      { to: '/sso', labelKey: 'common:nav.sso', icon: IconKey, permission: P.SSO_MANAGE },
      { to: '/settings', labelKey: 'common:nav.settings', icon: IconSettings, anyOf: SETTINGS_PERMISSIONS },
    ],
  },
  {
    id: 'platform',
    titleKey: 'common:nav.platform',
    items: [{ to: '/modules', labelKey: 'common:nav.modules', icon: IconApps, permission: P.MODULE_LIST }],
  },
];
