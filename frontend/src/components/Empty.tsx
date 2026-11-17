import type { ReactNode } from 'react';
import { EmptyState } from '@mantine/core';
import { IconMoodEmpty } from '@tabler/icons-react';

export function Empty({
  title,
  description,
  icon,
  action,
}: {
  title: string;
  description?: ReactNode;
  icon?: ReactNode;
  action?: ReactNode;
}) {
  return (
    <EmptyState
      py="xl"
      variant="light"
      title={title}
      description={description}
      icon={icon ?? <IconMoodEmpty size={28} stroke={1.5} />}
    >
      {action && <EmptyState.Actions>{action}</EmptyState.Actions>}
    </EmptyState>
  );
}
