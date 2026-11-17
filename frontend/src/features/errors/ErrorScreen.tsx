import type { ReactNode } from 'react';
import { Center, Group, Stack, Text, ThemeIcon, Title } from '@mantine/core';

export function ErrorScreen({
  code,
  icon,
  title,
  description,
  actions,
  fullHeight = false,
}: {
  code?: string;
  icon: ReactNode;
  title: string;
  description: string;
  actions?: ReactNode;
  fullHeight?: boolean;
}) {
  return (
    <Center mih={fullHeight ? '100vh' : '60vh'} p="md">
      <Stack align="center" gap="sm" maw={480} ta="center">
        <ThemeIcon size={72} radius="xl" variant="light">
          {icon}
        </ThemeIcon>
        {code && (
          <Text fw={800} fz={48} c="dimmed" lh={1}>
            {code}
          </Text>
        )}
        <Title order={2}>{title}</Title>
        <Text c="dimmed">{description}</Text>
        {actions && <Group mt="sm">{actions}</Group>}
      </Stack>
    </Center>
  );
}