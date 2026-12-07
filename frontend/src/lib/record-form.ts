import { isValidGstin } from "@/lib/gstin";
import { z } from "zod";

export interface FieldOption {
  value: string;
  label: string;
}

export const GSTIN_MESSAGE = "Not a valid GSTIN: check the 15 characters, the last is a check character";

export interface FieldDef {
  name: string;
  label: string;
  type?: "text" | "textarea" | "email" | "date" | "time" | "decimal" | "select" | "checkbox";
  required?: boolean;
  /** A decimal field that takes no fraction. */
  whole?: boolean;
  options?: FieldOption[];
  /**
   * A choice of the units one item can be entered in, besides its own. The item is fixed, or is the one chosen in the
   * select named `from`, whose value `itemOf` turns into the item's id.
   * Until one is chosen, the field's `options` are offered, if it has any.
   */
  itemUnits?: { itemId?: string; from?: string; itemOf?: (value: string) => string | undefined };
  /** Where a new option can be added from the form. The list must be cached under this same path. */
  addPath?: string;
  /**
   * A dropdown of India's states, or of the cities of the state chosen in the form's "state" field, with Other for a
   * city the list lacks.
   */
  suggest?: "state" | "city";
}

/** Matches NUMERIC(18,6), so that the database never has to round a value. */
export const DECIMAL_PATTERN = /^\d{1,12}(\.\d{1,6})?$/;

/** Says what is wrong with a value DECIMAL_PATTERN refuses, rather than one message for every case. */
export function decimalProblem(value: string): string {
  const number = Number(value);
  if (value === "" || Number.isNaN(number)) return "Enter a number";
  if (number < 0) return "Cannot be negative";
  if (/\.\d{7,}$/.test(value)) return "Use at most 6 decimal places";
  if (Math.abs(number) >= 1e12) return "Enter a smaller number";
  return "Enter a number";
}

/** A decimal field's check, with a message that fits the mistake. */
export function decimalCheck(value: string, ctx: z.RefinementCtx) {
  if (value !== "" && !DECIMAL_PATTERN.test(value)) ctx.addIssue({ code: "custom", message: decimalProblem(value) });
}

function fieldSchema(field: FieldDef): z.ZodType {
  if (field.type === "checkbox") return z.boolean();
  let text = z.string().trim();
  if (field.required) text = text.min(1, `${field.label} is required`);
  if (field.type === "decimal") {
    return field.whole
      ? text.superRefine((value, ctx) => {
          if (DECIMAL_PATTERN.test(value) && !/^\d+$/.test(value)) {
            ctx.addIssue({ code: "custom", message: "Enter a whole number" });
          } else decimalCheck(value, ctx);
        })
      : text.superRefine(decimalCheck);
  }
  if (field.name === "gstin") {
    return text
      .toUpperCase()
      .refine((value) => value === "" || isValidGstin(value), GSTIN_MESSAGE);
  }
  if (field.type === "email") {
    return text.refine((value) => value === "" || z.email().safeParse(value).success, "Enter a valid email");
  }
  return text;
}

/**
 * A field added after the form opened, such as another line's unit, has no value until it is set: it counts as blank,
 * like an empty input, rather than failing out of sight.
 */
function unset(field: FieldDef, value: unknown) {
  if (value !== undefined && value !== null) return value;
  return field.type === "checkbox" ? false : "";
}

export function recordSchema(fields: FieldDef[]) {
  return z.object(
    Object.fromEntries(fields.map((field) => [field.name, z.preprocess((value) => unset(field, value), fieldSchema(field))])),
  );
}

/** Blank inputs mean "no value" to the API. */
export function toPayload(values: Record<string, unknown>): Record<string, unknown> {
  return Object.fromEntries(
    Object.entries(values).map(([key, value]) => [key, value === "" ? null : value]),
  );
}

/** Values for a form, where the API's nulls become blank inputs. */
export function toFormValues(fields: FieldDef[], record: Record<string, unknown> = {}) {
  return Object.fromEntries(
    fields.map((field) => {
      const value = record[field.name];
      if (value === null || value === undefined) return [field.name, field.type === "checkbox" ? false : ""];
      // 85, not the 85.000 it is stored as.
      if (field.type === "decimal" && typeof value === "string") return [field.name, formatQuantity(value)];
      // A number from the server, such as a shelf life of 730 days, is edited as text like any other field.
      return [field.name, typeof value === "number" && field.type !== "checkbox" ? String(value) : value];
    }),
  );
}

/** "250.000000" reads as "250". */
/** A quantity with its unit, such as "100.5 M", or the number alone when there is none. */
export function formatQuantityIn(value: string | null, unit: string | null): string {
  const number = formatQuantity(value);
  return unit ? `${number} ${unit}` : number;
}

/** A quantity with its unit and, when it was typed in another, how: "250 PCS (5 CTN)". */
export function formatEntered(value: string | null, unit: string | null, entered?: string | null): string {
  return formatQuantityIn(value, unit) + (entered ? ` (${entered})` : "");
}

/** A record to edit with its quantity as it was typed: 4 CTN rather than the 20 PCS it comes to. */
export function asTyped<T extends { quantity: string; enteredQuantity?: string | null; enteredUomId?: string | null }>(
  record: T,
) {
  return {
    ...record,
    quantity: formatQuantity(record.enteredUomId ? (record.enteredQuantity ?? null) : record.quantity),
    uomId: record.enteredUomId ?? "",
  };
}

export function formatQuantity(value: string | null): string {
  if (value === null) return "";
  return value.includes(".") ? value.replace(/\.?0+$/, "") : value;
}
