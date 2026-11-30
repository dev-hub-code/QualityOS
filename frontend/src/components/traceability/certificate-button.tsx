"use client";

import { useState } from "react";

/** Downloads a certificate of analysis, or says here why there is none, such as an open recall. */
export function CertificateButton({ batchId, dispatchId }: { batchId: string; dispatchId?: string }) {
  const [message, setMessage] = useState("");
  const [pending, setPending] = useState(false);

  async function download() {
    setMessage("");
    setPending(true);
    try {
      const query = new URLSearchParams({ batchId, ...(dispatchId ? { dispatchId } : {}) });
      const response = await fetch(`/api/v1/inspections/certificate.pdf?${query}`);
      if (!response.ok) {
        const body = (await response.json().catch(() => null)) as { error?: { message?: string } } | null;
        setMessage(body?.error?.message ?? "The certificate could not be made. Please try again.");
        return;
      }
      const name = /filename="?([^";]+)"?/.exec(response.headers.get("content-disposition") ?? "")?.[1];
      const url = URL.createObjectURL(await response.blob());
      const link = document.createElement("a");
      link.href = url;
      link.download = name ?? "certificate.pdf";
      link.click();
      setTimeout(() => URL.revokeObjectURL(url), 10_000);
    } catch {
      setMessage("The certificate could not be made. Please try again.");
    } finally {
      setPending(false);
    }
  }

  return (
    <span className="inline-flex flex-wrap items-center gap-2 text-sm">
      <button type="button" className="underline" disabled={pending} onClick={download}>
        Certificate of analysis
      </button>
      {message && (
        <span role="alert" className="text-destructive">
          {message}
        </span>
      )}
    </span>
  );
}
