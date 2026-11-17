import {
  IconAddressBook,
  IconBox,
  IconBriefcase,
  IconCalendar,
  IconChartBar,
  IconChecklist,
  IconDatabase,
  IconFileText,
  IconFolder,
  IconHome,
  IconListCheck,
  IconMail,
  IconMap,
  IconMessage,
  IconPackage,
  IconPuzzle,
  IconReceipt,
  IconSettings,
  IconShoppingCart,
  IconTable,
  IconTag,
  IconTool,
  IconUsers,
  type Icon,
  type IconProps,
} from '@tabler/icons-react';

/** Tabler icon names (kebab-case, as used in module manifests) → components. Unknown → IconPuzzle. */
const ICONS: Record<string, Icon> = {
  'address-book': IconAddressBook,
  box: IconBox,
  briefcase: IconBriefcase,
  calendar: IconCalendar,
  'chart-bar': IconChartBar,
  chart: IconChartBar,
  checklist: IconChecklist,
  database: IconDatabase,
  'file-text': IconFileText,
  file: IconFileText,
  folder: IconFolder,
  home: IconHome,
  'list-check': IconListCheck,
  mail: IconMail,
  map: IconMap,
  message: IconMessage,
  package: IconPackage,
  puzzle: IconPuzzle,
  receipt: IconReceipt,
  settings: IconSettings,
  'shopping-cart': IconShoppingCart,
  table: IconTable,
  tag: IconTag,
  tool: IconTool,
  users: IconUsers,
};

export function resolveIcon(name: string | null | undefined): Icon {
  if (!name) return IconPuzzle;
  const key = name.trim().toLowerCase().replace(/^icon[-_]?/, '');
  return ICONS[key] ?? IconPuzzle;
}

export function ModuleIcon({ icon, ...props }: { icon: string | null | undefined } & IconProps) {
  const Cmp = resolveIcon(icon);
  return <Cmp {...props} />;
}
