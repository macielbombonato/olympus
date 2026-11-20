import '@testing-library/jest-dom/vitest';
import { cleanup } from '@testing-library/react';
import { afterEach } from 'vitest';
import '../../i18n';

if (typeof window !== 'undefined') {
  afterEach(() => {
    cleanup();
  });

  const noop = () => {};
  Object.defineProperty(window, 'matchMedia', {
    writable: true,
    configurable: true,
    value: (query: string) => ({
      matches: false,
      media: query,
      onchange: null,
      addListener: noop,
      removeListener: noop,
      addEventListener: noop,
      removeEventListener: noop,
      dispatchEvent: () => false,
    }),
  });

  class StubObserver {
    observe() {}
    unobserve() {}
    disconnect() {}
    takeRecords() {
      return [];
    }
  }
  window.ResizeObserver = StubObserver as unknown as typeof ResizeObserver;
  window.IntersectionObserver = StubObserver as unknown as typeof IntersectionObserver;
  Element.prototype.scrollIntoView = () => {};
  HTMLElement.prototype.scrollIntoView = () => {};

  // Mantine autosize textareas listen for font loading.
  if (!document.fonts) {
    Object.defineProperty(document, 'fonts', {
      configurable: true,
      value: {
        addEventListener: () => {},
        removeEventListener: () => {},
        ready: Promise.resolve(),
      },
    });
  }
}
