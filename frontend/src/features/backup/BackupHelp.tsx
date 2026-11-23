import { Accordion, Alert, List, Stack, Text } from '@mantine/core';
import { IconInfoCircle } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';

const RECOVERY_STEPS = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '10'] as const;

export function BackupHelp() {
  const { t } = useTranslation('backup');
  return (
    <Stack gap="sm">
      <Alert color="blue" icon={<IconInfoCircle size={18} />} title={t('help.title')}>
        <Text size="sm">{t('help.intro')}</Text>
      </Alert>
      <Accordion variant="separated" multiple>
        <Accordion.Item value="included">
          <Accordion.Control>{t('help.included.title')}</Accordion.Control>
          <Accordion.Panel>
            <List size="sm" spacing={4}>
              <List.Item>{t('help.included.databases')}</List.Item>
              <List.Item>{t('help.included.files')}</List.Item>
              <List.Item>{t('help.included.modules')}</List.Item>
            </List>
          </Accordion.Panel>
        </Accordion.Item>
        <Accordion.Item value="notIncluded">
          <Accordion.Control>{t('help.notIncluded.title')}</Accordion.Control>
          <Accordion.Panel>
            <List size="sm" spacing={4}>
              <List.Item>{t('help.notIncluded.secrets')}</List.Item>
              <List.Item>{t('help.notIncluded.sessions')}</List.Item>
              <List.Item>{t('help.notIncluded.modules')}</List.Item>
              <List.Item>{t('help.notIncluded.cluster')}</List.Item>
            </List>
          </Accordion.Panel>
        </Accordion.Item>
        <Accordion.Item value="recover">
          <Accordion.Control>{t('help.recover.title')}</Accordion.Control>
          <Accordion.Panel>
            <List type="ordered" size="sm" spacing={4}>
              {RECOVERY_STEPS.map((step) => (
                <List.Item key={step}>{t(`help.recover.step${step}`)}</List.Item>
              ))}
            </List>
          </Accordion.Panel>
        </Accordion.Item>
      </Accordion>
    </Stack>
  );
}
