"use client";

import { salesTime } from "@/components/platform/sales-parts";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { signInSummary } from "@/lib/security";
import type { SignIn } from "@/lib/types";

export function SignInsTable({ signIns, label }: { signIns: SignIn[]; label: string }) {
  if (signIns.length === 0) return <p className="text-sm text-muted-foreground">No sign-ins.</p>;
  return (
    <div className="overflow-x-auto">
      <Table aria-label={label}>
        <TableHeader>
          <TableRow>
            <TableHead>When</TableHead>
            <TableHead>Account</TableHead>
            <TableHead>Outcome</TableHead>
            <TableHead>Address</TableHead>
            <TableHead>Device</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {signIns.map((signIn) => (
            <TableRow key={signIn.id}>
              <TableCell className="whitespace-nowrap">{salesTime(signIn.occurredAt)}</TableCell>
              <TableCell className="max-w-72 truncate">
                {signIn.email}
                {signIn.operator && <span className="ml-2 text-xs text-muted-foreground">operator</span>}
              </TableCell>
              <TableCell className={signIn.outcome === "SUCCESS" ? undefined : "text-destructive"}>
                {signInSummary(signIn.outcome, signIn.secondFactor, signIn.lockedAccount)}
              </TableCell>
              <TableCell className="font-mono text-xs">{signIn.address}</TableCell>
              <TableCell>{signIn.device}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  );
}
