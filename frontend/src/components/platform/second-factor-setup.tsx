"use client";

import { useQuery } from "@tanstack/react-query";
import QRCode from "qrcode";
import { useState, type FormEvent } from "react";
import { Field, FormError } from "@/components/forms/field";
import { Button } from "@/components/ui/button";
import { api, ApiError } from "@/lib/api";
import type { SecondFactorEnrolment, SecondFactorState } from "@/lib/types";

function explain(failure: unknown) {
  return failure instanceof ApiError ? failure.message : "Something went wrong. Please try again.";
}

/** Optional. Nothing changes until the operator's authenticator app has confirmed a code. */
function SecondFactorSetup({ onDone }: { onDone: () => void }) {
  const [enrolment, setEnrolment] = useState<SecondFactorEnrolment | null>(null);
  const [image, setImage] = useState("");
  const [code, setCode] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  async function start() {
    setError("");
    setCode("");
    setBusy(true);
    try {
      const next = await api.post<SecondFactorEnrolment>("/platform/second-factor/enrolment");
      setImage(await QRCode.toDataURL(next.otpauthUri, { margin: 1, width: 192 }));
      setEnrolment(next);
    } catch (failure) {
      setError(explain(failure));
    } finally {
      setBusy(false);
    }
  }

  async function confirm(event: FormEvent) {
    event.preventDefault();
    setError("");
    setBusy(true);
    try {
      await api.post("/platform/second-factor/enrolment/confirm", { code });
      onDone();
    } catch (failure) {
      setError(explain(failure));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="space-y-4">
      {!enrolment ? (
        <>
          <p className="text-sm text-muted-foreground">
            Install an authenticator app on your phone, such as Google Authenticator, Microsoft Authenticator or
            Aegis, then continue. You will scan a code with it.
          </p>
          <FormError message={error} />
          <Button onClick={start} disabled={busy}>
            Show the code to scan
          </Button>
        </>
      ) : (
        <form onSubmit={confirm} className="space-y-4" noValidate>
          <ol className="list-decimal space-y-3 pl-5 text-sm">
            <li>
              <p>Scan this with your authenticator app.</p>
              {/* A data URL made in the browser, so there is nothing for next/image to optimise. */}
              {/* eslint-disable-next-line @next/next/no-img-element */}
              <img
                src={image}
                alt="Code for your authenticator app"
                width={192}
                height={192}
                className="mt-2 rounded-md bg-white p-1"
              />
              <p className="mt-2 text-muted-foreground">
                Or type this key into it:{" "}
                <code data-testid="second-factor-secret" className="font-mono tracking-wider">
                  {enrolment.secret.replace(/(.{4})/g, "$1 ").trim()}
                </code>
              </p>
            </li>
            <li>
              <p className="mb-2">Enter the six-digit code the app shows for ProductionOS.</p>
              <Field
                label="Six-digit code from the app"
                id="second-factor-code"
                inputMode="numeric"
                autoComplete="one-time-code"
                pattern="[0-9]{6}"
                maxLength={6}
                required
                value={code}
                onChange={(event) => setCode(event.target.value.replace(/\D/g, ""))}
              />
            </li>
          </ol>
          <FormError message={error} />
          <div className="flex flex-wrap gap-2">
            <Button type="submit" disabled={busy || code.length !== 6}>
              Confirm
            </Button>
            <Button type="button" variant="ghost" onClick={start} disabled={busy}>
              Start again with a new key
            </Button>
          </div>
        </form>
      )}
    </div>
  );
}

/** In an operator's own account settings. Having an authenticator is their choice; only a Super Admin can reset one. */
export function SecondFactorSettings() {
  const { data, error, refetch } = useQuery({
    queryKey: ["/platform/second-factor"],
    queryFn: () => api.get<SecondFactorState>("/platform/second-factor"),
  });
  return (
    <section className="space-y-4">
      <h2 className="text-base font-semibold text-[#1b2a55]">Two-factor authentication</h2>
      {!data ? (
        <FormError message={error ? explain(error) : ""} />
      ) : data.state === "ENROLLED" ? (
        <p className="text-sm text-muted-foreground">
          On. Signing in asks for a code from your authenticator app, as well as your password. If you lose your phone, a
          Super Admin can reset it.
        </p>
      ) : (
        <>
          <p className="text-sm text-muted-foreground">
            Off. This is optional, and recommended: once it is on, signing in asks for a code from an authenticator app as
            well as your password.
          </p>
          <SecondFactorSetup onDone={() => refetch()} />
        </>
      )}
    </section>
  );
}
