import { AxiosError } from 'axios';
import { describe, expect, it } from 'vitest';
import { getErrorMessage, getFieldErrors, getProblem, getStatus } from '../../api/errors';
import { fileContentUrl } from '../../api/core';
import { qk, queryClient } from '../../api/queryClient';

function axiosProblem(status: number, data: unknown, message = 'fail'): AxiosError {
  const error = new AxiosError(message);
  error.response = { status, data, statusText: '', headers: {}, config: error.config! };
  return error;
}

describe('api error mapping', () => {
  it('reads RFC 7807 detail, then title, then a plain Error', () => {
    const detailed = axiosProblem(400, { detail: 'Email taken', title: 'Bad Request', errors: { email: 'taken' } });
    expect(getProblem(detailed)?.detail).toBe('Email taken');
    expect(getStatus(detailed)).toBe(400);
    expect(getErrorMessage(detailed, 'fallback')).toBe('Email taken');
    expect(getFieldErrors(detailed)).toEqual({ email: 'taken' });

    const titled = axiosProblem(409, { title: 'Conflict' });
    expect(getErrorMessage(titled, 'fallback')).toBe('Conflict');
    expect(getFieldErrors(titled)).toEqual({});
  });

  it('falls back for network failures, non-objects, and unknown throws', () => {
    const network = new AxiosError('Network Error');
    expect(getProblem(network)).toBeNull();
    expect(getStatus(network)).toBeUndefined();
    expect(getErrorMessage(network, 'offline')).toBe('offline');

    const textBody = axiosProblem(500, 'nope');
    expect(getProblem(textBody)).toBeNull();
    expect(getErrorMessage(textBody, 'fallback')).toBe('fallback');

    expect(getErrorMessage(new Error('boom'), 'fallback')).toBe('boom');
    expect(getErrorMessage('nope', 'fallback')).toBe('fallback');
    expect(getStatus('nope')).toBeUndefined();
    expect(getFieldErrors(null)).toEqual({});
  });
});

describe('query client', () => {
  const retry = queryClient.getDefaultOptions().queries?.retry;
  if (typeof retry !== 'function') throw new Error('retry must be a function');

  it('does not retry 4xx and retries transient failures twice', () => {
    expect(retry(0, axiosProblem(404, {}))).toBe(false);
    expect(retry(1, axiosProblem(401, {}))).toBe(false);
    expect(retry(0, axiosProblem(500, {}))).toBe(true);
    expect(retry(1, axiosProblem(503, {}))).toBe(true);
    expect(retry(2, axiosProblem(503, {}))).toBe(false);
    expect(retry(0, new Error('socket'))).toBe(true);
    expect(retry(0, axiosProblem(0, {}))).toBe(true);
  });

  it('builds stable query keys', () => {
    expect(qk.user('u')).toEqual(['users', 'detail', 'u']);
    expect(qk.users({ q: 'a' })[0]).toBe('users');
    expect(qk.group('g')).toEqual(['groups', 'detail', 'g']);
    expect(qk.groupMembers('g')[1]).toBe('members');
    expect(qk.publicBranding('acme')).toEqual(['public-branding', 'acme']);
    expect(qk.customFieldValues('u')[2]).toBe('u');
    expect(qk.audit({ page: 0 })).toEqual(['audit', { page: 0 }]);
    expect(fileContentUrl(null)).toBeUndefined();
    expect(fileContentUrl('abc')).toBe('/api/core/files/abc/content');
  });
});
