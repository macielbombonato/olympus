/** `Page · App` when a page title is registered, otherwise just the application name. */
export function formatTitle(page: string | null | undefined, appName: string): string {
  const p = page?.trim();
  return p ? `${p} · ${appName}` : appName;
}
