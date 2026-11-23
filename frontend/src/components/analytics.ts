import { useEffect } from 'react';
import { useLocation } from 'react-router-dom';

declare global {
  interface Window {
    dataLayer?: unknown[];
    gtag?: (...args: unknown[]) => void;
    adsbygoogle?: unknown[];
  }
}

let loadedId: string | null = null;

/** Injects Google Analytics (gtag.js) once for the tenant's `analyticsId` and reports SPA page views. */
export function useAnalytics(analyticsId: string | null | undefined) {
  const location = useLocation();

  useEffect(() => {
    if (!analyticsId || loadedId === analyticsId) return;
    if (!/^[A-Z0-9-]+$/i.test(analyticsId)) return;
    loadedId = analyticsId;
    window.dataLayer = window.dataLayer ?? [];
    // gtag must push the `arguments` object itself, not an array copy.
    window.gtag = function gtag() {
      // eslint-disable-next-line prefer-rest-params -- gtag.js requires the Arguments object, not an array
      window.dataLayer!.push(arguments);
    };
    window.gtag('js', new Date());
    window.gtag('config', analyticsId, { send_page_view: false });
    const script = document.createElement('script');
    script.async = true;
    script.src = `https://www.googletagmanager.com/gtag/js?id=${encodeURIComponent(analyticsId)}`;
    document.head.appendChild(script);
  }, [analyticsId]);

  useEffect(() => {
    if (analyticsId && window.gtag) {
      window.gtag('event', 'page_view', { page_path: location.pathname, send_to: analyticsId });
    }
  }, [analyticsId, location.pathname]);
}
