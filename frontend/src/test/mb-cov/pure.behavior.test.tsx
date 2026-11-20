// @vitest-environment jsdom
import { act, renderHook } from '@testing-library/react';
import { notifications } from '@mantine/notifications';
import { MemoryRouter } from 'react-router-dom';
import type { ReactNode } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { actionColor } from '../../features/audit/auditUi';
import { effectivePermissions } from '../../auth/permissions';
import { decodeJwt } from '../../auth/jwt';
import { tokenStore } from '../../auth/tokenStore';
import { changeLanguage, currentLanguage, dayjsLocaleFor, isSupportedLanguage } from '../../i18n';
import { notifyError, notifyInfo, notifySuccess } from '../../lib/notify';
import { usePagedQueryState } from '../../lib/usePagedQueryState';
import { registerModuleBundles, menuItemLabel } from '../../modules-host/moduleI18n';
import { resolveIcon } from '../../layout/iconMap';
import { createAppTheme, createCssVariablesResolver } from '../../theme';
import { getPalette } from '../../branding/palettes';
import { invalidateModuleQueries } from '../../features/modules/moduleQueries';
import { queryClient } from '../../api/queryClient';
import { passwordScore } from '../../components/PasswordStrength';
import { splitMulti, validateCustomFields } from '../../components/CustomFieldInput';
import { jwtPart, makeField } from './fixtures';

describe('jwt and token store', () => {
  afterEach(() => tokenStore.clear());

  it('decodes a payload and rejects malformed tokens', () => {
    const token = `${jwtPart({ alg: 'none' })}.${jwtPart({ sub: 'u', name: 'Áda', exp: 10 })}.sig`;
    expect(decodeJwt(token)).toMatchObject({ sub: 'u', name: 'Áda' });
    expect(decodeJwt('only-one')).toBeNull();
    expect(decodeJwt('a.@@@.c')).toBeNull();
    expect(decodeJwt(`${jwtPart({ alg: 'none' })}.${jwtPart('not-an-object')}.x`)).toEqual('not-an-object');
  });

  it('keeps the access token in memory and the refresh token in storage', () => {
    const listener = vi.fn();
    const stop = tokenStore.subscribe(listener);
    expect(tokenStore.getAccessToken()).toBeNull();
    expect(tokenStore.msUntilExpiry()).toBeNull();
    expect(tokenStore.isAccessTokenFresh()).toBe(false);

    const access = `${jwtPart({ alg: 'none' })}.${jwtPart({ exp: Math.floor(Date.now() / 1000) + 120 })}.sig`;
    tokenStore.setTokens({ accessToken: access, refreshToken: 'refresh-1' });
    expect(tokenStore.getAccessToken()).toBe(access);
    expect(tokenStore.getRefreshToken()).toBe('refresh-1');
    expect(tokenStore.isAccessTokenFresh()).toBe(true);
    expect(tokenStore.msUntilExpiry()).toBeGreaterThan(0);
    expect(listener).toHaveBeenCalledWith(access);

    const expired = `${jwtPart({ alg: 'none' })}.${jwtPart({ exp: Math.floor(Date.now() / 1000) - 10 })}.sig`;
    tokenStore.setTokens({ accessToken: expired, refreshToken: 'refresh-2' });
    expect(tokenStore.isAccessTokenFresh()).toBe(false);
    expect(tokenStore.msUntilExpiry()).toBeLessThan(0);

    tokenStore.clear();
    expect(tokenStore.getAccessToken()).toBeNull();
    expect(localStorage.getItem(tokenStore.storageKey)).toBeNull();
    expect(listener).toHaveBeenLastCalledWith(null);
    stop();
    tokenStore.setTokens({ accessToken: access, refreshToken: 'x' });
    expect(listener).toHaveBeenCalledTimes(3);
  });

  it('survives a storage backend that throws', () => {
    const broken = {
      getItem: () => {
        throw new Error('denied');
      },
      setItem: () => {
        throw new Error('denied');
      },
      removeItem: () => {
        throw new Error('denied');
      },
    };
    vi.stubGlobal('localStorage', broken);
    expect(tokenStore.getRefreshToken()).toBeNull();
    const access = `${jwtPart({ alg: 'none' })}.${jwtPart({ exp: 1 })}.sig`;
    expect(() => tokenStore.setTokens({ accessToken: access, refreshToken: 'r' })).not.toThrow();
    expect(tokenStore.getAccessToken()).toBe(access);
    expect(() => tokenStore.clear()).not.toThrow();
    vi.unstubAllGlobals();
  });

  it('treats a token without exp as not fresh', () => {
    const access = `${jwtPart({ alg: 'none' })}.${jwtPart({ sub: 'u' })}.sig`;
    tokenStore.setTokens({ accessToken: access, refreshToken: 'r' });
    expect(tokenStore.msUntilExpiry()).toBeNull();
    expect(tokenStore.isAccessTokenFresh()).toBe(false);
  });
});

describe('i18n helpers', () => {
  it('normalizes Portuguese and English and updates the document language', async () => {
    expect(isSupportedLanguage('en')).toBe(true);
    expect(isSupportedLanguage('pt-BR')).toBe(true);
    expect(isSupportedLanguage('fr')).toBe(false);
    expect(dayjsLocaleFor('pt-BR')).toBe('pt-br');
    expect(dayjsLocaleFor('de')).toBe('en');
    await changeLanguage('pt');
    expect(currentLanguage()).toBe('pt-BR');
    expect(document.documentElement.lang).toBe('pt-BR');
    await changeLanguage('EN-us');
    expect(currentLanguage()).toBe('en');
    await changeLanguage('fr');
    expect(currentLanguage()).toBe('en');
  });

  it('registers module bundles and resolves menu labels', () => {
    registerModuleBundles([
      { key: 'tasks', i18n: null },
      { key: 'tasks', i18n: { en: { 'menu.board': 'Board' }, skip: 'nope' as unknown as Record<string, unknown> } },
    ]);
    expect(menuItemLabel('tasks', { label: 'Fallback', labelKey: 'menu.board', path: 'board' })).toBe('Board');
    expect(menuItemLabel('tasks', { label: 'Literal', path: '' })).toBe('Literal');
    expect(menuItemLabel('missing', { label: 'Keep', labelKey: 'no.such', path: '' })).toBe('Keep');
  });
});

