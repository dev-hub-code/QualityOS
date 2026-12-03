"use client";

import { useQuery } from "@tanstack/react-query";
import { useParams } from "next/navigation";
import { PageHeader, QueryState, RecordLink } from "@/components/records/parts";
import { api } from "@/lib/api";
import { formatCalendarDay } from "@/lib/dates";
import type { HelpArticle } from "@/lib/types";

export default function HelpArticlePage() {
  const { articleId } = useParams<{ articleId: string }>();
  const path = `/support/articles/${articleId}`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<HelpArticle>(path) });
  if (!data) return <QueryState error={error} />;
  return (
    <div className="max-w-3xl space-y-6">
      <PageHeader title={data.title} subtitle={`${data.categoryName} · updated ${formatCalendarDay(data.publishedAt.slice(0, 10))}`} />
      {data.summary && <p className="text-muted-foreground">{data.summary}</p>}
      <article className="whitespace-pre-wrap leading-relaxed">{data.body}</article>
      <p className="text-sm">
        Still stuck? <RecordLink href="/support">Ask us for help</RecordLink>
      </p>
    </div>
  );
}
