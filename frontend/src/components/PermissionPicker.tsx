import { useMemo, useState } from 'react';
import {
  Accordion,
  Alert,
  Badge,
  Box,
  Checkbox,
  Code,
  Group,
  SimpleGrid,
  Skeleton,
  Stack,
  Text,
  Tooltip,
} from '@mantine/core';
import { IconInfoCircle, IconShieldLock } from '@tabler/icons-react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { qk } from '../api/queryClient';
import { registryApi } from '../api/registry';
import type { PermissionDef } from '../api/types';
import { useUiModules } from '../modules-host/useUiModules';
import { SearchInput } from './SearchInput';

interface SourceGroup {
  source: string;
  categories: { category: string; items: PermissionDef[] }[];
  all: PermissionDef[];
}

const UNKNOWN_SOURCE = '__unknown__';

/** Groups the catalog by source ("core" first, then modules A→Z) and category. */
export function groupPermissions(catalog: PermissionDef[], extraKeys: readonly string[] = []): SourceGroup[] {
  const known = new Set(catalog.map((p) => p.key));
  const unknown = extraKeys
    .filter((k) => !known.has(k))
    .map<PermissionDef>((key) => ({ key, description: '', source: UNKNOWN_SOURCE, category: null }));

  const bySource = new Map<string, PermissionDef[]>();
  [...catalog, ...unknown].forEach((p) => {
    const list = bySource.get(p.source) ?? [];
    list.push(p);
    bySource.set(p.source, list);
  });

  const order = (s: string) => (s === 'core' ? '0' : s === UNKNOWN_SOURCE ? '2' : `1${s}`);
  return [...bySource.entries()]
    .sort(([a], [b]) => order(a).localeCompare(order(b)))
    .map(([source, items]) => {
      const byCat = new Map<string, PermissionDef[]>();
      items.forEach((p) => {
        const cat = p.category || '';
        byCat.set(cat, [...(byCat.get(cat) ?? []), p]);
      });
      return {
        source,
        all: items,
        categories: [...byCat.entries()]
          .sort(([a], [b]) => a.localeCompare(b))
          .map(([category, list]) => ({ category, items: list.sort((x, y) => x.key.localeCompare(y.key)) })),
      };
    });
}

