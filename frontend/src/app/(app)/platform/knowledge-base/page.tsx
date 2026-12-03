"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { KB, useSupportCategories } from "@/components/platform/knowledge-base-parts";
import { blankToNull } from "@/components/platform/sales-parts";
import { Tabs } from "@/components/platform/security-parts";
import { PageHeader, QueryState, Section, StatusBadge } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api, type PageResponse } from "@/lib/api";
import { formatCalendarDay } from "@/lib/dates";
import { indiaToday } from "@/lib/hr";
import { ARTICLE_STATUS_LABEL, AUDIENCE_LABEL, AUDIENCE_OPTIONS, KB_VIEWS, reviewOverdue, VERSION_STATUS_LABEL } from "@/lib/knowledge-base";
import type { KbArticle, KbArticleDetail } from "@/lib/types";

export default function KnowledgeBasePage() {
  const router = useRouter();
  const writes = usePermission("PLATFORM_SUPPORT_WORK");
  const today = indiaToday();
  const [view, setView] = useState("PUBLISHED");
  const [search, setSearch] = useState("");
  const [audience, setAudience] = useState("");
  const [writing, setWriting] = useState(false);
  const params = new URLSearchParams({ view, size: "100", ...(search.trim() && { search: search.trim() }), ...(audience && { audience }) });
  const path = `${KB}?${params}`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<PageResponse<KbArticle>>(path), placeholderData: keepPreviousData });
  const { data: categories = [] } = useSupportCategories();
  return (
    <div className="space-y-6">
      <PageHeader title="Knowledge base" subtitle="Articles for support and for customers. Someone other than the writer publishes each one.">
        {writes && <Button onClick={() => setWriting(true)}>Write an article</Button>}
      </PageHeader>
      <Section title="Articles">
        <Tabs label="Which articles" tabs={KB_VIEWS} value={view} onChange={setView} />
        <div className="mb-3 flex flex-wrap items-end gap-3">
          <div className="space-y-1.5">
            <Label htmlFor="kb-search">Search</Label>
            <Input id="kb-search" className="w-64" value={search} onChange={(event) => setSearch(event.target.value)} />
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="kb-audience">For</Label>
            <select id="kb-audience" className="h-9 rounded-xl border bg-white/70 px-2 text-sm" value={audience} onChange={(event) => setAudience(event.target.value)}>
              <option value="">Everyone</option>
              {AUDIENCE_OPTIONS.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
            </select>
          </div>
        </div>
        {!data ? (
          <QueryState error={error} />
        ) : data.items.length === 0 ? (
          <p className="text-sm text-muted-foreground">No articles.</p>
        ) : (
          <div className="overflow-x-auto">
            <Table aria-label="Articles">
              <TableHeader>
                <TableRow>
                  <TableHead>Article</TableHead>
                  <TableHead>For</TableHead>
                  <TableHead>Category</TableHead>
                  <TableHead>Review by</TableHead>
                  <TableHead>Tickets helped</TableHead>
                  <TableHead>Status</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {data.items.map((article) => (
                  <TableRow key={article.id}>
                    <TableCell className="max-w-80 font-medium">
                      <Link href={`/platform/knowledge-base/${article.id}`} className="hover:underline">
                        <span className="mr-2 text-muted-foreground">{article.number}</span>
                        {article.title}
                      </Link>
                    </TableCell>
                    <TableCell>{AUDIENCE_LABEL[article.audience]}</TableCell>
                    <TableCell>{article.categoryName}</TableCell>
                    <TableCell className={reviewOverdue(article.reviewDueOn, today) ? "text-destructive" : undefined}>
                      {article.reviewDueOn ? formatCalendarDay(article.reviewDueOn) : "—"}
                    </TableCell>
                    <TableCell>{article.tickets}</TableCell>
                    <TableCell>
                      <StatusBadge
                        status={article.workingStatus ?? article.status}
                        label={article.workingStatus ? VERSION_STATUS_LABEL[article.workingStatus] : ARTICLE_STATUS_LABEL[article.status]}
                      />
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </Section>
      {writing && (
        <RecordDialog
          title="Write an article"
          fields={[
            { name: "title", label: "Title", required: true },
            { name: "audience", label: "For", type: "select", required: true, options: AUDIENCE_OPTIONS },
            { name: "category", label: "Category", type: "select", required: true, options: categories.map((c) => ({ value: c.code, label: c.name })) },
            { name: "summary", label: "Summary, in a line or two", type: "textarea" },
            { name: "body", label: "Article", type: "textarea", required: true },
          ]}
          record={{ audience: "CUSTOMER", category: "HOW_TO" }}
          onClose={() => setWriting(false)}
          onSubmit={async (values) => {
            const made = await api.post<KbArticleDetail>(KB, blankToNull(values));
            router.push(`/platform/knowledge-base/${made.article.id}`);
          }}
        />
      )}
    </div>
  );
}
