"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { FormError } from "@/components/forms/field";
import { PageHeader, Section } from "@/components/records/parts";
import { Button } from "@/components/ui/button";
import { api, type PageResponse } from "@/lib/api";
import { formatDateTime } from "@/lib/dates";
import type { ControlCenterNotification, ControlCenterNotificationPreference } from "@/lib/types";
import { refreshAfterChange } from "@/lib/refresh";

const BASE = "/control-center/notifications";

function Preferences() {
  const queryClient = useQueryClient();
  const { data = [] } = useQuery({
    queryKey: [`${BASE}/preferences`],
    queryFn: () => api.get<ControlCenterNotificationPreference[]>(`${BASE}/preferences`),
  });
  const change = useMutation({
    mutationFn: ({ type, emailEnabled }: { type: string; emailEnabled: boolean }) =>
      api.put<ControlCenterNotificationPreference[]>(`${BASE}/preferences/${type}`, { emailEnabled }),
    onSuccess: (saved) => queryClient.setQueryData([`${BASE}/preferences`], saved),
  });
  return (
    <Section title="Email me when">
      <p className="mb-3 text-sm text-muted-foreground">Everything shows here. These also come by email, unless you turn them off.</p>
      <FormError message={change.error?.message} />
      <ul className="space-y-2">
        {data.map((preference) => (
          <li key={preference.type}>
            <label className="flex items-start gap-2 text-sm">
              <input
                type="checkbox"
                className="mt-1"
                checked={preference.emailEnabled}
                disabled={change.isPending}
                onChange={(event) => change.mutate({ type: preference.type, emailEnabled: event.target.checked })}
              />
              <span>
                <span className="block font-medium">{preference.name}</span>
                <span className="block text-muted-foreground">{preference.description}</span>
              </span>
            </label>
          </li>
        ))}
      </ul>
    </Section>
  );
}

/** The operator's own Control Center notifications: work, decisions, escalations and their access. */
export default function ControlCenterNotificationsPage() {
  const queryClient = useQueryClient();
  const router = useRouter();
  const [unread, setUnread] = useState(false);
  const { data } = useQuery({
    queryKey: [BASE, unread],
    queryFn: () => api.get<PageResponse<ControlCenterNotification>>(`${BASE}?size=50&unread=${unread}`),
  });
  const refreshAll = () =>
    Promise.all([
      refreshAfterChange(queryClient, { queryKey: [BASE] }),
      refreshAfterChange(queryClient, { queryKey: [`${BASE}/unread-count`] }),
    ]);
  const readAll = useMutation({ mutationFn: () => api.post(`${BASE}/read-all`), onSuccess: refreshAll });
  const open = useMutation({
    mutationFn: (notification: ControlCenterNotification) => api.post(`${BASE}/${notification.id}/read`),
    onSuccess: async (_, notification) => {
      await refreshAll();
      if (notification.link) router.push(notification.link);
    },
  });
  const items = data?.items ?? [];
  return (
    <div className="max-w-2xl space-y-6">
      <PageHeader title="My notifications" subtitle="What others did to your work, what waits for you, and changes to your access.">
        <Button variant="outline" onClick={() => setUnread(!unread)}>
          {unread ? "Show all" : "Show unread"}
        </Button>
        <Button variant="outline" disabled={readAll.isPending} onClick={() => readAll.mutate()}>
          Mark all read
        </Button>
      </PageHeader>
      <FormError message={open.error?.message ?? readAll.error?.message} />
      {data && items.length === 0 && <p className="text-sm text-muted-foreground">Nothing to show.</p>}
      <ul aria-label="Notifications" className="divide-y glass rounded-2xl">
        {items.map((notification) => (
          <li key={notification.id}>
            <button type="button" className="w-full p-3 text-left text-sm hover:bg-muted" onClick={() => open.mutate(notification)}>
              <span className={notification.read ? "block" : "block font-semibold"}>{notification.title}</span>
              {notification.body && <span className="block text-muted-foreground">{notification.body}</span>}
              <span className="block text-xs text-muted-foreground">{formatDateTime(notification.createdAt)}</span>
            </button>
          </li>
        ))}
      </ul>
      <Preferences />
    </div>
  );
}
