"use client";

import { useQuery } from "@tanstack/react-query";
import { useParams, useRouter } from "next/navigation";
import { useState } from "react";
import { KB, useSupportCategories } from "@/components/platform/knowledge-base-parts";
import { blankToNull, salesTime, useFailure } from "@/components/platform/sales-parts";
import { Details, PageHeader, QueryState, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { formatCalendarDay } from "@/lib/dates";
import { indiaToday } from "@/lib/hr";
import { ARTICLE_STATUS_LABEL, AUDIENCE_LABEL, AUDIENCE_OPTIONS, helpPath, reviewOverdue, VERSION_STATUS_LABEL } from "@/lib/knowledge-base";
import type { KbArticleDetail, KbVersion, SupportAssignee } from "@/lib/types";

type Dialog = "edit" | "return" | "care" | "retire";

function Article({ version, label }: { version: KbVersion; label: string }) {
  return (
    <Section title={label}>
      <h2 className="text-lg font-semibold">{version.title}</h2>
      {version.summary && <p className="mt-1 text-sm text-muted-foreground">{version.summary}</p>}
      <p className="mt-2 text-xs text-muted-foreground">{AUDIENCE_LABEL[version.audience]} · revision {version.revision}</p>
      <div className="mt-4 whitespace-pre-wrap text-sm leading-relaxed">{version.body}</div>
    </Section>
  );
}

export default function KnowledgeBaseArticlePage() {
  const { articleId } = useParams<{ articleId: string }>();
  const router = useRouter();
  const refresh = useRefresh();
  const writes = usePermission("PLATFORM_SUPPORT_WORK");
  const publishes = usePermission("CC_KB_PUBLISH");
  const { failure, attempt } = useFailure();
  const [dialog, setDialog] = useState<Dialog | null>(null);
  const path = `${KB}/${articleId}`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<KbArticleDetail>(path) });
  const { data: categories = [] } = useSupportCategories();
  const { data: people = [] } = useQuery({
    queryKey: ["/control-center/support/assignees"],
    queryFn: () => api.get<SupportAssignee[]>("/control-center/support/assignees"),
    enabled: publishes && dialog === "care",
  });
  if (!data) return <QueryState error={error} />;
  const { article, versions } = data;
  const published = versions.find((version) => version.status === "PUBLISHED");
  const working = versions.find((version) => version.status === "DRAFT" || version.status === "IN_REVIEW");
  const retired = article.status === "RETIRED";
  const act = (step: string) =>
    attempt(async () => {
      const answer = await api.post<KbArticleDetail | { gone: boolean }>(`${path}/${step}`, { version: article.version });
      if ("gone" in answer && answer.gone) router.push("/platform/knowledge-base");
      else await refresh();
    });
  return (
    <div className="max-w-4xl space-y-6">
      <PageHeader title={article.title} subtitle={`${article.number} · ${article.categoryName} · ${AUDIENCE_LABEL[article.audience]}`}>
        <StatusBadge status={article.status} label={ARTICLE_STATUS_LABEL[article.status]} />
        {writes && !retired && <Button variant="outline" onClick={() => setDialog("edit")}>{working ? "Edit draft" : "Change it"}</Button>}
        {writes && working?.status === "DRAFT" && <Button onClick={() => act("submit")}>Ask to publish</Button>}
        {publishes && working?.status === "IN_REVIEW" && !working.mine && (
          <>
            <Button
              onClick={() =>
                attempt(async () => {
                  await api.post(`${path}/decision`, { version: article.version, decision: "PUBLISH" });
                  await refresh();
                })
              }
            >
              Publish
            </Button>
            <Button variant="outline" onClick={() => setDialog("return")}>Return</Button>
          </>
        )}
      </PageHeader>
      {failure && <p role="alert" className="text-sm text-destructive">{failure}</p>}
      {working && (
        <Section
          title={working.status === "IN_REVIEW" ? "Waiting to be published" : "Draft"}
          action={writes ? <Button size="sm" variant="ghost" onClick={() => act("discard")}>Throw the draft away</Button> : undefined}
        >
          <p className="text-sm">
            Revision {working.revision}, started by {working.startedBy}
            {working.editedBy !== working.startedBy && `, last changed by ${working.editedBy}`}, {salesTime(working.updatedAt)}.
            {working.status === "IN_REVIEW" && working.mine && " Someone else publishes it: you wrote or changed it."}
          </p>
          {working.decisionNote && <p className="mt-2 text-sm"><strong>Returned:</strong> {working.decisionNote}</p>}
        </Section>
      )}
      {working && <Article version={working} label={published ? "The change" : "The draft"} />}
      {published && <Article version={published} label={article.audience === "CUSTOMER" ? "What customers read" : "What support reads"} />}
      {published && (
        <Section
          title="Looking after it"
          action={
            <span className="flex gap-2">
              {!retired && (article.owned || publishes) && <Button size="sm" variant="outline" onClick={() => act("reviewed")}>Still right</Button>}
              {publishes && !retired && <Button size="sm" variant="outline" onClick={() => setDialog("care")}>Change</Button>}
              {publishes && !retired && <Button size="sm" variant="ghost" onClick={() => setDialog("retire")}>Retire</Button>}
            </span>
          }
        >
          <Details
            items={[
              ["Owner", article.ownerName ?? "Nobody"],
              ["Reviewed every", `${article.reviewMonths} months`],
              ["Next review", article.reviewDueOn ? `${formatCalendarDay(article.reviewDueOn)}${reviewOverdue(article.reviewDueOn, indiaToday()) ? " (due now)" : ""}` : "—"],
              ["Tickets it helped with", String(article.tickets)],
              ...(article.audience === "CUSTOMER" && !retired ? [["Customers read it at", helpPath(article.id)] as [string, string]] : []),
              ...(retired ? [["Retired", `${salesTime(article.retiredAt!)}: ${article.retiredNote}`] as [string, string]] : []),
            ]}
          />
        </Section>
      )}
      <Section title="Versions">
        <ol aria-label="Versions" className="divide-y text-sm">
          {versions.map((version) => (
            <li key={version.id} className="flex flex-wrap items-center gap-3 py-2">
              <span className="font-medium">Revision {version.revision}</span>
              <StatusBadge status={version.status} label={VERSION_STATUS_LABEL[version.status]} />
              <span className="text-muted-foreground">
                by {version.startedBy}
                {version.decidedBy && `, ${version.status === "DRAFT" ? "returned" : "published"} by ${version.decidedBy}`}
                {version.publishedAt && `, ${salesTime(version.publishedAt)}`}
              </span>
            </li>
          ))}
        </ol>
      </Section>

      {dialog === "edit" && (
        <RecordDialog
          title={working ? `Edit the draft of ${article.number}` : `Change ${article.number}`}
          fields={[
            { name: "title", label: "Title", required: true },
            { name: "audience", label: "For", type: "select", required: true, options: AUDIENCE_OPTIONS },
            { name: "category", label: "Category", type: "select", required: true, options: categories.map((c) => ({ value: c.code, label: c.name })) },
            { name: "summary", label: "Summary, in a line or two", type: "textarea" },
            { name: "body", label: "Article", type: "textarea", required: true },
          ]}
          record={working ?? published ?? article}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.put(`${path}/draft`, { ...blankToNull(values), version: article.version });
            await refresh();
          }}
        />
      )}
      {dialog === "return" && (
        <RecordDialog
          title={`Return ${article.number}`}
          fields={[{ name: "note", label: "What needs changing", type: "textarea", required: true }]}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${path}/decision`, { version: article.version, decision: "RETURN", note: values.note });
            await refresh();
          }}
        />
      )}
      {dialog === "care" && (
        <RecordDialog
          title={`Looking after ${article.number}`}
          fields={[
            { name: "ownerId", label: "Owner", type: "select", options: people.map((person) => ({ value: person.id, label: person.fullName })) },
            { name: "reviewMonths", label: "Review every (months)", type: "decimal", whole: true, required: true },
          ]}
          record={{ ownerId: article.ownerId ?? "", reviewMonths: String(article.reviewMonths) }}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.put(`${path}/care`, { version: article.version, ownerId: values.ownerId || null, reviewMonths: Number(values.reviewMonths) });
            await refresh();
          }}
        />
      )}
      {dialog === "retire" && (
        <RecordDialog
          title={`Retire ${article.number}`}
          fields={[{ name: "note", label: "Why", type: "textarea", required: true }]}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${path}/retire`, { version: article.version, note: values.note });
            await refresh();
          }}
        />
      )}
    </div>
  );
}
