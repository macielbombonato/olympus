import { useEffect } from 'react';
import { useQuery } from '@tanstack/react-query';
import { qk } from '../api/queryClient';
import { registryApi } from '../api/registry';
import { useAuth } from '../auth/useAuth';
import { registerModuleBundles } from './moduleI18n';

/** Enabled modules visible to the caller (menu items already filtered by permission server-side). */
export function useUiModules() {
  const { status } = useAuth();
  const query = useQuery({
    queryKey: qk.uiModules,
    queryFn: registryApi.uiModules,
    enabled: status === 'authenticated',
    staleTime: 60_000,
  });

  useEffect(() => {
    if (query.data) registerModuleBundles(query.data);
  }, [query.data]);

  return query;
}
