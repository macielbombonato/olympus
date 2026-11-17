import { useContext } from 'react';
import { AuthContext, type AuthContextValue } from './AuthProvider';

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used inside <AuthProvider>');
  return ctx;
}

/** Same as useAuth but asserts an authenticated user (use only below <RequireAuth>). */
export function useMe() {
  const auth = useAuth();
  if (!auth.me) throw new Error('useMe used without an authenticated user');
  return { ...auth, me: auth.me };
}
