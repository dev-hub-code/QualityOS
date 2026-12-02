"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { REASON_FIELD } from "@/components/platform/billing-dialogs";
import { lookupAll, RecordLink, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useMe } from "@/hooks/use-me";
import { api } from "@/lib/api";
import type { EmployeeEntry } from "@/lib/types";

/** A department or a team. */
export interface Place {
  id: string;
  code?: string;
  name: string;
  description: string | null;
  departmentName?: string;
  leaderId: string | null;
  leaderName: string | null;
  active: boolean;
  version: number;
  employees: number;
}

interface PlaceTableProps {
  kind: "department" | "team";
  leader: "Head" | "Lead";
  places: Place[];
}

function EditDialog({ kind, leader, place, onClose }: Omit<PlaceTableProps, "places"> & { place: Place; onClose: () => void }) {
  const refresh = useRefresh();
  const { data: me } = useMe();
  const sees = me?.permissions.some((code) => code === "CC_EMPLOYEE_VIEW" || code === "CC_EMPLOYEE_MANAGE") ?? false;
  const filter = `&${kind}Id=${place.id}`;
  const { data: people } = useQuery({
    queryKey: ["/control-center/employees", `lookup${filter}`],
    queryFn: () => lookupAll<EmployeeEntry>("/control-center/employees", filter),
    enabled: sees,
  });
  if (sees && !people) return null;
  const options = (people ?? []).map(({ id, fullName }) => ({ value: id, label: fullName }));
  if (place.leaderId && !options.some(({ value }) => value === place.leaderId)) {
    options.push({ value: place.leaderId, label: place.leaderName ?? "" });
  }
  const leaderField = kind === "department" ? "headId" : "leadId";
  return (
    <RecordDialog
      title={`Change ${place.name}`}
      fields={[
        { name: "name", label: "Name", required: true },
        { name: "description", label: "Description", type: "textarea" },
        { name: leaderField, label: leader, type: "select", options },
        { name: "active", label: "Active", type: "checkbox" },
        REASON_FIELD,
      ]}
      record={{ ...place, [leaderField]: place.leaderId }}
      onClose={onClose}
      onSubmit={async (values) => {
        await api.put(`/control-center/${kind}s/${place.id}`, { ...values, version: place.version });
        await refresh();
      }}
    />
  );
}

export function PlaceTable({ kind, leader, places }: PlaceTableProps) {
  const { data: me } = useMe();
  const manage = me?.permissions.includes("CC_ORG_MANAGE") ?? false;
  const sees = me?.permissions.some((code) => code === "CC_EMPLOYEE_VIEW" || code === "CC_EMPLOYEE_MANAGE") ?? false;
  const [search, setSearch] = useState("");
  const [editing, setEditing] = useState<Place | null>(null);
  const shown = places.filter(({ name, departmentName, leaderName }) =>
    [name, departmentName, leaderName].some((text) => text?.toLowerCase().includes(search.trim().toLowerCase())),
  );
  const label = `Search ${kind}s`;
  return (
    <div className="space-y-3">
      <Input
        aria-label={label}
        placeholder={label}
        className="max-w-sm"
        value={search}
        onChange={(event) => setSearch(event.target.value)}
      />
      <div className="glass overflow-x-auto rounded-2xl">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Name</TableHead>
              {kind === "team" && <TableHead>Department</TableHead>}
              <TableHead>{leader}</TableHead>
              <TableHead>People</TableHead>
              <TableHead>State</TableHead>
              {manage && <TableHead className="text-right">Actions</TableHead>}
            </TableRow>
          </TableHeader>
          <TableBody>
            {shown.map((place) => (
              <TableRow key={place.id}>
                <TableCell>
                  <div className="font-medium">{place.name}</div>
                  <div className="text-sm whitespace-normal text-muted-foreground">{place.description}</div>
                </TableCell>
                {kind === "team" && <TableCell>{place.departmentName}</TableCell>}
                <TableCell>{place.leaderName ?? "None"}</TableCell>
                <TableCell>
                  {sees ? (
                    <RecordLink href={`/platform/employees?${kind}Id=${place.id}`}>{place.employees}</RecordLink>
                  ) : (
                    place.employees
                  )}
                </TableCell>
                <TableCell>
                  <StatusBadge status={place.active ? "ACTIVE" : "INACTIVE"} />
                </TableCell>
                {manage && (
                  <TableCell className="text-right">
                    <Button size="sm" variant="outline" aria-label={`Change ${place.name}`} onClick={() => setEditing(place)}>
                      Change
                    </Button>
                  </TableCell>
                )}
              </TableRow>
            ))}
            {shown.length === 0 && (
              <TableRow>
                <TableCell colSpan={6} className="py-8 text-center text-muted-foreground">
                  {places.length === 0 ? `No ${kind}s yet.` : `No ${kind}s match.`}
                </TableCell>
              </TableRow>
            )}
          </TableBody>
        </Table>
      </div>
      {editing && <EditDialog kind={kind} leader={leader} place={editing} onClose={() => setEditing(null)} />}
    </div>
  );
}