describe('small pure helpers', () => {
  it('colors audit actions, resolves icons and scores passwords', () => {
    expect(actionColor('USER_DELETE')).toBe('red');
    expect(actionColor('create')).toBe('teal');
    expect(actionColor('UPDATE_NAME')).toBe('blue');
    expect(actionColor('LOGIN')).toBe('violet');
    expect(actionColor('LOGOUT')).toBe('gray');
    expect(actionColor('LOCK')).toBe('orange');
    expect(actionColor('PING')).toBe('cyan');
    expect(resolveIcon(' Icon-Users ')).toBe(resolveIcon('users'));
    expect(resolveIcon('file')).toBe(resolveIcon('file-text'));
    expect(resolveIcon('not-a-real-icon')).toBe(resolveIcon(null));
    expect(resolveIcon(undefined)).toBe(resolveIcon(''));
    expect(passwordScore('')).toBe(0);
    expect(passwordScore('Abcdef1!')).toBe(5);
  });

  it('validates custom fields and splits multi values', () => {
    expect(splitMulti(null)).toEqual([]);
    expect(splitMulti(' a, ,b ')).toEqual(['a', 'b']);
    const required = makeField({ required: true });
    const optional = makeField({ id: 'cf-2', required: false, type: 'CHECKBOX' });
    const box = makeField({ id: 'cf-3', type: 'CHECKBOX', required: true });
    const errors = validateCustomFields([required, optional, box], { 'cf-1': '', 'cf-3': 'false' }, 'Required');
    expect(errors['cf-1']).toBe('Required');
    expect(errors['cf-3']).toBe('Required');
    expect(errors['cf-2']).toBeUndefined();
    expect(validateCustomFields([required], { 'cf-1': 'ok' }, 'Required')).toEqual({});
  });

  it('merges direct permissions with active groups only', () => {
    expect(
      effectivePermissions(['USER_VIEW', 'USER_VIEW'], [
        { status: 'ACTIVE', permissions: ['USER_LIST'] },
        { status: 'LOCKED', permissions: ['AUDIT_LIST'] },
      ]),
    ).toEqual(['USER_LIST', 'USER_VIEW']);
  });

  it('builds a theme and scheme tokens from a palette', () => {
    const palette = getPalette('nope');
    const theme = createAppTheme(palette);
    expect(theme.primaryColor).toBe('brand');
    const vars = createCssVariablesResolver(getPalette('forest'))(theme as never);
    expect(vars.light['--olympus-header-bg']).toBe('#eaf5ec');
    expect(vars.dark['--olympus-accent']).toBe('#3bc9db');
    expect(vars.variables).toEqual({});
  });

  it('notifies success, info and mapped errors', () => {
    const show = vi.spyOn(notifications, 'show').mockReturnValue('id');
    notifySuccess('Saved', 'Done');
    notifyInfo('Heads up');
    notifyError(new Error('nope'), 'fallback');
    expect(show).toHaveBeenCalledTimes(3);
    expect(show.mock.calls[2][0]).toMatchObject({ color: 'red', message: 'nope' });
    show.mockRestore();
  });

  it('invalidates module-related queries together', async () => {
    const spy = vi.spyOn(queryClient, 'invalidateQueries').mockResolvedValue();
    await invalidateModuleQueries();
    expect(spy).toHaveBeenCalledTimes(3);
    spy.mockRestore();
  });
});

describe('usePagedQueryState', () => {
  function wrapper(initial: string) {
    return function Wrapper({ children }: { children: ReactNode }) {
      return <MemoryRouter initialEntries={[initial]}>{children}</MemoryRouter>;
    };
  }

  it('reads page, size, search and extras from the URL', () => {
    const { result } = renderHook(() => usePagedQueryState(20, ['entity']), {
      wrapper: wrapper('/users?page=2&size=50&q=ada&entity=User'),
    });
    expect(result.current).toMatchObject({ page: 2, size: 50, q: 'ada', extras: { entity: 'User' } });
  });

  it('drops empty values and resets the page unless the patch sets it', async () => {
    const { result } = renderHook(() => usePagedQueryState(25, ['entity']), {
      wrapper: wrapper('/audit?page=foo&size=0'),
    });
    expect(result.current.page).toBe(0);
    expect(result.current.size).toBe(25);
    await act(async () => {
      result.current.setQ('ada');
    });
    expect(result.current.q).toBe('ada');
    expect(result.current.page).toBe(0);
    await act(async () => {
      result.current.setPage(3);
    });
    expect(result.current.page).toBe(3);
    await act(async () => {
      result.current.setPage(0);
    });
    expect(result.current.page).toBe(0);
    await act(async () => {
      result.current.setExtra('entity', 'User');
    });
    expect(result.current.extras.entity).toBe('User');
    await act(async () => {
      result.current.setExtra('entity', null);
    });
    await act(async () => {
      result.current.setSize(10);
    });
    expect(result.current.extras.entity).toBe('');
    expect(result.current.size).toBe(10);
  });

  it('clamps a negative page', () => {
    const { result } = renderHook(() => usePagedQueryState(), { wrapper: wrapper('/?page=-4') });
    expect(result.current.page).toBe(0);
  });
});
