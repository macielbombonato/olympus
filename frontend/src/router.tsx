import { lazy, type ReactNode } from 'react';
import { createBrowserRouter, Navigate, Outlet } from 'react-router-dom';
import { P, SETTINGS_PERMISSIONS } from './auth/permissions';
import { RedirectIfAuthenticated, RequireAuth, RequirePermission } from './auth/guards';
import { NotFoundPage } from './features/errors/NotFoundPage';
import { RouteErrorPage } from './features/errors/RouteErrorPage';
import { LoginPage } from './features/auth/LoginPage';
import { ForgotPasswordPage } from './features/auth/ForgotPasswordPage';
import { ResetPasswordPage } from './features/auth/ResetPasswordPage';
import { AppLayout } from './layout/AppLayout';
import { DashboardPage } from './features/dashboard/DashboardPage';

const UsersPage = lazy(() => import('./features/users/UsersPage').then((m) => ({ default: m.UsersPage })));
const UserFormPage = lazy(() => import('./features/users/UserFormPage').then((m) => ({ default: m.UserFormPage })));
const UserViewPage = lazy(() => import('./features/users/UserViewPage').then((m) => ({ default: m.UserViewPage })));
const GroupsPage = lazy(() => import('./features/groups/GroupsPage').then((m) => ({ default: m.GroupsPage })));
const TenantsPage = lazy(() => import('./features/tenants/TenantsPage').then((m) => ({ default: m.TenantsPage })));
const CustomFieldsPage = lazy(() =>
  import('./features/customFields/CustomFieldsPage').then((m) => ({ default: m.CustomFieldsPage })),
);
const AuditPage = lazy(() => import('./features/audit/AuditPage').then((m) => ({ default: m.AuditPage })));
const ModulesPage = lazy(() => import('./features/modules/ModulesPage').then((m) => ({ default: m.ModulesPage })));
const SsoProvidersPage = lazy(() =>
  import('./features/sso/SsoProvidersPage').then((m) => ({ default: m.SsoProvidersPage })),
);
const SettingsPage = lazy(() => import('./features/settings/SettingsPage').then((m) => ({ default: m.SettingsPage })));
const ProfilePage = lazy(() => import('./features/profile/ProfilePage').then((m) => ({ default: m.ProfilePage })));
const ModuleHostPage = lazy(() =>
  import('./modules-host/ModuleHostPage').then((m) => ({ default: m.ModuleHostPage })),
);

const guard = (perm: string, element: ReactNode) => <RequirePermission perm={perm}>{element}</RequirePermission>;
const guardAny = (anyOf: readonly string[], element: ReactNode) => (
  <RequirePermission anyOf={anyOf}>{element}</RequirePermission>
);

export const router = createBrowserRouter([
  {
    element: <Outlet />,
    errorElement: <RouteErrorPage />,
    children: [
      { path: '/login', element: <RedirectIfAuthenticated><LoginPage /></RedirectIfAuthenticated> },
      { path: '/forgot-password', element: <ForgotPasswordPage /> },
      { path: '/reset-password', element: <ResetPasswordPage /> },
      {
        element: (
          <RequireAuth>
            <AppLayout />
          </RequireAuth>
        ),
        errorElement: <RouteErrorPage />,
        children: [
          { index: true, element: <DashboardPage /> },
          { path: 'users', element: guard(P.USER_LIST, <UsersPage />) },
          { path: 'users/new', element: guard(P.USER_CREATE, <UserFormPage />) },
          { path: 'users/:id', element: guard(P.USER_VIEW, <UserViewPage />) },
          { path: 'users/:id/edit', element: guard(P.USER_EDIT, <UserFormPage />) },
          { path: 'groups', element: guard(P.GROUP_LIST, <GroupsPage />) },
          { path: 'tenants', element: guard(P.TENANT_LIST, <TenantsPage />) },
          { path: 'custom-fields', element: guard(P.CUSTOM_FIELD_MANAGE, <CustomFieldsPage />) },
          { path: 'audit', element: guard(P.AUDIT_LIST, <AuditPage />) },
          { path: 'sso', element: guard(P.SSO_MANAGE, <SsoProvidersPage />) },
          { path: 'modules', element: guard(P.MODULE_LIST, <ModulesPage />) },
          { path: 'settings', element: guardAny(SETTINGS_PERMISSIONS, <SettingsPage />) },
          // Backup and restore now live in Settings; keep old links and bookmarks working.
          { path: 'backup', element: <Navigate to="/settings" replace /> },
          // Branding is edited per tenant now (Tenants → edit → Branding tab).
          { path: 'branding', element: <Navigate to="/tenants" replace /> },
          { path: 'profile', element: <ProfilePage /> },
          { path: 'm/:moduleKey/*', element: <ModuleHostPage /> },
          { path: '*', element: <NotFoundPage /> },
        ],
      },
    ],
  },
]);
