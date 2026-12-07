"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { downloadFile } from "@/lib/api";

/** Everything the organisation holds, as a ZIP, for those who manage it. */
export function OrganisationExport() {
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState("");
  async function download() {
    setPending(true);
    setMessage("");
    try {
      await downloadFile(
        "/organizations/current/export",
        undefined,
        "qualityos-export.zip",
      );
    } catch (failure) {
      setMessage(
        failure instanceof Error
          ? failure.message
          : "The export could not be made. Please try again.",
      );
    } finally {
      setPending(false);
    }
  }
  return (
    <section aria-labelledby="your-data" className="space-y-3">
      <h2 id="your-data" className="text-lg font-semibold">
        Your data
      </h2>
      <p className="text-sm text-muted-foreground">
        Download everything this organisation holds: its records as JSON, one
        file for each kind, its members and the files attached to records.
        Passwords and other secrets are left out. Downloading is recorded in the
        audit log.
      </p>
      <Button variant="outline" disabled={pending} onClick={download}>
        {pending ? "Preparing…" : "Download all your data"}
      </Button>
      {message && (
        <p role="alert" className="text-sm text-destructive">
          {message}
        </p>
      )}
    </section>
  );
}
