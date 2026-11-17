import { SimpleGrid, Switch, Textarea, TextInput } from '@mantine/core';
import type { UseFormReturnType } from '@mantine/form';
import { useTranslation } from 'react-i18next';
import { ModuleIcon } from '../../layout/iconMap';

export interface ModuleFormValues {
  key: string;
  name: string;
  description: string;
  baseUrl: string;
  routePrefix: string;
  healthPath: string;
  uiUrl: string;
  icon: string;
  enabled: boolean;
}

export function moduleValidators(t: (k: string) => string) {
  return {
    key: (v: string) => (/^[a-z][a-z0-9-]{1,40}$/.test(v) ? null : t('modules:validation.key')),
    name: (v: string) => (v.trim() ? null : t('common:validation.required')),
    baseUrl: (v: string) => (/^https?:\/\/[^\s/]+/.test(v.trim()) ? null : t('modules:validation.baseUrl')),
    routePrefix: (v: string) => (/^[a-z0-9][a-z0-9-]{0,40}$/.test(v) ? null : t('modules:validation.routePrefix')),
  };
}

/** Shared editable fields for the register wizard (step 2) and the edit modal. */
export function ModuleFields({ form, editing }: { form: UseFormReturnType<ModuleFormValues>; editing: boolean }) {
  const { t } = useTranslation(['modules', 'common']);
  return (
    <>
      <SimpleGrid cols={{ base: 1, sm: 2 }}>
        <TextInput
          label={t('modules:fields.key')}
          description={editing ? t('modules:fields.keyImmutable') : t('modules:fields.keyHelp')}
          disabled={editing}
          required
          ff="monospace"
          {...form.getInputProps('key')}
        />
        <TextInput label={t('modules:fields.name')} required {...form.getInputProps('name')} />
      </SimpleGrid>
      <Textarea label={t('modules:fields.description')} autosize minRows={2} {...form.getInputProps('description')} />
      <SimpleGrid cols={{ base: 1, sm: 2 }}>
        <TextInput
          label={t('modules:fields.baseUrl')}
          description={t('modules:fields.baseUrlHelp')}
          required
          ff="monospace"
          {...form.getInputProps('baseUrl')}
        />
        <TextInput
          label={t('modules:fields.routePrefix')}
          description={t('modules:fields.routePrefixHelp', { prefix: form.values.routePrefix || '…' })}
          required
          ff="monospace"
          {...form.getInputProps('routePrefix')}
        />
        <TextInput label={t('modules:fields.healthPath')} placeholder="/actuator/health" ff="monospace" {...form.getInputProps('healthPath')} />
        <TextInput
          label={t('modules:fields.uiUrl')}
          placeholder={`/api/modules/${form.values.routePrefix || 'example'}/ui/index.html`}
          ff="monospace"
          {...form.getInputProps('uiUrl')}
        />
        <TextInput
          label={t('modules:fields.icon')}
          description={t('modules:fields.iconHelp')}
          leftSection={<ModuleIcon icon={form.values.icon} size={16} />}
          {...form.getInputProps('icon')}
        />
      </SimpleGrid>
      <Switch label={t('modules:fields.enabled')} {...form.getInputProps('enabled', { type: 'checkbox' })} />
    </>
  );
}
