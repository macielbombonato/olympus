import { beforeEach, describe, expect, it, vi } from 'vitest';
import { jwtPart } from './fixtures';

type RequestConfig = { url?: string; headers: { set: (key: string, value: string) => void } };
type RequestHandler = (config: RequestConfig) => Promise<unknown>;
type ResponseHandler = (error: unknown) => Promise<unknown>;

const instances: {
  post: ReturnType<typeof vi.fn>;
  request: ReturnType<typeof vi.fn>;
  requestHandlers: RequestHandler[];
  responseError: ResponseHandler;
}[] = [];

vi.mock('axios', async () => {
  const actual = await vi.importActual<typeof import('axios')>('axios');
  return {
    ...actual,
    default: {
      ...actual.default,
      create: () => {
        const requestHandlers: RequestHandler[] = [];
        let responseError: ResponseHandler = async (error) => Promise.reject(error);
        const instance = {
          interceptors: {
            request: {
              use: (fn: RequestHandler) => {
                requestHandlers.push(fn);
              },
            },
            response: {
              use: (_ok: (value: unknown) => unknown, err: ResponseHandler) => {
                responseError = err;
              },
            },
          },
          post: vi.fn(),
          request: vi.fn(async (config: unknown) => ({ config, data: { retried: true } })),
          get: vi.fn(),
          put: vi.fn(),
          patch: vi.fn(),
          delete: vi.fn(),
        };
        instances.push({
          post: instance.post,
          request: instance.request,
          requestHandlers,
          get responseError() {
            return responseError;
          },
        });
        return instance;
      },
    },
  };
});

const memory = new Map<string, string>();
vi.stubGlobal('localStorage', {
  getItem: (key: string) => memory.get(key) ?? null,
  setItem: (key: string, value: string) => memory.set(key, value),
  removeItem: (key: string) => memory.delete(key),
  clear: () => memory.clear(),
});

function token(expOffsetMs: number) {
  const exp = Math.floor((Date.now() + expOffsetMs) / 1000);
  return `${jwtPart({ alg: 'none' })}.${jwtPart({ exp, sub: 'user-1' })}.sig`;
}

const { tokenStore } = await import('../../auth/tokenStore');
const {
  AUTH_SESSION_BASE,
  getFreshAccessToken,
  onTokensRefreshed,
  refreshSession,
  setSessionExpiredHandler,
} = await import('../../api/client');

