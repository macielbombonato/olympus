import { useState } from 'react';
import {
  Alert,
  Anchor,
  Badge,
  Button,
  Drawer,
  Group,
  ScrollArea,
  Skeleton,
  Stack,
  Tabs,
  Text,
  Textarea,
  TextInput,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { useQuery } from '@tanstack/react-query';
import { IconCrown, IconShieldCheck, IconUsers } from '@tabler/icons-react';
import { Link } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { groupsApi } from '../../api/auth';
import { getFieldErrors } from '../../api/errors';
import { qk, queryClient } from '../../api/queryClient';
import type { Group as GroupT } from '../../api/types';
import { P } from '../../auth/permissions';
import { useAuth } from '../../auth/useAuth';
import { Empty } from '../../components/Empty';
import { PermissionPicker } from '../../components/PermissionPicker';
import { StatusBadge } from '../../components/StatusBadge';
import { UserAvatar } from '../../components/UserAvatar';
import { notifyError, notifySuccess } from '../../lib/notify';
import { RootBadge } from './RootBadge';

export function GroupDrawer({ opened, groupId, onClose }: { opened: boolean; groupId: string | null; onClose: () => void }) {
  const { t } = useTranslation(['groups', 'common']);
  const { data: group, isLoading } = useQuery({
    queryKey: qk.group(groupId ?? ''),
    queryFn: () => groupsApi.get(groupId!),
    enabled: opened && !!groupId,
  });

  return (
    <Drawer
      opened={opened}
      onClose={onClose}
      size="xl"
      title={
        <Group gap="xs">
          <Text fw={700} fz="lg">
            {groupId ? group?.name ?? t('groups:drawer.loading') : t('groups:drawer.newTitle')}
          </Text>
          {group?.root && <RootBadge />}
        </Group>
      }
      scrollAreaComponent={ScrollArea.Autosize}
    >
      {groupId && (isLoading || !group) ? (
        <Stack>
          <Skeleton height={36} />
          <Skeleton height={80} />
          <Skeleton height={240} />
        </Stack>
      ) : (
        <GroupForm key={group?.id ?? 'new'} group={group} onClose={onClose} />
      )}
    </Drawer>
  );
}

function GroupForm({ group, onClose }: { group?: GroupT; onClose: () => void }) {
  const { t } = useTranslation(['groups', 'common']);
  const { hasPermission } = useAuth();
  const editing = !!group;
  const readOnly = editing ? !hasPermission(P.GROUP_EDIT) : !hasPermission(P.GROUP_CREATE);
  const [saving, setSaving] = useState(false);
  const [tab, setTab] = useState<string | null>('details');

  const form = useForm({
    initialValues: {
      name: group?.name ?? '',
      description: group?.description ?? '',
      permissions: group?.permissions ?? [],
    },
    validate: { name: (v) => (v.trim().length >= 2 ? null : t('groups:validation.name')) },
  });

  const submit = form.onSubmit(async (values) => {
    setSaving(true);
    try {
      const body = {
        name: values.name.trim(),
        description: values.description.trim() || null,
        permissions: group?.root ? group.permissions : values.permissions,
      };
      const saved = editing ? await groupsApi.update(group.id, body) : await groupsApi.create(body);
      await queryClient.invalidateQueries({ queryKey: ['groups'] });
      notifySuccess(editing ? t('groups:toast.updated', { name: saved.name }) : t('groups:toast.created', { name: saved.name }));
      onClose();
    } catch (e) {
      form.setErrors(getFieldErrors(e));
      setTab('details');
      notifyError(e);
    } finally {
      setSaving(false);
    }
  });

  return (
    <form onSubmit={submit} noValidate>
      <Tabs value={tab} onChange={setTab} keepMounted={false}>
        <Tabs.List mb="md">
          <Tabs.Tab value="details" leftSection={<IconShieldCheck size={16} />}>
            {t('groups:drawer.details')}
          </Tabs.Tab>
          {editing && (
            <Tabs.Tab
              value="members"
              leftSection={<IconUsers size={16} />}
              rightSection={<Badge size="xs" variant="light">{group.memberCount}</Badge>}
            >
              {t('groups:drawer.members')}
            </Tabs.Tab>
          )}
        </Tabs.List>

        <Tabs.Panel value="details">
          <Stack>
            {editing && (
              <Group gap="xs">
                <StatusBadge status={group.status} />
                {group.systemGroup && (
                  <Badge variant="outline" color="gray">
                    {t('groups:drawer.system')}
                  </Badge>
                )}
              </Group>
            )}
            <TextInput label={t('groups:fields.name')} required disabled={readOnly} data-autofocus {...form.getInputProps('name')} />
            <Textarea
              label={t('groups:fields.description')}
              autosize
              minRows={2}
              disabled={readOnly}
              {...form.getInputProps('description')}
            />
            <div>
              <Text fw={600} mb={6}>
                {t('groups:fields.permissions')}
              </Text>
              {group?.root ? (
                <Alert color="grape" icon={<IconCrown size={18} />} title={t('groups:root.badge')}>
                  {t('groups:root.description')}
                </Alert>
              ) : (
                <PermissionPicker
                  value={form.values.permissions}
                  onChange={(v) => form.setFieldValue('permissions', v)}
                  readOnly={readOnly}
                />
              )}
            </div>
            {!readOnly && (
              <Group justify="flex-end" pos="sticky" bottom={0} py="sm" bg="var(--mantine-color-body)">
                <Button variant="default" onClick={onClose}>
                  {t('common:actions.cancel')}
                </Button>
                <Button type="submit" loading={saving}>
                  {t('common:actions.save')}
                </Button>
              </Group>
            )}
          </Stack>
        </Tabs.Panel>

        {editing && (
          <Tabs.Panel value="members">
            <GroupMembers groupId={group.id} />
          </Tabs.Panel>
        )}
      </Tabs>
    </form>
  );
}

function GroupMembers({ groupId }: { groupId: string }) {
  const { t } = useTranslation(['groups', 'common']);
  const { hasPermission } = useAuth();
  const { data, isLoading } = useQuery({ queryKey: qk.groupMembers(groupId), queryFn: () => groupsApi.members(groupId) });
  const canView = hasPermission(P.USER_VIEW);

  if (isLoading) {
    return (
      <Stack>
        {Array.from({ length: 4 }).map((_, i) => (
          <Skeleton key={i} height={44} />
        ))}
      </Stack>
    );
  }
  if (!data?.length) {
    return <Empty icon={<IconUsers size={26} />} title={t('groups:members.empty')} description={t('groups:members.emptyHint')} />;
  }
  return (
    <Stack gap="xs">
      {data.map((u) => (
        <Group key={u.id} justify="space-between" wrap="nowrap" p="xs" style={{ borderRadius: 8, border: '1px solid var(--mantine-color-default-border)' }}>
          <Group gap="sm" wrap="nowrap">
            <UserAvatar name={u.name} fileId={u.avatarFileId} radius="xl" />
            <div>
              {canView ? (
                <Anchor component={Link} to={`/users/${u.id}`} size="sm" fw={600}>
                  {u.name}
                </Anchor>
              ) : (
                <Text size="sm" fw={600}>
                  {u.name}
                </Text>
              )}
              <Text size="xs" c="dimmed">
                @{u.username} · {u.email}
              </Text>
            </div>
          </Group>
          {u.status && <StatusBadge status={u.status} />}
        </Group>
      ))}
    </Stack>
  );
}
