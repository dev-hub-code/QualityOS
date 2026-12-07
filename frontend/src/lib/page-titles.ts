import { useEffect, useSyncExternalStore } from "react";

/** Headings of the pages shown since the app was loaded, by path, so that a breadcrumb can name a record. */
let titles: ReadonlyMap<string, string> = new Map();
const listeners = new Set<() => void>();

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

const EMPTY: ReadonlyMap<string, string> = new Map();

export function usePageTitles() {
  return useSyncExternalStore(subscribe, () => titles, () => EMPTY);
}

export function useRegisterPageTitle(path: string | null, title: string) {
  useEffect(() => {
    if (!path || !title || titles.get(path) === title) return;
    titles = new Map(titles).set(path, title);
    listeners.forEach((listener) => listener());
  }, [path, title]);
}
