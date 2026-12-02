"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { CandidatesTable, RECRUITMENT } from "@/components/platform/recruitment-parts";
import { PageHeader, QueryState, Section } from "@/components/records/parts";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { api, type PageResponse } from "@/lib/api";
import type { Candidate } from "@/lib/types";

export default function CandidatesPage() {
  const [search, setSearch] = useState("");
  const params = new URLSearchParams({ size: "100", ...(search.trim() && { search: search.trim() }) });
  const path = `${RECRUITMENT}/candidates?${params}`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<PageResponse<Candidate>>(path), placeholderData: keepPreviousData });
  return (
    <div className="space-y-6">
      <PageHeader title="Candidates" subtitle="Everyone you may read, on every opening." />
      <Section title="Candidates">
        <div className="mb-3 space-y-1.5">
          <Label htmlFor="candidate-search">Number, name or email</Label>
          <Input id="candidate-search" className="w-64" value={search} onChange={(event) => setSearch(event.target.value)} />
        </div>
        {!data ? <QueryState error={error} /> : <CandidatesTable candidates={data.items} showOpening />}
      </Section>
    </div>
  );
}
