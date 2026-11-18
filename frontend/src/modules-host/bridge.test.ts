import { describe, expect, it } from 'vitest';
import {
  buildIframeSrc,
  isModuleDownStatus,
  isTrustedSource,
  moduleApiBase,
  normalizeSubpath,
  parseModuleMessage,
  resolveModuleOrigin,
  resolveNavigateTarget,
} from './bridge';

describe('parseModuleMessage', () => {
  it('accepts the protocol messages', () => {
    expect(parseModuleMessage({ type: 'olympus:ready' })).toEqual({ type: 'olympus:ready' });
    expect(parseModuleMessage({ type: 'olympus:token-request' })).toEqual({ type: 'olympus:token-request' });
    expect(parseModuleMessage({ type: 'olympus:navigate', path: 'tasks/1' })).toEqual({
      type: 'olympus:navigate',
      path: 'tasks/1',
      scope: 'module',
    });
    expect(parseModuleMessage({ type: 'olympus:notify', level: 'success', message: 'Saved' })).toEqual({
      type: 'olympus:notify',
      level: 'success',
      message: 'Saved',
    });
  });

  it('rejects garbage and unknown types', () => {
    expect(parseModuleMessage(null)).toBeNull();
    expect(parseModuleMessage('olympus:ready')).toBeNull();
    expect(parseModuleMessage([])).toBeNull();
    expect(parseModuleMessage({ type: 'olympus:context', token: 'x' })).toBeNull();
    expect(parseModuleMessage({ type: 'olympus:navigate' })).toBeNull();
    expect(parseModuleMessage({ type: 'olympus:navigate', path: 42 })).toBeNull();
    expect(parseModuleMessage({ type: 'olympus:notify', message: '   ' })).toBeNull();
  });

  it('normalises notify level and truncates long messages', () => {
    const msg = parseModuleMessage({ type: 'olympus:notify', level: 'evil', message: 'x'.repeat(2000) });
    expect(msg).toMatchObject({ level: 'info' });
    expect(msg && msg.type === 'olympus:notify' && msg.message.length).toBe(500);
  });
});

describe('isTrustedSource', () => {
  const frame = {} as Window;
  const other = {} as Window;
  it('requires both the iframe window and its origin', () => {
    expect(isTrustedSource({ source: frame, origin: 'http://localhost:3000' }, frame, 'http://localhost:3000')).toBe(true);
    expect(isTrustedSource({ source: other, origin: 'http://localhost:3000' }, frame, 'http://localhost:3000')).toBe(false);
    expect(isTrustedSource({ source: frame, origin: 'https://evil.example' }, frame, 'http://localhost:3000')).toBe(false);
    expect(isTrustedSource({ source: frame, origin: 'http://localhost:3000' }, null, 'http://localhost:3000')).toBe(false);
  });
});

describe('url helpers', () => {
  it('resolves relative uiUrls against the host origin', () => {
    expect(resolveModuleOrigin('/api/modules/example/ui/index.html', 'http://localhost:3000/m/example')).toBe(
      'http://localhost:3000',
    );
    expect(resolveModuleOrigin('https://cdn.example.com/ui/', 'http://localhost:3000/')).toBe('https://cdn.example.com');
  });

  it('builds the iframe src with a hash route', () => {
    expect(buildIframeSrc('/api/modules/example/ui/index.html', 'tasks/1')).toBe('/api/modules/example/ui/index.html#/tasks/1');
    expect(buildIframeSrc('/ui/index.html#/old', '')).toBe('/ui/index.html#/');
  });

  it('strips dot segments and extra slashes', () => {
    expect(normalizeSubpath('/a//b/../c/./')).toBe('a/b/c');
  });

  it('maps navigate targets', () => {
    expect(resolveNavigateTarget('example', 'tasks/42')).toBe('/m/example/tasks/42');
    expect(resolveNavigateTarget('example', '/tasks?filter=open')).toBe('/m/example/tasks?filter=open');
    expect(resolveNavigateTarget('example', '')).toBe('/m/example');
    expect(resolveNavigateTarget('example', '/users', 'host')).toBe('/users');
    expect(resolveNavigateTarget('example', '//evil.example', 'host')).toBeNull();
    expect(resolveNavigateTarget('example', 'https://evil.example', 'host')).toBeNull();
  });

  it('exposes the module api base', () => {
    expect(moduleApiBase('example')).toBe('/api/modules/example');
  });
});

describe('isModuleDownStatus', () => {
  it('flags gateway errors for unreachable modules only', () => {
    expect([502, 503, 504].every(isModuleDownStatus)).toBe(true);
    expect([200, 304, 401, 404, 500].some(isModuleDownStatus)).toBe(false);
  });
});
