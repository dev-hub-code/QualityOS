"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { api, type PageResponse } from "@/lib/api";
import { helpPath } from "@/lib/knowledge-base";
import type { HelpArticle } from "@/lib/types";

/** The help articles support publishes, searched before asking for help. Shows nothing when there are none. */
export function HelpArticles() {
  const [search, setSearch] = useState("");
  const params = new URLSearchParams({ size: "8", ...(search.trim() && { search: search.trim() }) });
  const path = `/support/articles?${params}`;
  const { data } = useQuery({ queryKey: [path], queryFn: () => api.get<PageResponse<HelpArticle>>(path), placeholderData: keepPreviousData });
  if (!data || (data.totalItems === 0 && !search.trim())) return null;
  return (
    <section aria-label="Help articles" className="space-y-3 rounded-xl border p-4">
      <div>
        <h2 className="font-semibold">Find an answer</h2>
        <p className="text-sm text-muted-foreground">The answer may already be here. If not, ask us with a new request.</p>
      </div>
      <div className="space-y-1.5">
        <Label htmlFor="help-search">Search help articles</Label>
        <Input id="help-search" className="max-w-md" value={search} onChange={(event) => setSearch(event.target.value)} />
      </div>
      {data.items.length === 0 ? (
        <p className="text-sm text-muted-foreground">No article matches. Ask us with a new request.</p>
      ) : (
        <ul className="divide-y text-sm">
          {data.items.map((article) => (
            <li key={article.id} className="py-2">
              <Link href={helpPath(article.id)} className="font-medium text-primary hover:underline">{article.title}</Link>
              <span className="ml-2 text-xs text-muted-foreground">{article.categoryName}</span>
              {article.summary && <p className="text-muted-foreground">{article.summary}</p>}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
