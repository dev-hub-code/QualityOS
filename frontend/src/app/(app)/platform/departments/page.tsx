"use client";

import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { useDepartments } from "@/components/platform/employee-dialog";
import { PlaceTable, type Place } from "@/components/platform/place-table";
import { PageHeader, QueryState, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";

export default function DepartmentsPage() {
  const refresh = useRefresh();
  const manage = usePermission("CC_ORG_MANAGE");
  const { data, error } = useDepartments();
  const [adding, setAdding] = useState(false);
  return (
    <div className="space-y-6">
      <PageHeader title="Departments" subtitle="ProductionOS's own departments. Customers' organisations are separate.">
        {manage && <Button onClick={() => setAdding(true)}>Add department</Button>}
      </PageHeader>
      {!data ? (
        <QueryState error={error} />
      ) : (
        <PlaceTable
          kind="department"
          leader="Head"
          places={data.map((department): Place => ({ ...department, leaderId: department.headId, leaderName: department.headName }))}
        />
      )}
      {adding && (
        <RecordDialog
          title="Add department"
          fields={[
            { name: "code", label: "Code (capital letters, digits and underscores)", required: true },
            { name: "name", label: "Name", required: true },
            { name: "description", label: "Description", type: "textarea" },
            REASON_FIELD,
          ]}
          onClose={() => setAdding(false)}
          onSubmit={async (values) => {
            await api.post("/control-center/departments", values);
            await refresh();
          }}
        />
      )}
    </div>
  );
}
