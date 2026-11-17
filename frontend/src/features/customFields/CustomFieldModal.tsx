import { useState } from 'react';
import {
  Button,
  Card,
  Group,
  Modal,
  NumberInput,
  Select,
  SimpleGrid,
  Stack,
  Switch,
  TagsInput,
  Text,
  TextInput,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { useTranslation } from 'react-i18next';
import { coreApi } from '../../api/core';
import { getFieldErrors } from '../../api/errors';
import { qk, queryClient } from '../../api/queryClient';
import { CUSTOM_FIELD_TYPES, type CustomField, type CustomFieldType } from '../../api/types';
import { CustomFieldInput } from '../../components/CustomFieldInput';
import { notifyError, notifySuccess } from '../../lib/notify';

export const TYPES_WITH_OPTIONS: readonly CustomFieldType[] = ['SELECT', 'SELECT_MULTIPLE', 'RADIO'];

export function CustomFieldModal({
  field,
  opened,
  onClose,
  nextSortOrder,
}: {
  field: CustomField | null;
  opened: boolean;
  onClose: () => void;
  nextSortOrder: number;
}) {
  const { t } = useTranslation(['customFields', 'common']);
  return (
    <Modal
      opened={opened}
      onClose={onClose}
      size="lg"
      title={field ? t('customFields:modal.editTitle', { label: field.label }) : t('customFields:modal.newTitle')}
    >
      {opened && <CustomFieldForm key={field?.id ?? 'new'} field={field} onClose={onClose} nextSortOrder={nextSortOrder} />}
    </Modal>
  );
}

function CustomFieldForm({ field, onClose, nextSortOrder }: { field: CustomField | null; onClose: () => void; nextSortOrder: number }) {
  const { t } = useTranslation(['customFields', 'common']);
  const [saving, setSaving] = useState(false);
  const form = useForm({
    initialValues: {
      name: field?.name ?? '',
      label: field?.label ?? '',
      type: (field?.type ?? 'TEXT') as CustomFieldType,
      options: field?.options ?? [],
      defaultValue: field?.defaultValue ?? null,
      required: field?.required ?? false,
      sortOrder: field?.sortOrder ?? nextSortOrder,
    },
    validate: {
      name: (v) => (/^[a-zA-Z][a-zA-Z0-9_]{0,63}$/.test(v) ? null : t('customFields:validation.name')),
      label: (v) => (v.trim() ? null : t('common:validation.required')),
      options: (v, values) =>
        TYPES_WITH_OPTIONS.includes(values.type) && v.length === 0 ? t('customFields:validation.options') : null,
    },
  });

  const hasOptions = TYPES_WITH_OPTIONS.includes(form.values.type);

  const submit = form.onSubmit(async (values) => {
    setSaving(true);
    try {
      const body = {
        ...values,
        label: values.label.trim(),
        options: hasOptions ? values.options : [],
        defaultValue: values.defaultValue === '' ? null : values.defaultValue,
        sortOrder: Number(values.sortOrder) || 0,
      };
      if (field) await coreApi.updateCustomField(field.id, body);
      else await coreApi.createCustomField(body);
      await queryClient.invalidateQueries({ queryKey: qk.customFields });
      notifySuccess(field ? t('customFields:toast.updated', { label: body.label }) : t('customFields:toast.created', { label: body.label }));
      onClose();
    } catch (e) {
      form.setErrors(getFieldErrors(e));
      notifyError(e);
    } finally {
      setSaving(false);
    }
  });

  const preview: CustomField = {
    id: 'preview',
    name: form.values.name,
    label: form.values.label || t('customFields:modal.previewLabel'),
    type: form.values.type,
    options: form.values.options,
    defaultValue: form.values.defaultValue,
    required: form.values.required,
    sortOrder: 0,
  };

  return (
    <form onSubmit={submit} noValidate>
      <Stack>
        <SimpleGrid cols={{ base: 1, sm: 2 }}>
          <TextInput
            label={t('customFields:fields.name')}
            description={t('customFields:fields.nameHelp')}
            required
            data-autofocus
            ff="monospace"
            {...form.getInputProps('name')}
          />
          <TextInput label={t('customFields:fields.label')} required {...form.getInputProps('label')} />
          <Select
            label={t('customFields:fields.type')}
            data={CUSTOM_FIELD_TYPES.map((ty) => ({ value: ty, label: t(`customFields:types.${ty}`) }))}
            allowDeselect={false}
            {...form.getInputProps('type')}
            onChange={(v) => {
              if (!v) return;
              form.setFieldValue('type', v as CustomFieldType);
              form.setFieldValue('defaultValue', null);
            }}
          />
          <NumberInput label={t('customFields:fields.sortOrder')} allowDecimal={false} {...form.getInputProps('sortOrder')} />
        </SimpleGrid>
        {hasOptions && (
          <TagsInput
            label={t('customFields:fields.options')}
            description={t('customFields:fields.optionsHelp')}
            placeholder={t('customFields:fields.optionsPlaceholder')}
            clearable
            splitChars={[',', ';']}
            required
            {...form.getInputProps('options')}
          />
        )}
        <Switch label={t('customFields:fields.required')} {...form.getInputProps('required', { type: 'checkbox' })} />
        <Card withBorder padding="md" bg="var(--mantine-color-default-hover)">
          <Text size="xs" tt="uppercase" fw={700} c="dimmed" mb="xs">
            {t('customFields:modal.defaultAndPreview')}
          </Text>
          <CustomFieldInput
            key={`${form.values.type}-${form.values.options.join('|')}`}
            field={preview}
            value={form.values.defaultValue}
            onChange={(v) => form.setFieldValue('defaultValue', v)}
          />
        </Card>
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
