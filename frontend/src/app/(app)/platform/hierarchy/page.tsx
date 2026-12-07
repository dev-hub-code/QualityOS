"use client";

import { useQuery } from "@tanstack/react-query";
import { PageHeader, QueryState, RecordLink } from "@/components/records/parts";
import { api } from "@/lib/api";
import { hierarchyTree, type HierarchyNode } from "@/lib/organisation";
import type { HierarchyEntry } from "@/lib/types";

function People({ nodes, label }: { nodes: HierarchyNode[]; label: string }) {
  return (
    <ul aria-label={label} className="space-y-3">
      {nodes.map((node) => (
        <li key={node.id}>
          <RecordLink href={`/platform/employees/${node.id}`}>{node.fullName}</RecordLink>
          <div className="text-sm text-muted-foreground">
            {[node.designation, node.departmentName, node.teamName].filter(Boolean).join(", ") || "No position yet"}
          </div>
          {node.reports.length > 0 && (
            <div className="mt-3 ml-2 border-l pl-4">
              <People nodes={node.reports} label={`Reporting to ${node.fullName}`} />
            </div>
          )}
        </li>
      ))}
    </ul>
  );
}

export default function HierarchyPage() {
  const { data, error } = useQuery({
    queryKey: ["/control-center/hierarchy"],
    queryFn: () => api.get<HierarchyEntry[]>("/control-center/hierarchy"),
  });
  return (
    <div className="space-y-6">
      <PageHeader title="Hierarchy" subtitle="Who reports to whom, as far as your roles reach." />
      {!data ? (
        <QueryState error={error} />
      ) : data.length === 0 ? (
        <p className="text-sm text-muted-foreground">No employees yet.</p>
      ) : (
        <div className="glass rounded-2xl p-5">
          <People nodes={hierarchyTree(data)} label="Employees" />
        </div>
      )}
    </div>
  );
}
