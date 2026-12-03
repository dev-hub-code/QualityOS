"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { salesTime } from "@/components/platform/sales-parts";
import { PageHeader, QueryState, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { ACCESS_STATUS_LABEL, ANALYTICS } from "@/lib/datasets";
import type { Dataset, DatasetAccess, DatasetRole } from "@/lib/types";

type Dialog =
  | { kind: "ask"; dataset: Dataset }
  | { kind: "refuse"; access: DatasetAccess }
  | { kind: "open"; access: DatasetAccess }
  | { kind: "close"; access: DatasetAccess };

export default function DatasetsPage() {
  const refresh = useRefresh();
  const asks = usePermission("CC_DATASET_REQUEST");
  const [dialog, setDialog] = useState<Dialog | null>(null);
  const { data: datasets, error } = useQuery({
    queryKey: [`${ANALYTICS}/datasets`],
    queryFn: () => api.get<Dataset[]>(`${ANALYTICS}/datasets`),
  });
  const { data: access = [] } = useQuery({
    queryKey: [`${ANALYTICS}/datasets/access`],
    queryFn: () => api.get<DatasetAccess[]>(`${ANALYTICS}/datasets/access`),
  });
  const { data: roles = [] } = useQuery({
    queryKey: [`${ANALYTICS}/roles`],
    queryFn: () => api.get<DatasetRole[]>(`${ANALYTICS}/roles`),
    enabled: asks,
  });

  return (
    <div className="space-y-6">
      <PageHeader
        title="Datasets"
        subtitle="Fixed sets of figures for reports. Each is opened to a role only when the team that owns the data agrees, and none carries a person's details."
      />
      {!datasets ? (
        <QueryState error={error} />
      ) : (
        <div className="grid gap-4 lg:grid-cols-2">
          {datasets.map((dataset) => (
            <Section
              key={dataset.code}
              title={dataset.name}
              action={
                asks && (
                  <Button size="sm" variant="outline" onClick={() => setDialog({ kind: "ask", dataset })}>
                    Ask to open
                  </Button>
                )
              }
            >
              <p className="text-sm">{dataset.description}</p>
              <p className="mt-1 text-xs text-muted-foreground">
                {dataset.grain}. Owned by {dataset.ownerArea}.{" "}
                {dataset.readable ? "Open to you." : "Not open to you."}
              </p>
              <details className="mt-2 text-sm">
                <summary className="cursor-pointer text-muted-foreground">{dataset.columns.length} columns</summary>
                <ul className="mt-1 space-y-0.5">
                  {dataset.columns.map((column) => (
                    <li key={column.name}>
                      <span className="font-medium">{column.label}</span>{" "}
                      <span className="text-muted-foreground">— {column.description}</span>
                    </li>
                  ))}
                </ul>
              </details>
            </Section>
          ))}
        </div>
      )}

      {access.length > 0 && (
        <Section title="Who reads what">
          <div className="overflow-x-auto">
            <Table aria-label="Dataset access">
              <TableHeader>
                <TableRow>
                  <TableHead>Dataset</TableHead>
                  <TableHead>Role</TableHead>
                  <TableHead>State</TableHead>
                  <TableHead>Asked for</TableHead>
                  <TableHead>Decided</TableHead>
                  <TableHead className="text-right">Actions</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {access.map((entry) => (
                  <TableRow key={entry.id}>
                    <TableCell>{entry.datasetName}</TableCell>
                    <TableCell>{entry.roleName}</TableCell>
                    <TableCell>
                      <StatusBadge status={entry.status} label={ACCESS_STATUS_LABEL[entry.status]} />
                    </TableCell>
                    <TableCell className="text-sm whitespace-normal">
                      {entry.requestedBy}, {salesTime(entry.requestedAt)}: {entry.requestReason}
                    </TableCell>
                    <TableCell className="text-sm whitespace-normal">
                      {entry.closedBy
                        ? `Closed by ${entry.closedBy}: ${entry.closedReason}`
                        : entry.decidedBy
                          ? `${entry.decidedBy}${entry.decisionNote ? `: ${entry.decisionNote}` : ""}`
                          : "—"}
                    </TableCell>
                    <TableCell className="space-x-1 text-right whitespace-nowrap">
                      {entry.mayDecide && (
                        <>
                          <Button size="sm" onClick={() => setDialog({ kind: "open", access: entry })}>
                            Open
                          </Button>
                          <Button size="sm" variant="outline" onClick={() => setDialog({ kind: "refuse", access: entry })}>
                            Refuse
                          </Button>
                        </>
                      )}
                      {entry.mayClose && (
                        <Button size="sm" variant="ghost" onClick={() => setDialog({ kind: "close", access: entry })}>
                          Close
                        </Button>
                      )}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        </Section>
      )}

      {dialog?.kind === "ask" && (
        <RecordDialog
          title={`Ask to open ${dialog.dataset.name}`}
          fields={[
            {
              name: "roleId",
              label: "To the role",
              type: "select",
              required: true,
              options: roles.map(({ id, name }) => ({ value: id, label: name })),
            },
            REASON_FIELD,
          ]}
          extra={
            <p className="text-sm text-muted-foreground">
              Everyone who holds the role will read it. Someone in {dialog.dataset.ownerArea} decides.
            </p>
          }
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${ANALYTICS}/datasets/${dialog.dataset.code}/access`, values);
            await refresh();
          }}
        />
      )}
      {(dialog?.kind === "open" || dialog?.kind === "refuse") && (
        <RecordDialog
          title={`${dialog.kind === "open" ? "Open" : "Refuse"} ${dialog.access.datasetName} for ${dialog.access.roleName}`}
          fields={[{ name: "note", label: "Note", type: "textarea", required: dialog.kind === "refuse" }]}
          extra={<p className="text-sm text-muted-foreground">Asked because: {dialog.access.requestReason}</p>}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${ANALYTICS}/datasets/access/${dialog.access.id}/decision`, {
              version: dialog.access.version,
              decision: dialog.kind === "open" ? "OPEN" : "REFUSE",
              note: values.note,
            });
            await refresh();
          }}
        />
      )}
      {dialog?.kind === "close" && (
        <RecordDialog
          title={`Close ${dialog.access.datasetName} to ${dialog.access.roleName}`}
          fields={[REASON_FIELD]}
          extra={<p className="text-sm text-muted-foreground">Its holders stop reading it, and its reports stop running for them.</p>}
          onClose={() => setDialog(null)}
          onSubmit={async (values) => {
            await api.post(`${ANALYTICS}/datasets/access/${dialog.access.id}/close`, {
              version: dialog.access.version,
              reason: values.reason,
            });
            await refresh();
          }}
        />
      )}
    </div>
  );
}
