"use client";

import { useState, type FormEvent } from "react";
import { Field, FormError } from "@/components/forms/field";
import { Button } from "@/components/ui/button";
import { ApiError, hardNavigate, session } from "@/lib/api";

/**
 * The second step of signing in, for an account with an authenticator. The challenge from the first step is held in
 * a cookie.
 */
export function SecondFactorStep({ onBack }: { onBack: () => void }) {
  const [recovery, setRecovery] = useState(false);
  const [code, setCode] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  async function submit(event: FormEvent) {
    event.preventDefault();
    setError("");
    setBusy(true);
    try {
      await session.post("login/second-factor", { code });
      hardNavigate("/start");
    } catch (failure) {
      setError(failure instanceof ApiError ? failure.message : "Something went wrong. Please try again.");
      setBusy(false);
    }
  }

  return (
    <form onSubmit={submit} className="space-y-4" noValidate>
      <h1 className="text-lg font-medium">{recovery ? "Enter a recovery code" : "Enter your authenticator code"}</h1>
      <p className="text-sm text-muted-foreground">
        {recovery
          ? "Enter one of the codes you saved when you turned on two-factor authentication. Each works once."
          : "Open your authenticator app and enter the six-digit code it shows for ProductionOS."}
      </p>
      <FormError message={error} />
      {recovery ? (
        <Field
          key="recovery"
          label="Recovery code"
          id="recovery-code"
          autoComplete="off"
          autoCapitalize="characters"
          spellCheck={false}
          autoFocus
          value={code}
          onChange={(event) => setCode(event.target.value.trim())}
        />
      ) : (
        <Field
          key="code"
          label="Six-digit code"
          id="code"
          inputMode="numeric"
          autoComplete="one-time-code"
          pattern="[0-9]{6}"
          maxLength={6}
          autoFocus
          required
          value={code}
          onChange={(event) => setCode(event.target.value.replace(/\D/g, ""))}
        />
      )}
      <Button type="submit" className="w-full" disabled={busy || (recovery ? code.length < 16 : code.length !== 6)}>
        {busy ? "Signing in…" : "Continue"}
      </Button>
      <p className="flex flex-wrap justify-between gap-2 text-sm">
        <button
          type="button"
          className="underline"
          onClick={() => {
            setRecovery(!recovery);
            setCode("");
            setError("");
          }}
        >
          {recovery ? "Use your authenticator app" : "Lost your phone? Use a recovery code"}
        </button>
        <button type="button" className="underline" onClick={onBack}>
          Back to sign in
        </button>
      </p>
      {recovery && (
        <p className="text-sm text-muted-foreground">
          No codes left? Ask your organisation&apos;s administrator to reset it, or contact support.
        </p>
      )}
    </form>
  );
}
