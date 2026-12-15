import { describe, expect, it, vi } from 'vitest';
import { api } from './client';
import { deploymentsApi } from './deployments';

describe('deploymentsApi', () => {
  it('calls every hosted module deployment endpoint with expected parameters', async () => {
    const getSpy = vi.spyOn(api, 'get').mockResolvedValue({ data: { enabled: true, reachable: true, message: null } });
    const postSpy = vi.spyOn(api, 'post').mockResolvedValue({ data: { slug: 'kso-fy27' } });
    const delSpy = vi.spyOn(api, 'delete').mockResolvedValue({ data: undefined });

    await deploymentsApi.status();
    expect(getSpy).toHaveBeenCalledWith('/registry/deployments/status');

    await deploymentsApi.list();
    expect(getSpy).toHaveBeenCalledWith('/registry/deployments');

    await deploymentsApi.get('kso-fy27');
    expect(getSpy).toHaveBeenCalledWith('/registry/deployments/kso-fy27');

    await deploymentsApi.logs('kso-fy27', 'runtime', 250);
    expect(getSpy).toHaveBeenCalledWith('/registry/deployments/kso-fy27/logs', {
      params: { source: 'runtime', tail: 250 },
    });

    await deploymentsApi.deployGit({ slug: 'kso-fy27', gitUrl: 'https://github.com/org/kso.git' });
    expect(postSpy).toHaveBeenCalledWith(
      '/registry/deployments/git',
      { slug: 'kso-fy27', gitUrl: 'https://github.com/org/kso.git' },
      { timeout: 60_000 },
    );

    const file = new File([new Uint8Array([0x50, 0x4b, 0x03, 0x04])], 'kso.zip', { type: 'application/zip' });
    await deploymentsApi.deployZip('kso-fy27', file, { githubToken: 'gh', baseUrl: 'http://kso:8092' });
    const zipCall = postSpy.mock.calls.find((c) => c[0] === '/registry/deployments/zip');
    expect(zipCall?.[1]).toBeInstanceOf(FormData);

    await deploymentsApi.updateGit('kso-fy27', { gitRef: 'v2' });
    expect(postSpy).toHaveBeenCalledWith('/registry/deployments/kso-fy27/update', { gitRef: 'v2' }, { timeout: 60_000 });

    await deploymentsApi.start('kso-fy27');
    expect(postSpy).toHaveBeenCalledWith('/registry/deployments/kso-fy27/start', null, { timeout: 120_000 });

    await deploymentsApi.stop('kso-fy27');
    expect(postSpy).toHaveBeenCalledWith('/registry/deployments/kso-fy27/stop', null, { timeout: 120_000 });

    await deploymentsApi.syncRegister('kso-fy27');
    expect(postSpy).toHaveBeenCalledWith('/registry/deployments/kso-fy27/sync-register', null, { timeout: 60_000 });

    await deploymentsApi.uninstall('kso-fy27', { purgeData: true, confirm: 'kso-fy27', unregister: true });
    expect(delSpy).toHaveBeenCalledWith('/registry/deployments/kso-fy27', {
      params: { purgeData: true, confirm: 'kso-fy27', unregister: true },
      timeout: 180_000,
    });

    getSpy.mockRestore();
    postSpy.mockRestore();
    delSpy.mockRestore();
  });
});
