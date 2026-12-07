"use client";

import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { useDepartments, useTeams } from "@/components/platform/employee-dialog";
import { PlaceTable, type Place } from "@/components/platform/place-table";
import { PageHeader, QueryState, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { usePermission } from "@/hooks/use-me";
import { api } from "@/lib/api";

export default function TeamsPage() {
  const refresh = useRefresh();
  const manage = usePermission("CC_ORG_MANAGE");
  const { data: departments, error: departmentsError } = useDepartments();
  const { data: teams, error } = useTeams();
  const [adding, setAdding] = useState(false);
  return (
    <div className="space-y-6">
      <PageHeader title="Teams" subtitle="Each team belongs to one department.">
        {manage && departments && <Button onClick={() => setAdding(true)}>Add team</Button>}
      </PageHeader>
      {!teams || !departments ? (
        <QueryState error={error ?? departmentsError} />
      ) : (
        <PlaceTable
          kind="team"
          leader="Lead"
          places={teams.map((team): Place => ({
            ...team,
            leaderId: team.leadId,
            leaderName: team.leadName,
            departmentName: departments.find(({ id }) => id === team.departmentId)?.name,
          }))}
        />
      )}
      {adding && departments && (
        <RecordDialog
          title="Add team"
          fields={[
            {
              name: "departmentId",
              label: "Department",
              type: "select",
              required: true,
              options: departments.filter(({ active }) => active).map(({ id, name }) => ({ value: id, label: name })),
            },
            { name: "name", label: "Name", required: true },
            { name: "description", label: "Description", type: "textarea" },
            REASON_FIELD,
          ]}
          onClose={() => setAdding(false)}
          onSubmit={async (values) => {
            await api.post("/control-center/teams", values);
            await refresh();
          }}
        />
      )}
    </div>
  );
}
