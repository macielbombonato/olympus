import type { ReactNode } from 'react';
import { Navigate, Outlet, useLocation } from 'react-router-dom';
import { FullPageLoader } from '../components/FullPageLoader';
import { ForbiddenPage } from '../features/errors/ForbiddenPage';
import { useAuth } from './useAuth';

export function RequireAuth({ children }: { children?: ReactNode }) {
  const { status } = useAuth();
  const location = useLocation();
  if (status === 'loading') return <FullPageLoader />;
  if (status === 'anonymous') {
    return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />;
  }
  return children ? <>{children}</> : <Outlet />;
}

/** Renders the 403 page unless the user has `perm` (or any of `anyOf`). Root always passes. */
export function RequirePermission({
  perm,
  anyOf,
  children,
}: {
  perm?: string;
  anyOf?: readonly string[];
  children?: ReactNode;
}) {
  const { hasPermission, hasAny } = useAuth();
  const allowed = (perm ? hasPermission(perm) : true) && (anyOf ? hasAny(anyOf) : true);
  if (!allowed) return <ForbiddenPage />;
  return children ? <>{children}</> : <Outlet />;
}

/** Redirects authenticated users away from login-like pages. */
export function RedirectIfAuthenticated({ children }: { children: ReactNode }) {
  const { status } = useAuth();
  const location = useLocation();
  if (status === 'loading') return <FullPageLoader />;
  if (status === 'authenticated') {
    const from = (location.state as { from?: string } | null)?.from;
    return <Navigate to={from && from !== '/login' ? from : '/'} replace />;
  }
  return <>{children}</>;
}
