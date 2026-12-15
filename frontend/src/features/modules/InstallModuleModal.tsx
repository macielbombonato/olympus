import { useEffect, useState } from 'react';
import {
  Alert,
  Button,
  FileInput,
  Group,
  Modal,
  PasswordInput,
  Stack,
  Tabs,
  Text,
  TextInput,
} from '@mantine/core';
import { useMutation } from '@tanstack/react-query';
import { IconBrandGit, IconFileZip, IconShieldLock } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';
import { deploymentsApi } from '../../api/deployments';
import { getErrorMessage } from '../../api/errors';
import { queryClient, qk } from '../../api/queryClient';
import type { ModuleDeployment } from '../../api/types';
import { notifyError, notifySuccess } from '../../lib/notify';

const SLUG_RE = /^[a-z][a-z0-9-]{1,39}$/;

interface InstallModuleModalProps {
  opened: boolean;
  onClose: () => void;
  /** When set, the modal opens in update mode for an existing hosted module. */
  existing?: ModuleDeployment | null;
  onStarted?: (slug: string) => void;
}

export function InstallModuleModal({ opened, onClose, existing, onStarted }: InstallModuleModalProps) {
  const { t } = useTranslation(['modules', 'common']);
  const isUpdate = Boolean(existing);
  const [tab, setTab] = useState<'git' | 'zip'>(existing?.sourceType === 'ZIP' ? 'zip' : 'git');
  const [slug, setSlug] = useState('');
  const [gitUrl, setGitUrl] = useState('');
  const [gitRef, setGitRef] = useState('');
  const [gitToken, setGitToken] = useState('');
  const [githubToken, setGithubToken] = useState('');
  const [baseUrl, setBaseUrl] = useState('');
  const [zipFile, setZipFile] = useState<File | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!opened) return;
    setError(null);
    setGitToken('');
    setGithubToken('');
    setZipFile(null);
    if (existing) {
      setTab(existing.sourceType === 'ZIP' ? 'zip' : 'git');
      setSlug(existing.slug);
      setGitUrl(existing.gitUrl ?? '');
      setGitRef(existing.gitRef ?? '');
      setBaseUrl(existing.baseUrl ?? '');
    } else {
      setTab('git');
      setSlug('');
      setGitUrl('');
      setGitRef('');
      setBaseUrl('');
    }
  }, [opened, existing]);

  const submit = useMutation({
    mutationFn: async () => {
      const cleanSlug = slug.trim().toLowerCase();
      if (!SLUG_RE.test(cleanSlug)) {
        throw new Error(t('modules:deploy.validation.slug'));
      }
      if (tab === 'git') {
        if (isUpdate && existing?.sourceType === 'GIT') {
          return deploymentsApi.updateGit(cleanSlug, {
            gitRef: gitRef.trim() || undefined,
            gitToken: gitToken.trim() || undefined,
            githubToken: githubToken.trim() || undefined,
            baseUrl: baseUrl.trim() || undefined,
          });
        }
        if (!gitUrl.trim().toLowerCase().startsWith('https://')) {
          throw new Error(t('modules:deploy.validation.gitUrl'));
        }
        return deploymentsApi.deployGit({
          slug: cleanSlug,
          gitUrl: gitUrl.trim(),
          gitRef: gitRef.trim() || undefined,
          gitToken: gitToken.trim() || undefined,
          githubToken: githubToken.trim() || undefined,
          baseUrl: baseUrl.trim() || undefined,
        });
      }
      if (!zipFile) {
        throw new Error(t('modules:deploy.validation.zipRequired'));
      }
      return deploymentsApi.deployZip(cleanSlug, zipFile, {
        githubToken: githubToken.trim() || undefined,
        baseUrl: baseUrl.trim() || undefined,
      });
    },
    onSuccess: (dep) => {
      notifySuccess(t(isUpdate ? 'modules:deploy.toast.updateStarted' : 'modules:deploy.toast.installStarted', { slug: dep.slug }));
      void queryClient.invalidateQueries({ queryKey: qk.deployments });
      onStarted?.(dep.slug);
      onClose();
    },
    onError: (e) => {
      setError(getErrorMessage(e, t('common:errors.unexpected')));
      notifyError(e);
    },
  });

  return (
    <Modal
      opened={opened}
      onClose={onClose}
      title={isUpdate ? t('modules:deploy.modal.updateTitle', { slug: existing?.slug }) : t('modules:deploy.modal.installTitle')}
      size="lg"
    >
      <Stack gap="md">
        <Alert icon={<IconShieldLock size={16} />} color="yellow" variant="light">
          <Text size="xs">{t('modules:deploy.modal.securityNote')}</Text>
        </Alert>

        <TextInput
          label={t('modules:deploy.fields.slug')}
          description={t('modules:deploy.fields.slugHelp')}
          placeholder="kso-fy27"
          value={slug}
          disabled={isUpdate}
          required
          onChange={(e) => setSlug(e.currentTarget.value)}
        />

        <Tabs value={tab} onChange={(v) => setTab(v === 'zip' ? 'zip' : 'git')}>
          <Tabs.List>
            <Tabs.Tab value="git" leftSection={<IconBrandGit size={14} />}>
              {t('modules:deploy.tabs.git')}
            </Tabs.Tab>
            <Tabs.Tab value="zip" leftSection={<IconFileZip size={14} />}>
              {t('modules:deploy.tabs.zip')}
            </Tabs.Tab>
          </Tabs.List>

          <Tabs.Panel value="git" pt="md">
            <Stack gap="sm">
              <TextInput
                label={t('modules:deploy.fields.gitUrl')}
                description={t('modules:deploy.fields.gitUrlHelp')}
                placeholder="https://github.com/org/olympus-my-module.git"
                value={gitUrl}
                disabled={isUpdate && existing?.sourceType === 'GIT'}
                required
                onChange={(e) => setGitUrl(e.currentTarget.value)}
              />
              <TextInput
                label={t('modules:deploy.fields.gitRef')}
                placeholder="main"
                value={gitRef}
                onChange={(e) => setGitRef(e.currentTarget.value)}
              />
              <PasswordInput
                label={t('modules:deploy.fields.gitToken')}
                description={t('modules:deploy.fields.tokenTransientHelp')}
                value={gitToken}
                onChange={(e) => setGitToken(e.currentTarget.value)}
              />
            </Stack>
          </Tabs.Panel>

          <Tabs.Panel value="zip" pt="md">
            <Stack gap="sm">
              <FileInput
                label={t('modules:deploy.fields.zipFile')}
                description={t('modules:deploy.fields.zipFileHelp')}
                accept=".zip,application/zip"
                value={zipFile}
                onChange={setZipFile}
                required
              />
            </Stack>
          </Tabs.Panel>
        </Tabs>

        <PasswordInput
          label={t('modules:deploy.fields.githubToken')}
          description={t('modules:deploy.fields.githubTokenHelp')}
          value={githubToken}
          onChange={(e) => setGithubToken(e.currentTarget.value)}
        />

        <TextInput
          label={t('modules:deploy.fields.baseUrl')}
          description={t('modules:deploy.fields.baseUrlHelp')}
          placeholder="http://my-module:8090"
          value={baseUrl}
          onChange={(e) => setBaseUrl(e.currentTarget.value)}
        />

        {error && (
          <Alert color="red" variant="light">
            <Text size="xs">{error}</Text>
          </Alert>
        )}

        <Group justify="flex-end" mt="xs">
          <Button variant="default" onClick={onClose} disabled={submit.isPending}>
            {t('common:actions.cancel')}
          </Button>
          <Button onClick={() => submit.mutate()} loading={submit.isPending}>
            {isUpdate ? t('modules:deploy.actions.update') : t('modules:deploy.actions.install')}
          </Button>
        </Group>
      </Stack>
    </Modal>
  );
}
