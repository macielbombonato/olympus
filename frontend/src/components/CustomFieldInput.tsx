import { Checkbox, Group, MultiSelect, NumberInput, Radio, Select, Textarea, TextInput } from '@mantine/core';
import { DateInput } from '@mantine/dates';
import type { CustomField } from '../api/types';

export function splitMulti(value: string | null | undefined): string[] {
  return value ? value.split(',').map((v) => v.trim()).filter(Boolean) : [];
}

/** Renders the right Mantine control for a tenant custom field. Values are always strings (multi → "a,b"). */
export function CustomFieldInput({
  field,
  value,
  onChange,
  error,
  disabled,
}: {
  field: CustomField;
  value: string | null;
  onChange: (value: string | null) => void;
  error?: string | null;
  disabled?: boolean;
}) {
  const common = { label: field.label, required: field.required, error: error ?? undefined, disabled };
  const options = field.options ?? [];

  switch (field.type) {
    case 'TEXT':
      return <TextInput {...common} value={value ?? ''} onChange={(e) => onChange(e.currentTarget.value)} />;
    case 'TEXTAREA':
      return (
        <Textarea {...common} autosize minRows={2} value={value ?? ''} onChange={(e) => onChange(e.currentTarget.value)} />
      );
    case 'NUMBER':
      return (
        <NumberInput
          {...common}
          value={value === null || value === '' ? '' : Number(value)}
          onChange={(v) => onChange(v === '' ? null : String(v))}
        />
      );
    case 'DATE':
      return (
        <DateInput
          {...common}
          clearable
          valueFormat="L"
          value={value || null}
          onChange={(v) => onChange(v ?? null)}
        />
      );
    case 'CHECKBOX':
      return (
        <Checkbox
          label={field.label}
          disabled={disabled}
          error={error ?? undefined}
          checked={value === 'true'}
          onChange={(e) => onChange(e.currentTarget.checked ? 'true' : 'false')}
        />
      );
    case 'SELECT':
      return <Select {...common} clearable searchable data={options} value={value || null} onChange={(v) => onChange(v)} />;
    case 'SELECT_MULTIPLE':
      return (
        <MultiSelect
          {...common}
          clearable
          searchable
          data={options}
          value={splitMulti(value)}
          onChange={(v) => onChange(v.length ? v.join(',') : null)}
        />
      );
    case 'RADIO':
      return (
        <Radio.Group {...common} value={value ?? ''} onChange={(v) => onChange(v)}>
          <Group mt={6} gap="md">
            {options.map((o) => (
              <Radio key={o} value={o} label={o} disabled={disabled} />
            ))}
          </Group>
        </Radio.Group>
      );
    default: {
      const exhaustive: never = field.type;
      return exhaustive;
    }
  }
}

/** Validation for required custom fields (used by user/profile forms). */
export function validateCustomFields(fields: CustomField[], values: Record<string, string | null>, requiredMsg: string) {
  const errors: Record<string, string> = {};
  fields.forEach((f) => {
    if (!f.required) return;
    const v = values[f.id];
    if (v == null || v === '' || (f.type === 'CHECKBOX' && v !== 'true')) errors[f.id] = requiredMsg;
  });
  return errors;
}