describe('axios client session', () => {
  beforeEach(() => {
    memory.clear();
    tokenStore.clear();
    instances.forEach((i) => {
      i.post.mockReset();
      i.request.mockClear();
    });
  });

  const api = () => instances[0];
  const raw = () => instances[1];

  function tokens(accessOffset: number, refresh = 'refresh-1') {
    const accessToken = token(accessOffset);
    tokenStore.setTokens({ accessToken, refreshToken: refresh });
    return accessToken;
  }

  it('refreshes once for concurrent callers and stores the rotated token', async () => {
    tokens(60_000);
    let resolvePost: (value: unknown) => void = () => {};
    raw().post.mockReturnValue(
      new Promise((resolve) => {
        resolvePost = resolve;
      }),
    );
    const listener = vi.fn();
    const stop = onTokensRefreshed(listener);
    const first = refreshSession();
    const second = refreshSession();
    expect(second).toBe(first);
    const next = {
      accessToken: token(120_000),
      refreshToken: 'refresh-2',
      tokenType: 'Bearer' as const,
      expiresIn: 120,
      user: { id: 'user-1' },
    };
    resolvePost({ data: next });
    await expect(first).resolves.toEqual(next);
    expect(raw().post).toHaveBeenCalledTimes(1);
    expect(raw().post).toHaveBeenCalledWith(`${AUTH_SESSION_BASE}/refresh`, { refreshToken: 'refresh-1' });
    expect(tokenStore.getRefreshToken()).toBe('refresh-2');
    expect(listener).toHaveBeenCalledWith(next);
    stop();
    await refreshSession();
    expect(listener).toHaveBeenCalledTimes(1);
  });

  it('refuses to refresh without a refresh token and uses the Web Locks path when present', async () => {
    await expect(refreshSession()).rejects.toThrow('NO_REFRESH_TOKEN');
    tokens(120_000, 'refresh-lock');
    const locks = {
      request: vi.fn(async (_name: string, fn: () => Promise<unknown>) => fn()),
    };
    vi.stubGlobal('navigator', { locks });
    raw().post.mockResolvedValue({
      data: { accessToken: token(90_000), refreshToken: 'refresh-3', tokenType: 'Bearer', expiresIn: 90, user: {} },
    });
    await refreshSession();
    expect(locks.request).toHaveBeenCalledWith('olympus-token-refresh', expect.any(Function));
    vi.stubGlobal('navigator', undefined);
  });

  it('returns a fresh access token or null when the session cannot be renewed', async () => {
    const fresh = tokens(120_000);
    await expect(getFreshAccessToken()).resolves.toBe(fresh);
    tokenStore.clear();
    await expect(getFreshAccessToken()).resolves.toBeNull();
    tokens(1_000);
    raw().post.mockResolvedValue({
      data: { accessToken: token(90_000), refreshToken: 'r', tokenType: 'Bearer', expiresIn: 90, user: {} },
    });
    const renewed = await getFreshAccessToken();
    expect(renewed).toBe(tokenStore.getAccessToken());
  });

  it('attaches the bearer token and skips public auth calls', async () => {
    const access = tokens(120_000);
    const headers = { set: vi.fn() };
    const authed = await api().requestHandlers[0]({ url: '/auth/me', headers });
    expect(headers.set).toHaveBeenCalledWith('Authorization', `Bearer ${access}`);
    expect(authed).toMatchObject({ url: '/auth/me' });

    headers.set.mockClear();
    await api().requestHandlers[0]({ url: `${AUTH_SESSION_BASE}/login`, headers });
    await api().requestHandlers[0]({ url: `${AUTH_SESSION_BASE}/password/forgot`, headers });
    await api().requestHandlers[0]({ url: '/auth/tenants/public/branding', headers });
    expect(headers.set).not.toHaveBeenCalled();
    await api().requestHandlers[0]({ headers });
    expect(headers.set).toHaveBeenCalled();
  });

  it('refreshes a near-expiry token before the request and ignores a failed preemptive refresh', async () => {
    tokens(1_000);
    raw().post.mockResolvedValueOnce({
      data: { accessToken: token(90_000), refreshToken: 'r2', tokenType: 'Bearer', expiresIn: 90, user: {} },
    });
    const headers = { set: vi.fn() };
    await api().requestHandlers[0]({ url: '/auth/users', headers });
    expect(headers.set).toHaveBeenCalledWith('Authorization', expect.stringContaining('Bearer '));

    tokens(1_000, 'will-fail');
    raw().post.mockRejectedValueOnce(new Error('down'));
    const headers2 = { set: vi.fn() };
    await api().requestHandlers[0]({ url: '/auth/users', headers: headers2 });
    expect(headers2.set).toHaveBeenCalled();
  });

  it('retries a 401 once and clears the session when refresh fails', async () => {
    tokens(120_000);
    const expired = vi.fn();
    setSessionExpiredHandler(expired);
    raw().post.mockResolvedValueOnce({
      data: { accessToken: token(90_000), refreshToken: 'r4', tokenType: 'Bearer', expiresIn: 90, user: {} },
    });
    const config = { url: '/core/audit', headers: { Accept: 'application/json' } };
    const retried = await api().responseError({ response: { status: 401 }, config });
    expect(config).toMatchObject({ _retry: true });
    expect(api().request).toHaveBeenCalled();
    expect(retried).toMatchObject({ data: { retried: true } });

    await expect(api().responseError({ response: { status: 500 }, config: { url: '/x', headers: {} } })).rejects.toMatchObject({
      response: { status: 500 },
    });
    await expect(
      api().responseError({ response: { status: 401 }, config: { url: `${AUTH_SESSION_BASE}/login`, headers: {} } }),
    ).rejects.toBeTruthy();

    tokens(120_000, 'stale');
    raw().post.mockRejectedValueOnce(new Error('revoked'));
    const failing = { url: '/auth/me', headers: {} };
    await expect(api().responseError({ response: { status: 401 }, config: failing })).rejects.toThrow('revoked');
    expect(tokenStore.getAccessToken()).toBeNull();
    expect(expired).toHaveBeenCalledOnce();
    setSessionExpiredHandler(null);

    tokenStore.clear();
    await expect(api().responseError({ response: { status: 401 }, config: { url: '/auth/me', headers: {} } })).rejects.toBeTruthy();
    tokens(120_000);
    await expect(
      api().responseError({ response: { status: 401 }, config: { url: '/auth/me', headers: {}, _retry: true } }),
    ).rejects.toBeTruthy();
  });
});
