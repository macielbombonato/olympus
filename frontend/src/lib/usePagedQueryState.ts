import { useCallback } from 'react';
import { useSearchParams } from 'react-router-dom';

/** Page/size/q (+ extra filters) kept in the URL so lists survive reloads and are shareable. */
export function usePagedQueryState(defaultSize = 20, extraKeys: readonly string[] = []) {
  const [params, setParams] = useSearchParams();
  const page = Math.max(0, Number(params.get('page') ?? 0) || 0);
  const size = Number(params.get('size') ?? defaultSize) || defaultSize;
  const q = params.get('q') ?? '';
  const extras: Record<string, string> = {};
  extraKeys.forEach((k) => {
    extras[k] = params.get(k) ?? '';
  });

  const update = useCallback(
    (patch: Record<string, string | number | null>, resetPage = true) => {
      setParams(
        (prev) => {
          const next = new URLSearchParams(prev);
          Object.entries(patch).forEach(([k, v]) => {
            if (v === null || v === '' || (k === 'page' && v === 0)) next.delete(k);
            else next.set(k, String(v));
          });
          if (resetPage && !('page' in patch)) next.delete('page');
          return next;
        },
        { replace: true },
      );
    },
    [setParams],
  );

  return {
    page,
    size,
    q,
    extras,
    setPage: (p: number) => update({ page: p }, false),
    setSize: (s: number) => update({ size: s }),
    setQ: (v: string) => update({ q: v }),
    setExtra: (k: string, v: string | null) => update({ [k]: v }),
  };
}