export function PermissionPicker({
  value,
  onChange,
  readOnly = false,
  inherited = [],
  showHelp = true,
}: {
  value: string[];
  onChange?: (value: string[]) => void;
  readOnly?: boolean;
  /** Permissions granted through groups (shown checked + locked with a hint). */
  inherited?: readonly string[];
  showHelp?: boolean;
}) {
  const { t } = useTranslation(['common']);
  const [search, setSearch] = useState('');
  const { data: catalog, isLoading } = useQuery({ queryKey: qk.permissions, queryFn: registryApi.permissions });
  const { data: uiModules } = useUiModules();

  const selected = useMemo(() => new Set(value), [value]);
  const inheritedSet = useMemo(() => new Set(inherited), [inherited]);

  const groups = useMemo(() => {
    const all = groupPermissions(catalog ?? [], value);
    const needle = search.trim().toLowerCase();
    if (!needle) return all;
    return all
      .map((g) => {
        const categories = g.categories
          .map((c) => ({
            ...c,
            items: c.items.filter(
              (p) => p.key.toLowerCase().includes(needle) || p.description.toLowerCase().includes(needle),
            ),
          }))
          .filter((c) => c.items.length > 0);
        return { ...g, categories, all: categories.flatMap((c) => c.items) };
      })
      .filter((g) => g.all.length > 0);
  }, [catalog, value, search]);

  const sourceLabel = (source: string) => {
    if (source === 'core') return t('common:permissions.core');
    if (source === UNKNOWN_SOURCE) return t('common:permissions.unknown');
    return uiModules?.find((m) => m.key === source)?.name ?? source;
  };

  const setMany = (keys: string[], checked: boolean) => {
    if (readOnly || !onChange) return;
    const next = new Set(value);
    keys.forEach((k) => (checked ? next.add(k) : next.delete(k)));
    onChange([...next].sort());
  };

  const groupState = (items: PermissionDef[]) => {
    const n = items.filter((p) => selected.has(p.key)).length;
    return { n, checked: n > 0 && n === items.length, indeterminate: n > 0 && n < items.length };
  };

  if (isLoading) {
    return (
      <Stack gap="xs">
        {Array.from({ length: 4 }).map((_, i) => (
          <Skeleton key={i} height={44} radius="md" />
        ))}
      </Stack>
    );
  }

  return (
    <Stack gap="sm">
      {showHelp && (
        <Alert variant="light" color="blue" icon={<IconInfoCircle size={18} />} p="xs">
          <Text size="sm">{t('common:permissions.effectiveHelp')}</Text>
        </Alert>
      )}
      <Group justify="space-between" wrap="wrap">
        <SearchInput
          value={search}
          onChange={setSearch}
          placeholder={t('common:permissions.search')}
          style={{ flex: 1, minWidth: 220 }}
        />
        <Badge variant="light" size="lg">
          {t('common:permissions.selectedCount', { count: value.length })}
        </Badge>
      </Group>

      {groups.length === 0 ? (
        <Text c="dimmed" size="sm" ta="center" py="md">
          {t('common:permissions.noMatch')}
        </Text>
      ) : (
        <Accordion
          multiple
          variant="separated"
          radius="md"
          key={search ? 'searching' : 'idle'}
          defaultValue={search ? groups.map((g) => g.source) : groups.slice(0, 1).map((g) => g.source)}
        >
          {groups.map((g) => {
            const state = groupState(g.all);
            return (
              <Accordion.Item key={g.source} value={g.source}>
                <Group wrap="nowrap" gap={0} pl="md">
                  <Checkbox
                    aria-label={t('common:permissions.selectAllIn', { name: sourceLabel(g.source) })}
                    checked={state.checked}
                    indeterminate={state.indeterminate}
                    disabled={readOnly}
                    onChange={(e) => setMany(g.all.map((p) => p.key), e.currentTarget.checked)}
                  />
                  <Accordion.Control>
                    <Group gap="xs">
                      <Text fw={600}>{sourceLabel(g.source)}</Text>
                      <Badge variant="light" color={state.n ? undefined : 'gray'} size="sm">
                        {state.n}/{g.all.length}
                      </Badge>
                    </Group>
                  </Accordion.Control>
                </Group>
                <Accordion.Panel>
                  <Stack gap="md">
                    {g.categories.map((c) => {
                      const cs = groupState(c.items);
                      return (
                        <Box key={c.category}>
                          {g.categories.length > 1 || c.category ? (
                            <Checkbox
                              mb={6}
                              size="xs"
                              label={
                                <Text size="xs" fw={700} tt="uppercase" c="dimmed">
                                  {c.category || t('common:permissions.general')}
                                </Text>
                              }
                              checked={cs.checked}
                              indeterminate={cs.indeterminate}
                              disabled={readOnly}
                              onChange={(e) => setMany(c.items.map((p) => p.key), e.currentTarget.checked)}
                            />
                          ) : null}
                          <SimpleGrid cols={{ base: 1, md: 2 }} spacing="xs" verticalSpacing={6}>
                            {c.items.map((p) => {
                              const viaGroup = inheritedSet.has(p.key) && !selected.has(p.key);
                              const box = (
                                <Checkbox
                                  key={p.key}
                                  checked={selected.has(p.key) || viaGroup}
                                  disabled={readOnly || viaGroup}
                                  onChange={(e) => setMany([p.key], e.currentTarget.checked)}
                                  label={
                                    <Group gap={6} wrap="nowrap">
                                      <Code fz="xs">{p.key}</Code>
                                      {viaGroup && (
                                        <Badge size="xs" variant="outline" leftSection={<IconShieldLock size={10} />}>
                                          {t('common:permissions.viaGroup')}
                                        </Badge>
                                      )}
                                    </Group>
                                  }
                                  description={p.description || undefined}
                                />
                              );
                              return viaGroup ? (
                                <Tooltip key={p.key} label={t('common:permissions.viaGroupHint')}>
                                  <div>{box}</div>
                                </Tooltip>
                              ) : (
                                box
                              );
                            })}
                          </SimpleGrid>
                        </Box>
                      );
                    })}
                  </Stack>
                </Accordion.Panel>
              </Accordion.Item>
            );
          })}
        </Accordion>
      )}
    </Stack>
  );
}
