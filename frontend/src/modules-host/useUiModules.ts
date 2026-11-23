import { useQuery } from '@tanstack/react-query';
import { qk } from '../api/queryClient';
import { registryApi } from '../api/registry';
import type { UiModule } from '../api/types';
import { useAuth } from '../auth/useAuth';
import { registerModuleBundles } from './moduleI18n';

/**
 * Module translations must be registered before the data reaches any component: the sidebar memoizes its labels
 * on `modules`, so bundles added afterwards (e.g. in an effect) would leave the `label` fallback on screen.
 */
async function fetchUiModules(): Promise<UiModule[]> {
  const modules = await registryApi.uiModules();
  registerModuleBundles(modules);
  return modules;
}

/** Enabled modules visible to the caller (menu items already filtered by permission server-side). */
export function useUiModules() {
  const { status } = useAuth();
  return useQuery({
    queryKey: qk.uiModules,
    queryFn: fetchUiModules,
    enabled: status === 'authenticated',
    staleTime: 60_000,
  });
}
