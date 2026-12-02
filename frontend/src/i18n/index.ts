import i18n from 'i18next';
import LanguageDetector from 'i18next-browser-languagedetector';
import { initReactI18next } from 'react-i18next';
import dayjs from 'dayjs';
import relativeTime from 'dayjs/plugin/relativeTime';
import localizedFormat from 'dayjs/plugin/localizedFormat';
import 'dayjs/locale/pt-br';

import enCommon from './locales/en/common.json';
import enAuth from './locales/en/auth.json';
import enUsers from './locales/en/users.json';
import enGroups from './locales/en/groups.json';
import enTenants from './locales/en/tenants.json';
import enModules from './locales/en/modules.json';
import enAudit from './locales/en/audit.json';
import enCustomFields from './locales/en/customFields.json';
import enDashboard from './locales/en/dashboard.json';
import enProfile from './locales/en/profile.json';
import enErrors from './locales/en/errors.json';
import enBranding from './locales/en/branding.json';
import enBackup from './locales/en/backup.json';
import enSso from './locales/en/sso.json';

import ptCommon from './locales/pt-BR/common.json';
import ptAuth from './locales/pt-BR/auth.json';
import ptUsers from './locales/pt-BR/users.json';
import ptGroups from './locales/pt-BR/groups.json';
import ptTenants from './locales/pt-BR/tenants.json';
import ptModules from './locales/pt-BR/modules.json';
import ptAudit from './locales/pt-BR/audit.json';
import ptCustomFields from './locales/pt-BR/customFields.json';
import ptDashboard from './locales/pt-BR/dashboard.json';
import ptProfile from './locales/pt-BR/profile.json';
import ptErrors from './locales/pt-BR/errors.json';
import ptBranding from './locales/pt-BR/branding.json';
import ptBackup from './locales/pt-BR/backup.json';
import ptSso from './locales/pt-BR/sso.json';

dayjs.extend(relativeTime);
dayjs.extend(localizedFormat);

/** To add a language: add it here, create src/i18n/locales/<code>/*.json and map its dayjs locale. */
export const LANGUAGES = [
  { code: 'en', label: 'English', dayjs: 'en' },
  { code: 'pt-BR', label: 'Português (Brasil)', dayjs: 'pt-br' },
] as const;

export type LanguageCode = (typeof LANGUAGES)[number]['code'];

export const NAMESPACES = [
  'common',
  'auth',
  'users',
  'groups',
  'tenants',
  'modules',
  'audit',
  'customFields',
  'dashboard',
  'profile',
  'errors',
  'branding',
  'backup',
  'sso',
] as const;

export const LANGUAGE_STORAGE_KEY = 'olympus.lang';

export function isSupportedLanguage(lng: string): lng is LanguageCode {
  return LANGUAGES.some((l) => l.code === lng);
}

function normalize(lng: string): string {
  const lower = lng.toLowerCase();
  if (lower.startsWith('pt')) return 'pt-BR';
  if (lower.startsWith('en')) return 'en';
  return lng;
}

export function dayjsLocaleFor(lng: string): string {
  return LANGUAGES.find((l) => l.code === lng)?.dayjs ?? 'en';
}

function applySideEffects(lng: string) {
  dayjs.locale(dayjsLocaleFor(lng));
  if (typeof document !== 'undefined') document.documentElement.lang = lng;
}

void i18n
  .use(LanguageDetector)
  .use(initReactI18next)
  .init({
    resources: {
      en: {
        common: enCommon,
        auth: enAuth,
        users: enUsers,
        groups: enGroups,
        tenants: enTenants,
        modules: enModules,
        audit: enAudit,
        customFields: enCustomFields,
        dashboard: enDashboard,
        profile: enProfile,
        errors: enErrors,
        branding: enBranding,
        backup: enBackup,
        sso: enSso,
      },
      'pt-BR': {
        common: ptCommon,
        auth: ptAuth,
        users: ptUsers,
        groups: ptGroups,
        tenants: ptTenants,
        modules: ptModules,
        audit: ptAudit,
        customFields: ptCustomFields,
        dashboard: ptDashboard,
        profile: ptProfile,
        errors: ptErrors,
        branding: ptBranding,
        backup: ptBackup,
        sso: ptSso,
      },
    },
    ns: [...NAMESPACES],
    defaultNS: 'common',
    fallbackLng: 'en',
    supportedLngs: LANGUAGES.map((l) => l.code),
    interpolation: { escapeValue: false },
    // Re-render when module bundles are added at runtime (addResourceBundle).
    react: { bindI18n: 'languageChanged', bindI18nStore: 'added' },
    returnNull: false,
    detection: {
      order: ['localStorage', 'navigator'],
      lookupLocalStorage: LANGUAGE_STORAGE_KEY,
      caches: ['localStorage'],
      convertDetectedLanguage: normalize,
    },
  });

applySideEffects(i18n.resolvedLanguage ?? i18n.language ?? 'en');
i18n.on('languageChanged', applySideEffects);

/** Changes the UI language (i18next + dayjs + <html lang>), persisted by the detector cache. */
export function changeLanguage(lng: string) {
  return i18n.changeLanguage(normalize(lng));
}

export function currentLanguage(): LanguageCode {
  const lng = i18n.resolvedLanguage ?? i18n.language;
  return lng && isSupportedLanguage(lng) ? lng : 'en';
}

export default i18n;
