import { isValidGstin } from "@/lib/gstin";
import { GSTIN_MESSAGE } from "@/lib/record-form";
import { z } from "zod";
import { DECIMAL_PATTERN, decimalCheck } from "@/lib/record-form";

const password = z
  .string()
  .min(10, "Use at least 10 characters")
  .max(128, "Use at most 128 characters");

export const loginSchema = z.object({
  email: z.email("Enter a valid email"),
  password: z.string().min(1, "Enter your password"),
});

export const registerSchema = z.object({
  fullName: z.string().trim().min(1, "Enter your name").max(200),
  email: z.email("Enter a valid email"),
  password,
  organizationName: z.string().trim().min(1, "Enter your organisation's name").max(200),
});

export const organizationSchema = z.object({
  name: z.string().trim().min(1, "Enter a name").max(200),
  legalName: z.string().trim().max(200),
  gstin: z
    .string()
    .trim()
    .toUpperCase()
    .refine((value) => value === "" || isValidGstin(value), GSTIN_MESSAGE),
  industry: z.string().trim().max(100),
  address: z.string().trim().max(1000),
  contactPhone: z
    .string()
    .trim()
    .regex(/^$|^\+?[0-9 ()-]{6,20}$/, "Enter a phone number"),
  timezone: z.string().trim().min(1, "Enter a time zone").max(64),
  currency: z.string().trim().toUpperCase().length(3, "Use a 3 letter code"),
  // The place of supply on invoices when there is no GSTIN.
  stateCode: z.string().optional(),
});

export const changePasswordSchema = z.object({
  currentPassword: z.string().min(1, "Enter your current password"),
  newPassword: password,
});

export const inviteSchema = z.object({
  email: z.email("Enter a valid email"),
});

export const forgotPasswordSchema = z.object({
  email: z.email("Enter a valid email"),
});

export const resetPasswordSchema = z.object({
  newPassword: password,
});

export const acceptNewAccountSchema = z.object({
  fullName: z.string().trim().min(1, "Enter your name").max(200),
  password,
});

export const acceptExistingAccountSchema = z.object({
  fullName: z.string(),
  password: z.string().min(1, "Enter your password"),
});

export const roleSchema = z.object({
  name: z.string().trim().min(1, "Enter a name").max(100),
  description: z.string().trim().max(500),
});

export type LoginValues = z.infer<typeof loginSchema>;
export type RegisterValues = z.infer<typeof registerSchema>;
export type OrganizationValues = z.infer<typeof organizationSchema>;
export type ChangePasswordValues = z.infer<typeof changePasswordSchema>;
export type InviteValues = z.infer<typeof inviteSchema>;
export type ForgotPasswordValues = z.infer<typeof forgotPasswordSchema>;
export type ResetPasswordValues = z.infer<typeof resetPasswordSchema>;
export type AcceptInvitationValues = z.infer<typeof acceptNewAccountSchema>;
export type RoleValues = z.infer<typeof roleSchema>;

const decimal = z
  .string()
  .trim()
  .superRefine((value, ctx) => (value === "" ? ctx.addIssue({ code: "custom", message: "Enter a number" }) : decimalCheck(value, ctx)));
const positiveDecimal = decimal.refine((value) => Number(value) > 0, "Must be above zero");

export const purchaseOrderSchema = z.object({
  supplierId: z.string().min(1, "Choose a supplier"),
  facilityId: z.string().min(1, "Choose a facility"),
  orderDate: z.string().min(1, "Order date is required"),
  expectedDate: z.string(),
  items: z
    .array(
      z.object({
        materialId: z.string().min(1, "Choose a material"),
        quantity: positiveDecimal,
        unitPrice: decimal.or(z.literal("")),
        /** Empty for the material's own unit. */
        uomId: z.string(),
      }),
    )
    .min(1),
});
export type PurchaseOrderValues = z.infer<typeof purchaseOrderSchema>;

export const receiptSchema = z.object({
  receivedOn: z.string().min(1, "Date is required"),
  deliveryNote: z.string().trim().max(100),
  items: z
    .array(
      z.object({
        purchaseOrderItemId: z.string().min(1),
        supplierBatch: z.string().trim().min(1, "Enter the supplier's batch"),
        quantity: positiveDecimal,
        expiryDate: z.string(),
        /** Empty for the material's own unit. */
        uomId: z.string(),
      }),
    )
    .min(1),
});
export type ReceiptValues = z.infer<typeof receiptSchema>;

const optionalDecimal = decimal.or(z.literal(""));
const signedDecimal = z
  .string()
  .trim()
  .refine((value) => value === "" || DECIMAL_PATTERN.test(value.replace(/^-/, "")), "Enter a valid number");
const wholeNumber = z.string().trim().regex(/^\d{1,3}$/, "Enter a whole number");

export const templateDraftSchema = z.object({
  changeNote: z.string().trim().max(1000),
  samplingType: z.enum(["FIXED", "PERCENTAGE", "FULL", "AQL"]),
  sampleSize: wholeNumber,
  samplePercent: optionalDecimal,
  aql: z.string(),
  inspectionLevel: z.enum(["I", "II", "III", "S1", "S2", "S3", "S4"]),
  doubleSampling: z.boolean(),
  acceptanceNumber: wholeNumber,
  parameters: z.array(
    z.object({
      code: z.string().trim().min(1, "Enter a code").max(50),
      name: z.string().trim().min(1, "Enter a name").max(200),
      dataType: z.enum(["NUMERIC", "TEXT", "BOOLEAN", "DATE"]),
      uomId: z.string(),
      minValue: signedDecimal,
      maxValue: signedDecimal,
      nominalValue: signedDecimal,
      tolerance: optionalDecimal,
      expectedText: z.string().trim().max(500),
      criticality: z.enum(["CRITICAL", "MAJOR", "MINOR"]),
      mandatory: z.boolean(),
      perSample: z.boolean(),
      evidenceRequired: z.boolean(),
      inspectionMethod: z.string().trim().max(200),
    }),
  ),
});
export type TemplateDraftValues = z.infer<typeof templateDraftSchema>;
