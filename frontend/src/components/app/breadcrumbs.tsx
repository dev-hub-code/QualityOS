"use client";

import { ChevronRight } from "lucide-react";
import Link from "next/link";
import { breadcrumbs } from "@/lib/breadcrumbs";
import type { NavItem } from "@/lib/navigation";
import { usePageTitles } from "@/lib/page-titles";

export function Breadcrumbs({ pathname, openable, home }: { pathname: string; openable: readonly NavItem[]; home?: string }) {
  const titles = usePageTitles();
  const trail = breadcrumbs(pathname, openable, (path) => titles.get(path), home);
  if (trail.length === 0) return null;
  return (
    <nav aria-label="Breadcrumb" className="mb-3 print:hidden">
      <ol className="flex flex-wrap items-center gap-x-1 gap-y-0.5 text-sm text-muted-foreground">
        {trail.map(({ label, href }, index) => {
          const last = index === trail.length - 1;
          return (
            <li key={index} className="flex min-w-0 items-center gap-1">
              {index > 0 && <ChevronRight aria-hidden className="size-3.5 shrink-0" />}
              {href ? (
                <Link href={href} title={label} className="max-w-60 truncate underline-offset-4 hover:text-primary hover:underline">
                  {label}
                </Link>
              ) : (
                <span
                  aria-current={last ? "page" : undefined}
                  title={label}
                  className={`max-w-60 truncate ${last ? "font-medium text-[#1b2a55]" : ""}`}
                >
                  {label}
                </span>
              )}
            </li>
          );
        })}
      </ol>
    </nav>
  );
}
