import { Badge } from '@mantine/core';

export function actionColor(action: string): string {
  const a = action.toUpperCase();
  if (a.includes('DELETE') || a.includes('REMOVE')) return 'red';
  if (a.includes('CREATE') || a.includes('REGISTER')) return 'teal';
  if (a.includes('UPDATE') || a.includes('EDIT')) return 'blue';
  if (a.includes('LOGIN') || a.includes('SWITCH')) return 'violet';
  if (a.includes('LOGOUT')) return 'gray';
  if (a.includes('LOCK') || a.includes('FAIL') || a.includes('DENIED')) return 'orange';
  return 'cyan';
}

export function ActionBadge({ action }: { action: string }) {
  return (
    <Badge color={actionColor(action)} variant="light" size="sm">
      {action}
    </Badge>
  );
}
