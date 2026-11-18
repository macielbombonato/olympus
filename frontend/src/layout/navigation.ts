import {
  IconApps,
  IconPalette,
  IconBuildingSkyscraper,
  IconForms,
  IconHistory,
  IconLayoutDashboard,
  IconUsers,
  IconUsersGroup,
  type Icon,
} from '@tabler/icons-react';
import { P } from '../auth/permissions';

export interface NavEntry {
  to: string;
  labelKey: string;
  icon: Icon;
  permission?: string;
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
    ],
  },
  {
    id: 'platform',
    titleKey: 'common:nav.platform',
    items: [
      { to: '/modules', labelKey: 'common:nav.modules', icon: IconApps, permission: P.MODULE_LIST },
      { to: '/branding', labelKey: 'common:nav.branding', icon: IconPalette, permission: P.BRANDING_MANAGE },
    ],
  },
];
