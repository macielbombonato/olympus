import { useState } from 'react';
import { Button, Group, Modal, Stack } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useTranslation } from 'react-i18next';
import { getFieldErrors } from '../../api/errors';
import { registryApi } from '../../api/registry';
import type { Module } from '../../api/types';
import { notifyError, notifySuccess } from '../../lib/notify';
import { ModuleFields, moduleValidators, type ModuleFormValues } from './ModuleFields';
import { invalidateModuleQueries } from './moduleQueries';

export function EditModuleModal({ module, onClose }: { module: Module | null; onClose: () => void }) {
  const { t } = useTranslation(['modules', 'common']);
  return (
    <Modal opened={!!module} onClose={onClose} size="lg" title={module ? t('modules:edit.title', { name: module.name }) : ''}>
      {module && <EditForm key={module.id} module={module} onClose={onClose} />}
    </Modal>
  );
}

function EditForm({ module, onClose }: { module: Module; onClose: () => void }) {
  const { t } = useTranslation(['modules', 'common']);
  const [saving, setSaving] = useState(false);
  const form = useForm<ModuleFormValues>({
    initialValues: {
      key: module.key,
      name: module.name,
      description: module.description ?? '',
      baseUrl: module.baseUrl,
      routePrefix: module.routePrefix,
      healthPath: module.healthPath ?? '',
      uiUrl: module.uiUrl ?? '',
      icon: module.icon ?? '',
      enabled: module.enabled,
    },
    validate: moduleValidators(t),
  });

  const submit = form.onSubmit(async (v) => {
    setSaving(true);
    try {
      // PUT takes the full body: keep manifest-derived data (menu, permissions, i18n...) untouched.
      const saved = await registryApi.update(module.id, {
        key: module.key,
        name: v.name.trim(),
        description: v.description.trim() || null,
        version: module.version,
        baseUrl: v.baseUrl.trim(),
        routePrefix: v.routePrefix.trim(),
        healthPath: v.healthPath.trim() || null,
        uiUrl: v.uiUrl.trim() || null,
        icon: v.icon.trim() || null,
        enabled: v.enabled,
        menuItems: module.menuItems,
        permissions: module.permissions,
        publicPaths: module.publicPaths,
        i18n: module.i18n,
      });
      await invalidateModuleQueries();
      notifySuccess(t('modules:toast.updated', { name: saved.name }));
      onClose();
    } catch (e) {
      form.setErrors(getFieldErrors(e));
      notifyError(e);
    } finally {
      setSaving(false);
    }
  });

  return (
    <form onSubmit={submit} noValidate>
      <Stack>
        <ModuleFields form={form} editing />
        <Group justify="flex-end">
          <Button variant="default" onClick={onClose}>
            {t('common:actions.cancel')}
          </Button>
          <Button type="submit" loading={saving}>
            {t('common:actions.save')}
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
