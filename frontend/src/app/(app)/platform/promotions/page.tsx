"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { formatMoney } from "@/components/billing/subscription-banner";
import { PROMOTIONS, termsFields, termsRequest, usePromotionPlans } from "@/components/platform/promotion-parts";
import { Tabs } from "@/components/platform/security-parts";
import { PageHeader, QueryState, Section, StatusBadge } from "@/components/records/parts";
import { RecordDialog } from "@/components/records/record-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { usePermission } from "@/hooks/use-me";
import { api, type PageResponse } from "@/lib/api";
import { indiaToday } from "@/lib/hr";
import { percentOff, PROMOTION_STATUS_LABEL, PROMOTION_TABS, usesLabel } from "@/lib/promotions";
import type { Promotion, PromotionDetail } from "@/lib/types";

export default function PromotionsPage() {
  const router = useRouter();
  const writes = usePermission("CC_PROMOTION_MANAGE");
  const plans = usePromotionPlans();
  const [status, setStatus] = useState("");
  const [search, setSearch] = useState("");
  const [writing, setWriting] = useState(false);
  const params = new URLSearchParams({ size: "100", ...(status && { status }), ...(search.trim() && { search: search.trim() }) });
  const path = `${PROMOTIONS}?${params}`;
  const { data, error } = useQuery({ queryKey: [path], queryFn: () => api.get<PageResponse<Promotion>>(path), placeholderData: keepPreviousData });
  return (
    <div className="space-y-6">
      <PageHeader title="Promotion codes" subtitle="A percentage off a customer's first invoice. Sales writes a code; someone in billing makes it live.">
        {writes && <Button onClick={() => setWriting(true)}>Write a code</Button>}
      </PageHeader>
      <Section title="Codes">
        <Tabs label="Which codes" tabs={PROMOTION_TABS} value={status} onChange={setStatus} />
        <div className="mb-3 space-y-1.5">
          <Label htmlFor="promotion-search">Search</Label>
          <Input id="promotion-search" className="w-64" value={search} onChange={(event) => setSearch(event.target.value)} />
        </div>
        {!data ? (
          <QueryState error={error} />
        ) : data.items.length === 0 ? (
          <p className="text-sm text-muted-foreground">No codes.</p>
        ) : (
          <div className="overflow-x-auto">
            <Table aria-label="Promotion codes">
              <TableHeader>
                <TableRow>
                  <TableHead>Code</TableHead>
                  <TableHead>Off</TableHead>
                  <TableHead>Uses</TableHead>
                  <TableHead>Given on paid invoices</TableHead>
                  <TableHead>Status</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {data.items.map((promotion) => (
                  <TableRow key={promotion.id}>
                    <TableCell className="font-medium">
                      <Link href={`/platform/promotions/${promotion.id}`} className="hover:underline">{promotion.code}</Link>
                      <p className="text-xs font-normal text-muted-foreground">{promotion.description}</p>
                    </TableCell>
                    <TableCell>{percentOff(promotion.percent)}</TableCell>
                    <TableCell>{usesLabel(promotion.uses, promotion.maxUses)}</TableCell>
                    <TableCell>{formatMoney(promotion.discountGiven)}</TableCell>
                    <TableCell><StatusBadge status={promotion.status} label={PROMOTION_STATUS_LABEL[promotion.status]} /></TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </Section>
      {writing && (
        <RecordDialog
          title="Write a promotion code"
          fields={termsFields(plans)}
          record={{ startsOn: indiaToday() }}
          onClose={() => setWriting(false)}
          onSubmit={async (values) => {
            const made = await api.post<PromotionDetail>(PROMOTIONS, termsRequest(values));
            router.push(`/platform/promotions/${made.promotion.id}`);
          }}
        />
      )}
    </div>
  );
}
