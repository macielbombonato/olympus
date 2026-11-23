import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { getAppIcon } from './icons';

const SAFE_HEX = /^#[0-9a-fA-F]{6}$/;
const FALLBACK_TINT = '#1971c2';

/** SVG data URL of the mark: palette primary badge, white glyph. Recognizable at browser-tab size. */
export function faviconDataUrl(iconId: string | null | undefined, primary: string): string {
  const tint = SAFE_HEX.test(primary) ? primary : FALLBACK_TINT;
  const { Icon } = getAppIcon(iconId);
  const glyph = renderToStaticMarkup(createElement(Icon, { size: 20, color: '#ffffff', stroke: 2 }));
  const paths = glyph.match(/<svg[^>]*>([\s\S]*)<\/svg>/)?.[1] ?? '';
  // nosemgrep: html-in-template-string -- `tint` is validated against SAFE_HEX and `paths` comes from React's escaped static markup.
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 32">` +
    `<rect width="32" height="32" rx="7" fill="${tint}"/>` + // nosemgrep: html-in-template-string -- tint is validated by SAFE_HEX
    `<svg x="6" y="6" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="#ffffff" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">${paths}</svg>` + // nosemgrep: html-in-template-string -- paths come from React's escaped static markup
    `</svg>`;
  return `data:image/svg+xml,${encodeURIComponent(svg)}`;
}

const FAVICON_ID = 'olympus-brand-icon';

/** Points the document's favicon at `href` (replaces the static icon from index.html). */
export function applyFavicon(href: string, doc: Document = document): void {
  const existing = doc.getElementById(FAVICON_ID) ?? doc.querySelector('link[rel="icon"]');
  const link = existing instanceof HTMLLinkElement ? existing : doc.createElement('link');
  if (!link.isConnected) doc.head.appendChild(link);
  link.id = FAVICON_ID;
  link.rel = 'icon';
  link.type = 'image/svg+xml';
  link.href = href;
}
