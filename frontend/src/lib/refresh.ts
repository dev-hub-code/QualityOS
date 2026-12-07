import type { InvalidateQueryFilters, QueryClient } from "@tanstack/react-query";

/**
 * Fetches again what the page shows, after a change was saved. A list still loading for the first time is stopped
 * first: refreshing a query that has no answer yet reuses the request already on its way, which may have left before
 * the change was saved, and its stale answer would stay on screen.
 */
export async function refreshAfterChange(client: QueryClient, filters?: InvalidateQueryFilters): Promise<void> {
  await client.cancelQueries(filters);
  await client.invalidateQueries(filters);
}
