import type { ReactNode } from 'react';
import { Anchor, Breadcrumbs, Group, Stack, Text, Title } from '@mantine/core';
import { Link } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { useDocumentTitle } from '@mantine/hooks';

export interface Crumb {
  label: string;
  to?: string;
}

export function PageHeader({
  title,
  description,
  breadcrumbs,
  actions,
}: {
  title: string;
  description?: ReactNode;
  breadcrumbs?: Crumb[];
  actions?: ReactNode;
}) {
  const { t } = useTranslation('common');
  useDocumentTitle(`${title} · Olympus`);
  const crumbs: Crumb[] = [{ label: t('common:nav.home'), to: '/' }, ...(breadcrumbs ?? [])];

  return (
    <Stack gap={6} mb="lg">
      <Breadcrumbs separatorMargin={6} fz="sm" aria-label={t('common:a11y.breadcrumbs')}>
        {crumbs.map((c, i) =>
          c.to && i < crumbs.length - 1 ? (
            <Anchor key={i} component={Link} to={c.to} size="sm" c="dimmed">
              {c.label}
            </Anchor>
          ) : (
            <Text key={i} size="sm" c={i === crumbs.length - 1 ? undefined : 'dimmed'}>
              {c.label}
            </Text>
          ),
        )}
      </Breadcrumbs>
      <Group justify="space-between" align="flex-end" wrap="wrap" gap="sm">
        <div>
          <Title order={2}>{title}</Title>
          {description && (
            <Text c="dimmed" size="sm" mt={4}>
              {description}
            </Text>
          )}
        </div>
        {actions && <Group gap="xs">{actions}</Group>}
      </Group>
    </Stack>
  );
}
