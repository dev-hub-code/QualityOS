"use client";

import { useRouter } from "next/navigation";
import { useEffect } from "react";
import { useMe } from "@/hooks/use-me";
import { controlCenterHome } from "@/lib/navigation";

/** The Control Center's first page, which depends on the operator's team. */
export default function PlatformPage() {
  const { data: me } = useMe();
  const router = useRouter();
  useEffect(() => {
    if (me) router.replace(controlCenterHome(me.permissions));
  }, [me, router]);
  return <p className="text-sm text-muted-foreground">Loading…</p>;
}
