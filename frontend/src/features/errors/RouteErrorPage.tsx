import { Button, Code, Collapse, Stack } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { IconBug } from '@tabler/icons-react';
import { isRouteErrorResponse, useRouteError } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { ErrorScreen } from './ErrorScreen';
import { NotFoundPage } from './NotFoundPage';

/** Generic error boundary for the router (render errors, failed lazy chunks, ...). */
export function RouteErrorPage() {
  const { t } = useTranslation(['errors', 'common']);
  const error = useRouteError();
  const [opened, { toggle }] = useDisclosure(false);

  if (isRouteErrorResponse(error) && error.status === 404) return <NotFoundPage fullHeight />;

  const message =
    error instanceof Error ? `${error.name}: ${error.message}` : isRouteErrorResponse(error) ? `${error.status} ${error.statusText}` : String(error);

  return (
    <ErrorScreen
      fullHeight
      icon={<IconBug size={36} />}
      title={t('errors:generic.title')}
      description={t('errors:generic.description')}
      actions={
        <Stack align="center" gap="xs">
          <Button onClick={() => window.location.reload()}>{t('common:actions.reload')}</Button>
          <Button variant="subtle" size="xs" onClick={toggle}>
            {opened ? t('errors:generic.hideDetails') : t('errors:generic.showDetails')}
          </Button>
          <Collapse expanded={opened}>
            <Code block maw={480} style={{ whiteSpace: 'pre-wrap', textAlign: 'left' }}>
              {message}
            </Code>
          </Collapse>
        </Stack>
      }
    />
  );
}
