import { Text, Tooltip, type TextProps } from '@mantine/core';
import dayjs from 'dayjs';
import { useTranslation } from 'react-i18next';

export function formatDateTime(iso: string | null | undefined): string {
  return iso ? dayjs(iso).format('LLL') : '—';
}

/** "3 minutes ago" with the absolute timestamp in a tooltip. Re-renders on language change. */
export function RelativeTime({ value, ...rest }: { value: string | null | undefined } & TextProps) {
  const { t, i18n } = useTranslation('common');
  if (!value) {
    return (
      <Text span c="dimmed" {...rest}>
        {t('common:never')}
      </Text>
    );
  }
  const d = dayjs(value);
  return (
    <Tooltip label={d.format('LLLL')} key={i18n.language}>
      <Text span {...rest}>
        <time dateTime={value}>{d.fromNow()}</time>
      </Text>
    </Tooltip>
  );
}
