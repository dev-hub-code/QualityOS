"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";
import { useFailure } from "@/components/platform/sales-parts";
import { Section, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { articleReply, AUDIENCE_LABEL, helpPath } from "@/lib/knowledge-base";
import type { KbTicketArticle } from "@/lib/types";

export const KB = "/control-center/knowledge-base";

export const useSupportCategories = () =>
  useQuery({
    queryKey: ["/control-center/support/categories"],
    queryFn: () => api.get<{ code: string; name: string }[]>("/control-center/support/categories"),
  });

/** Articles linked to a ticket, then those of its category. A customer article can go to the customer in a reply. */
export function TicketArticles({ ticketId, replyPath, mayReply }: { ticketId: string; replyPath: string; mayReply: boolean }) {
  const refresh = useRefresh();
  const works = usePermission("PLATFORM_SUPPORT_WORK");
  const { failure, attempt } = useFailure();
  const [replying, setReplying] = useState<KbTicketArticle | null>(null);
  const path = `${KB}/tickets/${ticketId}`;
  const { data = [] } = useQuery({ queryKey: [path], queryFn: () => api.get<KbTicketArticle[]>(path) });
  const link = (article: KbTicketArticle, linked: boolean) =>
    attempt(async () => {
      await api.put(`${path}/articles/${article.id}`, { linked });
      await refresh();
    });
  return (
    <Section title="Knowledge base">
      {failure && <p role="alert" className="mb-2 text-sm text-destructive">{failure}</p>}
      {data.length === 0 ? (
        <p className="text-sm text-muted-foreground">No articles for this category yet.</p>
      ) : (
        <ul aria-label="Articles for this ticket" className="divide-y text-sm">
          {data.map((article) => (
            <li key={article.id} className="flex flex-wrap items-center gap-3 py-2">
              <Link href={`/platform/knowledge-base/${article.id}`} className="font-medium hover:underline">
                <span className="mr-2 text-muted-foreground">{article.number}</span>
                {article.title}
              </Link>
              <span className="text-xs text-muted-foreground">
                {AUDIENCE_LABEL[article.audience]} · helped {article.tickets} {article.tickets === 1 ? "ticket" : "tickets"}
              </span>
              {works && (
                <span className="ml-auto flex gap-2">
                  {mayReply && article.audience === "CUSTOMER" && (
                    <Button size="sm" variant="outline" onClick={() => setReplying(article)}>Send to customer</Button>
                  )}
                  <Button size="sm" variant={article.linked ? "ghost" : "outline"} onClick={() => link(article, !article.linked)}>
                    {article.linked ? `Unlink ${article.number}` : `Link ${article.number}`}
                  </Button>
                </span>
              )}
            </li>
          ))}
        </ul>
      )}
      {replying && (
        <RecordDialog
          title="Reply to the customer"
          fields={[{ name: "body", label: "Reply to the customer", type: "textarea", required: true }]}
          record={{ body: articleReply(replying.title, `${window.location.origin}${helpPath(replying.id)}`) }}
          onClose={() => setReplying(null)}
          onSubmit={async (values) => {
            await api.post(`${replyPath}/notes`, { body: values.body, toCustomer: true });
            if (!replying.linked) await api.put(`${path}/articles/${replying.id}`, { linked: true });
            await refresh();
          }}
        />
      )}
    </Section>
  );
}
