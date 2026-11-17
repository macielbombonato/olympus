import { qk, queryClient } from '../../api/queryClient';

/** Module changes affect the admin list, the sidebar (ui/modules) and the permission catalog. */
export function invalidateModuleQueries() {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: qk.modules }),
    queryClient.invalidateQueries({ queryKey: qk.uiModules }),
    queryClient.invalidateQueries({ queryKey: qk.permissions }),
  ]);
}
