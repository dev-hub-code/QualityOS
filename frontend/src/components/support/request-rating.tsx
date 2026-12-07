"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { FormError } from "@/components/forms/field";
import { Section, useRefresh } from "@/components/records/parts";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { api } from "@/lib/api";
import { SCORE_LABEL, SCORES, scoreText } from "@/lib/ticket-rating";
import type { RequestRating } from "@/lib/types";

const day = (value: string) =>
  new Date(value).toLocaleDateString("en-IN", { day: "numeric", month: "short", timeZone: "Asia/Kolkata" });

/** Once a request is resolved, whoever follows it rates how Support did, and may change it for 14 days. */
export function RequestRatingSection({ ticketId }: { ticketId: string }) {
  const path = `/support/tickets/${ticketId}/rating`;
  const refresh = useRefresh();
  const { data } = useQuery({ queryKey: [path], queryFn: () => api.get<RequestRating>(path) });
  const [score, setScore] = useState<number | null>(null);
  const [comment, setComment] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [failure, setFailure] = useState("");
  if (!data || (!data.canRate && data.score === null)) return null;
  if (!data.canRate && data.score !== null) {
    return (
      <Section title="Your rating">
        <p className="text-sm">{scoreText(data.score)}</p>
        {data.comment && <p className="mt-1 text-sm whitespace-pre-wrap text-muted-foreground">{data.comment}</p>}
      </Section>
    );
  }
  const chosen = score ?? data.score;
  const written = comment ?? data.comment ?? "";
  return (
    <Section title={data.score === null ? "How did we do?" : "Your rating"}>
      <form
        className="space-y-3"
        onSubmit={async (event) => {
          event.preventDefault();
          if (chosen === null) return;
          setFailure("");
          setSaving(true);
          try {
            await api.put(path, { score: chosen, comment: written.trim() || null });
            setScore(null);
            setComment(null);
            await refresh();
          } catch (cause) {
            setFailure(cause instanceof Error ? cause.message : "Something went wrong.");
          } finally {
            setSaving(false);
          }
        }}
      >
        <div className="flex flex-wrap gap-2" role="group" aria-label="Rating">
          {SCORES.map((value) => (
            <Button
              key={value}
              type="button"
              variant={chosen === value ? "default" : "outline"}
              aria-pressed={chosen === value}
              onClick={() => setScore(value)}
            >
              {value} {SCORE_LABEL[value]}
            </Button>
          ))}
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="rating-comment">Anything to add? (optional)</Label>
          <textarea
            id="rating-comment"
            className="min-h-20 w-full rounded-xl border bg-white/70 px-3 py-2 text-sm"
            maxLength={2000}
            value={written}
            onChange={(event) => setComment(event.target.value)}
          />
        </div>
        <FormError message={failure} />
        <div className="flex flex-wrap items-center gap-3">
          <Button type="submit" disabled={saving || chosen === null}>
            {data.score === null ? "Send rating" : "Change rating"}
          </Button>
          {data.changeUntil && (
            <span className="text-xs text-muted-foreground">You can change it until {day(data.changeUntil)}.</span>
          )}
        </div>
      </form>
    </Section>
  );
}
