"use client";

import { useQuery } from "@tanstack/react-query";
import QRCode from "qrcode";
import { useState, type FormEvent } from "react";
import { Field, FormError } from "@/components/forms/field";
import { Button, buttonVariants } from "@/components/ui/button";
import { api, ApiError } from "@/lib/api";
import type { RecoveryCodes, SecondFactorEnrolment, SecondFactorState } from "@/lib/types";

function explain(failure: unknown) {
  return failure instanceof ApiError ? failure.message : "Something went wrong. Please try again.";
}

/** Shown once: the server keeps only hashes of them. */
function RecoveryCodeList({ codes, onDone }: { codes: string[]; onDone: () => void }) {
  const text = codes.join("\n");
  const [copied, setCopied] = useState(false);
  return (
    <div className="space-y-4">
      <p className="text-sm">
        <strong>Save these recovery codes now.</strong> Each signs you in once if you lose your phone. You cannot see them
        again.
      </p>
      <ul
        aria-label="Recovery codes"
        className="grid gap-1 rounded-md bg-muted p-3 font-mono text-sm tracking-wide sm:grid-cols-2"
      >
        {codes.map((code) => (
          <li key={code}>{code}</li>
        ))}
      </ul>
      <div className="flex flex-wrap gap-2">
        <Button
          variant="outline"
          onClick={() => navigator.clipboard.writeText(text).then(() => setCopied(true), () => setCopied(false))}
        >
          {copied ? "Copied" : "Copy"}
        </Button>
        <a
          className={buttonVariants({ variant: "outline" })}
          href={`data:text/plain;charset=utf-8,${encodeURIComponent(`ProductionOS recovery codes\n\n${text}\n`)}`}
          download="productionos-recovery-codes.txt"
        >
          Download
        </a>
        <Button onClick={onDone}>I have saved them</Button>
      </div>
    </div>
  );
}

/** The password and a code, for what weakens the account. */
function ProofForm({
  submitLabel,
  danger,
  onSubmit,
  onCancel,
}: {
  submitLabel: string;
  danger?: boolean;
  onSubmit: (proof: { password: string; code: string }) => Promise<void>;
  onCancel: () => void;
}) {
  const [password, setPassword] = useState("");
  const [code, setCode] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  async function submit(event: FormEvent) {
    event.preventDefault();
    setError("");
    setBusy(true);
    try {
      await onSubmit({ password, code });
    } catch (failure) {
      setError(explain(failure));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={submit} className="space-y-4" noValidate>
      <FormError message={error} />
      <Field
        label="Your password"
        id="proof-password"
        type="password"
        autoComplete="current-password"
        value={password}
        onChange={(event) => setPassword(event.target.value)}
      />
      <Field
        label="Code from the app, or a recovery code"
        id="proof-code"
        autoComplete="one-time-code"
        value={code}
        onChange={(event) => setCode(event.target.value.trim())}
      />
      <div className="flex flex-wrap gap-2">
        <Button type="submit" variant={danger ? "destructive" : "default"} disabled={busy || !password || code.length < 6}>
          {submitLabel}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          Cancel
        </Button>
      </div>
    </form>
  );
}

/** Optional. Nothing changes until the authenticator app has confirmed a code. */
function SecondFactorSetup({ onDone }: { onDone: (recoveryCodes: string[]) => void }) {
  const [enrolment, setEnrolment] = useState<SecondFactorEnrolment | null>(null);
  const [image, setImage] = useState("");
  const [password, setPassword] = useState("");
  const [code, setCode] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  async function start() {
    setError("");
    setCode("");
    setBusy(true);
    try {
      const next = await api.post<SecondFactorEnrolment>("/auth/second-factor/enrolment", { password });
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
      onDone((await api.post<RecoveryCodes>("/auth/second-factor/enrolment/confirm", { code })).codes);
    } catch (failure) {
      setError(explain(failure));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="space-y-4">
      {!enrolment ? (
        <form
          className="space-y-4"
          noValidate
          onSubmit={(event) => {
            event.preventDefault();
            void start();
          }}
        >
          <p className="text-sm text-muted-foreground">
            Install an authenticator app on your phone, such as Google Authenticator, Microsoft Authenticator or
            Aegis, then continue. You will scan a code with it.
          </p>
          <FormError message={error} />
          <Field
            label="Your password"
            id="second-factor-password"
            type="password"
            autoComplete="current-password"
            value={password}
            onChange={(event) => setPassword(event.target.value)}
          />
          <Button type="submit" disabled={busy || !password}>
            Show the code to scan
          </Button>
        </form>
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

/** In a person's own account settings. Having an authenticator is their choice. */
export function SecondFactorSettings() {
  const [codes, setCodes] = useState<string[] | null>(null);
  const [action, setAction] = useState<"replace" | "disable" | null>(null);
  const { data, error, refetch } = useQuery({
    queryKey: ["/auth/second-factor"],
    queryFn: () => api.get<SecondFactorState>("/auth/second-factor"),
  });

  async function act(proof: { password: string; code: string }) {
    if (action === "replace") {
      setCodes((await api.post<RecoveryCodes>("/auth/second-factor/recovery-codes", proof)).codes);
    } else {
      await api.post("/auth/second-factor/disable", proof);
    }
    setAction(null);
    await refetch();
  }

  return (
    <section className="space-y-4">
      <h2 className="text-base font-semibold text-[#1b2a55]">Two-factor authentication</h2>
      {codes ? (
        <RecoveryCodeList codes={codes} onDone={() => setCodes(null)} />
      ) : !data ? (
        <FormError message={error ? explain(error) : ""} />
      ) : data.state === "ENROLLED" ? (
        <>
          <p className="text-sm text-muted-foreground">
            On. Signing in asks for a code from your authenticator app, as well as your password.
          </p>
          <p className={data.recoveryCodesLeft < 3 ? "text-sm text-destructive" : "text-sm text-muted-foreground"}>
            {data.recoveryCodesLeft === 1
              ? "1 recovery code left."
              : `${data.recoveryCodesLeft} recovery codes left.`}
          </p>
          {action ? (
            <ProofForm
              key={action}
              submitLabel={action === "replace" ? "Make new codes" : "Turn off"}
              danger={action === "disable"}
              onSubmit={act}
              onCancel={() => setAction(null)}
            />
          ) : (
            <div className="flex flex-wrap gap-2">
              <Button variant="outline" onClick={() => setAction("replace")}>
                New recovery codes
              </Button>
              <Button variant="outline" onClick={() => setAction("disable")}>
                Turn off two-factor authentication
              </Button>
            </div>
          )}
        </>
      ) : (
        <>
          <p className="text-sm text-muted-foreground">
            Off. This is optional, and recommended: once it is on, signing in asks for a code from an authenticator app as
            well as your password.
          </p>
          <SecondFactorSetup
            onDone={(recoveryCodes) => {
              setCodes(recoveryCodes);
              void refetch();
            }}
          />
        </>
      )}
    </section>
  );
}
