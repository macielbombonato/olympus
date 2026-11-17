import { useMutation } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { authApi } from '../../api/auth';
import { queryClient } from '../../api/queryClient';
import { useAuth } from '../../auth/useAuth';
import { notifyError, notifySuccess } from '../../lib/notify';

/** POST /auth/switch-tenant → replace tokens, reload `me` and every cached query (menus included). */
export function useSwitchTenant() {
  const { t } = useTranslation('tenants');
  const { applyTokenResponse, reloadMe } = useAuth();
  const navigate = useNavigate();
  return useMutation({
    mutationFn: (tenantId: string) => authApi.switchTenant(tenantId),
    onSuccess: async (tr) => {
      applyTokenResponse(tr);
      queryClient.removeQueries();
      await reloadMe();
      notifySuccess(t('tenants:switch.success', { name: tr.user.tenant.name }));
      navigate('/');
    },
    onError: (e) => notifyError(e, t('tenants:switch.error')),
  });
}
