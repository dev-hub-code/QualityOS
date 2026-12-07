"use client";

import { usePathname } from "next/navigation";
import type { ReactNode } from "react";
import { ReauthPrompt } from "@/components/platform/reauth-prompt";
import { useMe } from "@/hooks/use-me";
import { refusedPage } from "@/lib/navigation";

/** A convenience only. The backend refuses every platform request on its own. */
export default function PlatformLayout({ children }: { children: ReactNode }) {
  const { data: me } = useMe();
  const pathname = usePathname();
  if (!me) return null;
  if (!me.permissions.includes("PLATFORM_ADMIN")) {
    return <p role="alert">You do not have access to the Control Center.</p>;
  }
  const page = refusedPage(pathname, me.permissions);
  if (page) {
    return <p role="alert">Your team does not have access to {page.label}. Ask a Super Admin if you need it.</p>;
  }
  return (
    <>
      {children}
      <ReauthPrompt />
    </>
  );
}
