import { useEffect, useState } from 'react';
import { CloseButton, TextInput, type TextInputProps } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { IconSearch } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';

/** Debounced search box (300ms) with clear button; Escape clears. */
export function SearchInput({
  value,
  onChange,
  placeholder,
  ...rest
}: { value: string; onChange: (v: string) => void } & Omit<TextInputProps, 'value' | 'onChange'>) {
  const { t } = useTranslation('common');
  const [local, setLocal] = useState(value);
  const [debounced] = useDebouncedValue(local, 300);

  useEffect(() => setLocal(value), [value]);
  useEffect(() => {
    if (debounced !== value) onChange(debounced);
    // Only react to the debounced value; `value`/`onChange` change on every parent render.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [debounced]);

  const label = placeholder ?? t('common:search');
  return (
    <TextInput
      aria-label={label}
      placeholder={label}
      leftSection={<IconSearch size={16} />}
      value={local}
      onChange={(e) => setLocal(e.currentTarget.value)}
      onKeyDown={(e) => {
        if (e.key === 'Escape') setLocal('');
      }}
      rightSection={local ? <CloseButton size="sm" aria-label={t('common:actions.clear')} onClick={() => setLocal('')} /> : null}
      {...rest}
    />
  );
}
