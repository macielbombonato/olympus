import type { ReactNode } from 'react';
import { Text } from '@mantine/core';

export function Detail({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div>
      <Text size="xs" tt="uppercase" fw={700} c="dimmed">
        {label}
      </Text>
      <Text size="sm" component="div" mt={2}>
        {children ?? '—'}
      </Text>
    </div>
  );
}
