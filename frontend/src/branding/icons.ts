import type { Icon } from '@tabler/icons-react';
import {
  IconAnchor,
  IconAtom,
  IconBolt,
  IconBuilding,
  IconBuildingBank,
  IconCompass,
  IconCrown,
  IconDiamond,
  IconDroplet,
  IconFeather,
  IconFlame,
  IconHexagon,
  IconKey,
  IconLeaf,
  IconMoon,
  IconMountain,
  IconPaw,
  IconRocket,
  IconShield,
  IconSparkles,
  IconStar,
  IconSun,
  IconWaveSine,
  IconWorld,
} from '@tabler/icons-react';

/**
 * Stable mark ids persisted on the tenant. The Tabler component is an internal mapping — the UI never asks the user
 * to type an icon name. Ids must match auth-service {@code TenantBranding.ICON_IDS}.
 */
export const APP_ICON_IDS = [
  'olympus',
  'building',
  'bolt',
  'leaf',
  'sun',
  'moon',
  'shield',
  'compass',
  'rocket',
  'hexagon',
  'waves',
  'mountain',
  'star',
  'flame',
  'crown',
  'globe',
  'anchor',
  'diamond',
  'atom',
  'droplet',
  'feather',
  'spark',
  'key',
  'paw',
] as const;

export type AppIconId = (typeof APP_ICON_IDS)[number];

/** Temple / bank — the mark the shell showed before icons were configurable. */
export const DEFAULT_ICON_ID: AppIconId = 'olympus';

const ICONS: Record<AppIconId, Icon> = {
  olympus: IconBuildingBank,
  building: IconBuilding,
  bolt: IconBolt,
  leaf: IconLeaf,
  sun: IconSun,
  moon: IconMoon,
  shield: IconShield,
  compass: IconCompass,
  rocket: IconRocket,
  hexagon: IconHexagon,
  waves: IconWaveSine,
  mountain: IconMountain,
  star: IconStar,
  flame: IconFlame,
  crown: IconCrown,
  globe: IconWorld,
  anchor: IconAnchor,
  diamond: IconDiamond,
  atom: IconAtom,
  droplet: IconDroplet,
  feather: IconFeather,
  spark: IconSparkles,
  key: IconKey,
  paw: IconPaw,
};

export function isAppIconId(value: unknown): value is AppIconId {
  return typeof value === 'string' && (APP_ICON_IDS as readonly string[]).includes(value);
}

export function getAppIcon(id: string | null | undefined): { id: AppIconId; Icon: Icon } {
  const key = isAppIconId(id) ? id : DEFAULT_ICON_ID;
  return { id: key, Icon: ICONS[key] };
}
