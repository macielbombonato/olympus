// @vitest-environment jsdom
import { AppShell } from '@mantine/core';
import { screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import i18n from '../i18n';
import { makeUiModule } from '../test/mb-cov/fixtures';
import { renderUi } from '../test/mb-cov/render';
import { Sidebar } from './Sidebar';

const mocks = vi.hoisted(() => ({ uiModules: vi.fn() }));

vi.mock('../api/registry', () => ({ registryApi: { uiModules: mocks.uiModules } }));

describe('Sidebar module menu', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('pt-BR');
    mocks.uiModules.mockResolvedValue([
      makeUiModule({
        key: 'i18n-probe',
        name: 'Probe',
        menuItems: [
          { label: 'Local app', labelKey: 'menu.localApp', path: 'local-app', icon: 'box', permission: 'PROBE_READ' },
          { label: 'Settings', labelKey: 'menu.settings', path: 'settings', icon: 'settings', permission: 'PROBE_ADMIN' },
        ],
        i18n: {
          en: { menu: { localApp: 'Local app', settings: 'Settings' } },
          'pt-BR': { menu: { localApp: 'Aplicativo local', settings: 'Configurações' } },
        },
      }),
    ]);
  });

  afterEach(async () => {
    await i18n.changeLanguage('en');
  });

  it('labels module items with the manifest translations on the first load', async () => {
    renderUi(
      <AppShell>
        <Sidebar collapsed={false} onToggleCollapsed={vi.fn()} onNavigate={vi.fn()} />
      </AppShell>,
    );
    expect(await screen.findByRole('link', { name: 'Aplicativo local' })).toHaveAttribute('href', '/m/i18n-probe/local-app');
    const group = document.querySelector<HTMLElement>('[data-module="i18n-probe"]');
    if (!group) throw new Error('module group missing');
    expect(within(group).getByRole('link', { name: 'Configurações' })).toHaveAttribute('href', '/m/i18n-probe/settings');
    expect(within(group).queryByRole('link', { name: 'Local app' })).not.toBeInTheDocument();
    expect(within(group).queryByRole('link', { name: 'Settings' })).not.toBeInTheDocument();
  });
});
