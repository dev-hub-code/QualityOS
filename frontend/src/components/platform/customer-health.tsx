"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { QueryState, Section, StatusBadge, useRefresh } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { usePermission } from "@/hooks/use-me";
import { api, ApiError } from "@/lib/api";
import { LEVEL_BADGE, LEVEL_LABEL, sinceText } from "@/lib/customer-health";
import type { CustomerHealth, FollowUpChoice } from "@/lib/types";

export function HealthBadge({ health }: { health: Pick<CustomerHealth, "level"> }) {
  return <StatusBadge status={LEVEL_BADGE[health.level]} label={LEVEL_LABEL[health.level]} />;
}

/** Who follows an organisation up: anyone who may see customers, or nobody. */
export function FollowUpDialog({ health, onClose }: { health: CustomerHealth; onClose: () => void }) {
  const refresh = useRefresh();
  const { data: choices } = useQuery({
    queryKey: ["/platform/customer-health/follow-up-choices"],
    queryFn: () => api.get<FollowUpChoice[]>("/platform/customer-health/follow-up-choices"),
  });
  if (!choices) return null;
  return (
    <RecordDialog
      title={`Follow up ${health.organisation}`}
      fields={[
        {
          name: "employeeId",
          label: "Who follows it up",
          type: "select",
          options: choices.map(({ employeeId, name }) => ({ value: employeeId, label: name })),
        },
        { name: "note", label: "Note", type: "textarea" },
      ]}
      record={{ employeeId: health.followUp?.employeeId ?? "", note: health.followUp?.note ?? "" }}
      onClose={onClose}
      onSubmit={async (values) => {
        await api.put(`/platform/customer-health/${health.tenantId}/follow-up`, {
          employeeId: values.employeeId || null,
          note: values.note || null,
          version: health.version,
        });
        await refresh();
      }}
    />
  );
}

/** An organisation's health on its page: the level, why, and who follows it up. Trials and closed ones have none. */
export function OrganisationHealth({ tenantId }: { tenantId: string }) {
  const manage = usePermission("PLATFORM_CUSTOMER_MANAGE");
  const [following, setFollowing] = useState(false);
  const path = `/platform/customer-health/${tenantId}`;
  const { data, error } = useQuery({
    queryKey: [path],
    queryFn: () => api.get<CustomerHealth>(path),
    retry: false,
  });
  if (error instanceof ApiError && error.status === 404) return null;
  return (
    <Section
      title="Health"
      action={
        manage &&
        data &&
        data.level !== "HEALTHY" && (
          <Button size="sm" variant="outline" onClick={() => setFollowing(true)}>
            {data.followUp ? "Change who follows up" : "Take it on"}
          </Button>
        )
      }
    >
      {!data ? (
        <QueryState error={error} />
      ) : (
        <div className="space-y-2 text-sm">
          <div className="flex flex-wrap items-center gap-2">
            <HealthBadge health={data} />
            <span className="text-muted-foreground">{sinceText(data.level, data.levelSince)}</span>
          </div>
          {data.reasons.length > 0 && (
            <ul aria-label="Reasons" className="list-disc pl-5">
              {data.reasons.map((reason) => (
                <li key={reason.code}>{reason.label}</li>
              ))}
            </ul>
          )}
          <p>
            {data.followUp ? (
              <>
                Followed up by <strong>{data.followUp.name}</strong>
                {data.followUp.note && `: ${data.followUp.note}`}
              </>
            ) : data.level === "HEALTHY" ? (
              "Nothing to follow up."
            ) : (
              "Nobody follows it up yet."
            )}
          </p>
        </div>
      )}
      {following && data && <FollowUpDialog health={data} onClose={() => setFollowing(false)} />}
    </Section>
  );
}
