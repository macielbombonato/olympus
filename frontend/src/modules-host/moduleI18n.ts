import i18n from '../i18n';
import type { MenuItem, UiModule } from '../api/types';

/**
 * Modules ship their own translations in the manifest (`i18n: { "<lang>": { ...keys } }`).
 * Each module gets an i18next namespace equal to its key, so `menu.tasks` of module `example`
 * resolves as `example:menu.tasks`. Bundles are deep-merged and overwrite on re-registration.
 */
export function registerModuleBundles(modules: readonly Pick<UiModule, 'key' | 'i18n'>[]) {
  modules.forEach((m) => {
    if (!m.i18n) return;
    Object.entries(m.i18n).forEach(([lang, resources]) => {
      if (resources && typeof resources === 'object') {
        i18n.addResourceBundle(lang, m.key, resources, true, true);
      }
    });
  });
}

/** Menu label: `labelKey` in the module namespace, falling back to the literal `label`. */
export function menuItemLabel(moduleKey: string, item: MenuItem): string {
  if (item.labelKey) {
    return i18n.t(item.labelKey, { ns: moduleKey, defaultValue: item.label });
  }
  return item.label;
}
