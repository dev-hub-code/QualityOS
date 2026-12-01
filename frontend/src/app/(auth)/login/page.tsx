"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import Link from "next/link";
import { useState } from "react";
import { useForm } from "react-hook-form";
import { SecondFactorStep } from "@/components/auth/second-factor-step";
import { VerificationPending } from "@/components/auth/verification-pending";
import { applyServerErrors } from "@/components/forms/apply-server-errors";
import { Field, FormError } from "@/components/forms/field";
import { Button } from "@/components/ui/button";
import { hardNavigate, session } from "@/lib/api";
import { loginSchema, type LoginValues } from "@/lib/schemas";

export default function LoginPage() {
  const [formError, setFormError] = useState("");
  const [pendingEmail, setPendingEmail] = useState("");
  const [secondFactor, setSecondFactor] = useState(false);
  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm<LoginValues>({ resolver: zodResolver(loginSchema) });

  async function onSubmit(values: LoginValues) {
    setFormError("");
    try {
      const result = await session.post("login", values);
      if (result?.verificationRequired) {
        setPendingEmail(values.email);
      } else if (result?.secondFactorRequired) {
        setSecondFactor(true);
      } else {
        hardNavigate("/start");
      }
    } catch (error) {
      setFormError(applyServerErrors(error, setError));
    }
  }

  if (pendingEmail) {
    return <VerificationPending email={pendingEmail} />;
  }
  if (secondFactor) {
    return <SecondFactorStep onBack={() => setSecondFactor(false)} />;
  }

  return (
    <form
      // A message from the last attempt goes, even when this one stops in the browser.
      onSubmit={(event) => {
        setFormError("");
        return handleSubmit(onSubmit)(event);
      }} className="space-y-4" noValidate>
      <h1 className="text-lg font-medium">Sign in</h1>
      <FormError message={formError} />
      <Field label="Email" id="email" type="email" autoComplete="email" error={errors.email} {...register("email")} />
      <Field
        label="Password"
        id="password"
        type="password"
        autoComplete="current-password"
        error={errors.password}
        {...register("password")}
      />
      <Button type="submit" className="w-full" disabled={isSubmitting}>
        {isSubmitting ? "Signing in…" : "Sign in"}
      </Button>
      <p className="text-sm">
        <Link href="/forgot-password" className="underline">
          Forgot your password?
        </Link>
      </p>
      <p className="text-sm text-muted-foreground">
        New to ProductionOS?{" "}
        <Link href="/register" className="text-primary underline underline-offset-4">
          Create an organisation
        </Link>
      </p>
    </form>
  );
}
