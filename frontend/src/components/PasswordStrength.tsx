import { Box, Progress, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';

const RULES = [
  { key: 'length', test: (v: string) => v.length >= 8 },
  { key: 'lower', test: (v: string) => /[a-z]/.test(v) },
  { key: 'upper', test: (v: string) => /[A-Z]/.test(v) },
  { key: 'digit', test: (v: string) => /\d/.test(v) },
  { key: 'symbol', test: (v: string) => /[^A-Za-z0-9]/.test(v) },
] as const;

export const MIN_PASSWORD_LENGTH = 8;

export function passwordScore(value: string): number {
  return RULES.filter((r) => r.test(value)).length;
}

/** Inline password strength meter (guidance only; the backend enforces the real policy). */
export function PasswordStrength({ value }: { value: string }) {
  const { t } = useTranslation('common');
  if (!value) return null;
  const score = passwordScore(value);
  const color = score <= 2 ? 'red' : score <= 3 ? 'yellow' : 'teal';
  return (
    <Box mt={6} aria-live="polite">
      <Progress value={(score / RULES.length) * 100} color={color} size="xs" />
      <Text size="xs" c="dimmed" mt={4}>
        {t(`common:password.strength${score <= 2 ? 'Weak' : score <= 3 ? 'Medium' : 'Strong'}`)}
        {RULES.filter((r) => !r.test(value)).length > 0 &&
          ` · ${t('common:password.missing')}: ${RULES.filter((r) => !r.test(value))
            .map((r) => t(`common:password.rule.${r.key}`))
            .join(', ')}`}
      </Text>
    </Box>
  );
}
