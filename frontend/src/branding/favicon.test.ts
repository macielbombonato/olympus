import { describe, expect, it } from 'vitest';
import { faviconDataUrl } from './favicon';

describe('faviconDataUrl', () => {
  it('tints the same glyph with the palette primary and changes with the mark', () => {
    const bolt = faviconDataUrl('bolt', '#0b7285');
    const leaf = faviconDataUrl('leaf', '#0b7285');
    const dark = faviconDataUrl('bolt', '#3bc9db');
    expect(bolt.startsWith('data:image/svg+xml,')).toBe(true);
    expect(decodeURIComponent(bolt)).toContain('#0b7285');
    expect(decodeURIComponent(dark)).toContain('#3bc9db');
    expect(bolt).not.toBe(leaf);
    expect(bolt).not.toBe(dark);
    const fallback = decodeURIComponent(faviconDataUrl('not-an-icon', '#6741d9'));
    expect(fallback).toContain('#6741d9');
    expect(fallback).toContain('<path');
  });
});