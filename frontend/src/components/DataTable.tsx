import { useMemo, useState, type ReactNode } from 'react';
import { Group, Pagination, Paper, ScrollArea, Select, Skeleton, Table, Text, UnstyledButton } from '@mantine/core';
import { IconChevronDown, IconChevronUp, IconSelector } from '@tabler/icons-react';
import { useTranslation } from 'react-i18next';

export interface Column<T> {
  key: string;
  header: ReactNode;
  render: (row: T) => ReactNode;
  /** Value used for (current-page) sorting; omit to make the column non-sortable. */
  sortValue?: (row: T) => string | number | null | undefined;
  width?: number | string;
  align?: 'left' | 'right' | 'center';
  visibleFrom?: 'xs' | 'sm' | 'md' | 'lg';
}

export interface Pager {
  page: number; // zero-based
  size: number;
  totalElements: number;
  totalPages: number;
  onPageChange: (page: number) => void;
  onSizeChange?: (size: number) => void;
}

type SortState = { key: string; dir: 'asc' | 'desc' } | null;

export function DataTable<T>({
  columns,
  rows,
  rowKey,
  loading,
  empty,
  pager,
  onRowClick,
  caption,
}: {
  columns: Column<T>[];
  rows: T[] | undefined;
  rowKey: (row: T) => string;
  loading?: boolean;
  empty?: ReactNode;
  pager?: Pager;
  onRowClick?: (row: T) => void;
  caption?: string;
}) {
  const { t } = useTranslation('common');
  const [sort, setSort] = useState<SortState>(null);

  const sorted = useMemo(() => {
    if (!rows || !sort) return rows;
    const col = columns.find((c) => c.key === sort.key);
    if (!col?.sortValue) return rows;
    const get = col.sortValue;
    return [...rows].sort((a, b) => {
      const va = get(a) ?? '';
      const vb = get(b) ?? '';
      const cmp =
        typeof va === 'number' && typeof vb === 'number'
          ? va - vb
          : String(va).localeCompare(String(vb), undefined, { sensitivity: 'base', numeric: true });
      return sort.dir === 'asc' ? cmp : -cmp;
    });
  }, [rows, sort, columns]);

  const toggleSort = (key: string) =>
    setSort((s) => (s?.key !== key ? { key, dir: 'asc' } : s.dir === 'asc' ? { key, dir: 'desc' } : null));

  const header = (
    <Table.Thead>
      <Table.Tr>
        {columns.map((c) => {
          const active = sort?.key === c.key;
          const Icon = !active ? IconSelector : sort.dir === 'asc' ? IconChevronUp : IconChevronDown;
          return (
            <Table.Th
              key={c.key}
              w={c.width}
              ta={c.align}
              visibleFrom={c.visibleFrom}
              aria-sort={active ? (sort.dir === 'asc' ? 'ascending' : 'descending') : undefined}
            >
              {c.sortValue ? (
                <UnstyledButton className="olympus-sortable" onClick={() => toggleSort(c.key)} fw={600} fz="sm">
                  <Group gap={4} wrap="nowrap">
                    {c.header}
                    <Icon size={14} stroke={1.5} />
                  </Group>
                </UnstyledButton>
              ) : (
                c.header
              )}
            </Table.Th>
          );
        })}
      </Table.Tr>
    </Table.Thead>
  );

  const showSkeleton = loading && !rows;

  return (
    <Paper withBorder radius="lg">
      <ScrollArea type="auto">
        <Table highlightOnHover verticalSpacing="sm" horizontalSpacing="md" miw={640}>
          {caption && <Table.Caption>{caption}</Table.Caption>}
          {header}
          <Table.Tbody>
            {showSkeleton &&
              Array.from({ length: 6 }).map((_, i) => (
                <Table.Tr key={`sk-${i}`}>
                  {columns.map((c) => (
                    <Table.Td key={c.key} visibleFrom={c.visibleFrom}>
                      <Skeleton height={14} radius="sm" width={`${60 + ((i * 7 + c.key.length * 5) % 35)}%`} />
                    </Table.Td>
                  ))}
                </Table.Tr>
              ))}
            {!showSkeleton &&
              sorted?.map((row) => (
                <Table.Tr
                  key={rowKey(row)}
                  className={onRowClick ? 'olympus-row-clickable' : undefined}
                  onClick={onRowClick ? () => onRowClick(row) : undefined}
                >
                  {columns.map((c) => (
                    <Table.Td key={c.key} ta={c.align} visibleFrom={c.visibleFrom}>
                      {c.render(row)}
                    </Table.Td>
                  ))}
                </Table.Tr>
              ))}
          </Table.Tbody>
        </Table>
        {!showSkeleton && rows && rows.length === 0 && empty}
      </ScrollArea>
      {pager && pager.totalElements > 0 && (
        <Group justify="space-between" p="sm" wrap="wrap" gap="xs">
          <Text size="sm" c="dimmed">
            {t('common:table.showing', {
              from: pager.page * pager.size + 1,
              to: Math.min((pager.page + 1) * pager.size, pager.totalElements),
              total: pager.totalElements,
            })}
          </Text>
          <Group gap="sm">
            {pager.onSizeChange && (
              <Select
                aria-label={t('common:table.pageSize')}
                w={90}
                size="xs"
                data={['10', '20', '50', '100']}
                value={String(pager.size)}
                onChange={(v) => v && pager.onSizeChange?.(Number(v))}
                allowDeselect={false}
              />
            )}
            <Pagination
              size="sm"
              total={Math.max(1, pager.totalPages)}
              value={pager.page + 1}
              onChange={(p) => pager.onPageChange(p - 1)}
              getControlProps={(control) => ({ 'aria-label': t(`common:table.${control}`) })}
            />
          </Group>
        </Group>
      )}
    </Paper>
  );
}
