export interface OrganizationSummary {
  id: string;
  name: string;
}

export interface PaymentGateway {
  available: boolean;
  mode: "sandbox" | "production" | null;
  /** Money was taken that no invoice could use: nothing more is to be paid until it is dealt with. */
  paymentInReview: boolean;
}

/** What Razorpay's checkout needs. The key id is public; the secret stays on the server. */
export interface Checkout {
  /** Ours, to ask the server about afterwards. */
  orderId: string;
  gatewayOrderId: string;
  keyId: string;
  /** In paise. */
  amount: number;
  currency: string;
  name: string;
  description: string;
  customerName: string;
  customerEmail: string;
  mode: "sandbox" | "production";
}

export interface OrderConfirmation {
  status: "CREATING" | "ACTIVE" | "PAID" | "NEEDS_REVIEW" | "ABANDONED";
}

export interface Me {
  user: { id: string; email: string; fullName: string; emailVerified: boolean };
  tenantId: string;
  onboarded: boolean;
  hasSubscription: boolean;
  permissions: string[];
  organizations: OrganizationSummary[];
  /** Set in a support session, in an organisation the user does not belong to. */
  support: {
    organizationName: string;
    expiresAt: string;
    allowChanges: boolean;
  } | null;
}

export interface Organization {
  id: string;
  name: string;
  legalName: string | null;
  gstin: string | null;
  industry: string | null;
  countryCode: string;
  timezone: string;
  currency: string;
  locale: string;
  address: string | null;
  contactPhone: string | null;
  stateCode: string | null;
  onboarded: boolean;
  version: number;
}

/** The least severe NCR a rule covers: MINOR covers every NCR, NEVER none. */
export type SeverityThreshold = "CRITICAL" | "MAJOR" | "MINOR" | "NEVER";

/** The organisation's working rules. `version` is null until they are first saved. */
export interface OrganizationSettings {
  singlePersonReview: boolean;
  /** On, and the organisation has one active member, so it applies now. */
  selfReviewInEffect: boolean;
  activeMembers: number;
  capaRequiredFrom: SeverityThreshold;
  effectivenessRequiredFrom: SeverityThreshold;
  /** A CAPA action needs a file attached before it can be completed. */
  actionEvidenceRequired: boolean;
  /** Days late before a CAPA or action is escalated to CAPA approvers; 0 never. */
  capaEscalationDays: number;
  version: number | null;
}

export interface Role {
  id: string;
  code: string;
  name: string;
  description: string | null;
  system: boolean;
  permissions: string[];
}

export interface Permission {
  code: string;
  module: string;
  description: string;
}

export interface Member {
  membershipId: string;
  userId: string;
  email: string;
  fullName: string;
  status: "ACTIVE" | "INACTIVE";
  roles: { id: string; code: string; name: string }[];
  facilityIds: string[];
  /** Whether they have two-factor authentication on. */
  secondFactor: boolean;
}

export interface Attachment {
  id: string;
  fileName: string;
  contentType: string;
  sizeBytes: number;
  category: string | null;
  uploadedAt: string;
}

export interface Facility {
  id: string;
  code: string;
  name: string;
  address: string | null;
  city: string | null;
  state: string | null;
  postalCode: string | null;
  gstin: string | null;
  version: number;
}

export interface FacilityUnit {
  id: string;
  code: string;
  name: string;
}

export interface Shift {
  id: string;
  name: string;
  startsAt: string;
  endsAt: string;
  breakMinutes: number;
  /** Monday is 1, Tuesday 2, Wednesday 4 … Sunday 64. */
  daysOfWeek: number;
}

export interface FacilityDetail {
  facility: Facility;
  departments: FacilityUnit[];
  productionLines: FacilityUnit[];
  shifts: Shift[];
  /** From the start of this year on. */
  holidays: Holiday[];
  /** The days of the week it never works, as for a shift's days; 0 for none. */
  weeklyOffDays: number;
  /** A day (Monday 1 … Sunday 7) off only in some weeks of each month; null for none. */
  alternateOffDay: number | null;
  /** Which of that day's occurrences in a month are off: 1st 1, 2nd 2, 3rd 4, 4th 8, 5th 16. */
  alternateOffWeeks: number;
  /** Its state's holidays and All India's, from the start of this year to the end of the next. */
  stateHolidays: InheritedHoliday[];
}

/** A holiday kept for a state, or for all of India. {@code region} is the state's GST code, or ALL. */
export interface StateHoliday {
  id: string;
  region: string;
  regionName: string;
  date: string;
  name: string;
}

/** A state or All India holiday as one facility takes it; {@code working} when it works all the same. */
export interface InheritedHoliday extends StateHoliday {
  working: boolean;
}

/** A facility's regular days off, as the holiday calendar shows them. */
export interface CalendarFacility {
  id: string;
  code: string;
  name: string;
  weeklyOffDays: number;
  alternateOffDay: number | null;
  alternateOffWeeks: number;
}

/** A day one facility is closed: a named holiday, or a day of its weekly or alternate days off. */
export interface CalendarHoliday {
  date: string;
  name: string;
  /** HOLIDAY is the facility's own; STATE_HOLIDAY its state's or All India's. */
  kind: "HOLIDAY" | "STATE_HOLIDAY" | "WEEKLY_OFF" | "ALTERNATE_OFF";
  facilityId: string;
  facilityCode: string;
  facilityName: string;
}

/** Upcoming days off at the facilities the member can open. Both days included. */
export interface HolidayCalendar {
  from: string;
  to: string;
  facilities: CalendarFacility[];
  holidays: CalendarHoliday[];
}

/** A day the facility does not work, whatever its shifts say. */
export interface Holiday {
  id: string;
  date: string;
  name: string;
}

export interface Supplier {
  id: string;
  code: string;
  name: string;
  legalName: string | null;
  gstin: string | null;
  categoryId: string | null;
  email: string | null;
  phone: string | null;
  address: string | null;
  city: string | null;
  state: string | null;
  postalCode: string | null;
  status: string;
  statusNote: string | null;
  /** Who sent it for approval; null for suppliers submitted before this was recorded. */
  submittedBy: string | null;
  version: number;
}

export interface SupplierContact {
  id: string;
  name: string;
  designation: string | null;
  email: string | null;
  phone: string | null;
  primary: boolean;
}

export interface SupplierDetail {
  supplier: Supplier;
  contacts: SupplierContact[];
}

export interface Category {
  id: string;
  name: string;
}

export interface Unit {
  id: string;
  code: string;
  name: string;
  dimension: string;
  /** How many of the dimension's base unit one of this holds. Null when it converts only to itself. */
  toBase: string | null;
  system: boolean;
}

export interface Specification {
  id: string;
  name: string;
  nominalValue: string | null;
  minValue: string | null;
  maxValue: string | null;
  textValue: string | null;
  uomId: string | null;
  notes: string | null;
}

export interface Material {
  id: string;
  code: string;
  name: string;
  description: string | null;
  grade: string | null;
  categoryId: string | null;
  uomId: string;
  inspectionRequired: boolean;
  /** Days a lot keeps from receipt, or null when lots do not expire. */
  shelfLifeDays: number | null;
  version: number;
}

export interface MaterialDetail {
  material: Material;
  specifications: Specification[];
}

export interface Product {
  id: string;
  code: string;
  name: string;
  description: string | null;
  productType: string;
  categoryId: string | null;
  uomId: string;
  currentRevision: string;
  version: number;
  shelfLifeDays: number | null;
  expiresWithContents: boolean;
  serialTracking: "ORGANISATION" | "ALWAYS" | "NEVER";
  yieldMinPercent: string | null;
  yieldMaxPercent: string | null;
}

export interface ProductRevision {
  id: string;
  revision: string;
  changeNote: string | null;
  effectiveFrom: string;
}

export interface BillOfMaterialLine {
  id: string;
  materialId: string;
  materialCode: string;
  materialName: string;
  quantityPerUnit: string;
  uomId: string;
}

export interface ProductDetail {
  product: Product;
  revisions: ProductRevision[];
  specifications: Specification[];
  materials: BillOfMaterialLine[];
}

export interface PurchaseOrderSummary {
  id: string;
  poNumber: string;
  supplierName: string;
  status: string;
  orderDate: string;
  expectedDate: string | null;
}

export interface PurchaseOrderItem {
  id: string;
  lineNumber: number;
  materialId: string;
  materialCode: string;
  materialName: string;
  uomId: string;
  orderedQuantity: string;
  receivedQuantity: string;
  /** Per the unit ordered in: enteredUomId when there is one, otherwise uomId. */
  unitPrice: string | null;
  /** What was ordered when in another unit than the material's, such as 4 DRUM; orderedQuantity is then 800 KG. */
  enteredQuantity: string | null;
  enteredUomId: string | null;
}

export interface PurchaseOrder {
  id: string;
  poNumber: string;
  supplierId: string;
  supplierName: string;
  facilityId: string;
  status: string;
  orderDate: string;
  expectedDate: string | null;
  notes: string | null;
  items: PurchaseOrderItem[];
  version: number;
}

export interface ReceiptSummary {
  id: string;
  grnNumber: string;
  purchaseOrderId: string;
  supplierName: string;
  receivedOn: string;
  status: string;
}

export interface ReceiptItem {
  id: string;
  materialCode: string;
  materialName: string;
  supplierBatch: string;
  internalBatch: string;
  quantity: string;
  uomId: string;
  inspectionStatus: string;
  /** The lot's last day of use, or null when it does not expire. */
  expiryDate: string | null;
  /** As counted, such as 2 DRUM, when not in the material's own unit; quantity is then 400 KG. */
  enteredQuantity: string | null;
  enteredUomId: string | null;
}

export interface Receipt {
  id: string;
  grnNumber: string;
  purchaseOrderId: string;
  supplierName: string;
  receivedOn: string;
  deliveryNote: string | null;
  notes: string | null;
  status: string;
  voidReason: string | null;
  items: ReceiptItem[];
}

export interface ParameterSpec {
  code: string;
  name: string;
  description: string | null;
  dataType: "NUMERIC" | "TEXT" | "BOOLEAN" | "DATE";
  uomId: string | null;
  nominalValue: string | null;
  minValue: string | null;
  maxValue: string | null;
  tolerance: string | null;
  expectedText: string | null;
  criticality: "CRITICAL" | "MAJOR" | "MINOR";
  mandatory: boolean;
  perSample: boolean;
  evidenceRequired: boolean;
  inspectionMethod: string | null;
  remarks: string | null;
}

export interface TemplateSummary {
  id: string;
  code: string;
  name: string;
  inspectionType: string;
  materialId: string | null;
  productId: string | null;
  /** The material's or product's code and name, or null for a general template. */
  appliesTo: string | null;
  publishedVersion: number | null;
  hasDraft: boolean;
}

/** The published templates an inspection can use, and the one already chosen when only one fits. */
export interface ApplicableTemplates {
  templates: TemplateSummary[];
  suggestedId: string | null;
}

export interface TemplateVersion {
  id: string;
  versionNumber: number;
  status: string;
  changeNote: string | null;
  samplingType: "FIXED" | "PERCENTAGE" | "FULL" | "AQL";
  sampleSize: number | null;
  samplePercent: string | null;
  acceptanceNumber: number;
  /** For AQL sampling, the AQL in percent, such as "2.500". */
  aql: string | null;
  inspectionLevel: "I" | "II" | "III" | "S1" | "S2" | "S3" | "S4" | null;
  /** For AQL sampling: a second sample when the first is inconclusive, where the standard has a double plan. */
  doubleSampling: boolean;
  effectiveFrom: string | null;
  effectiveTo: string | null;
  parameters: ParameterSpec[];
}

export interface TemplateDetail {
  template: TemplateSummary;
  versions: TemplateVersion[];
}

export interface ReceivedBatch {
  itemId: string;
  grnNumber: string;
  receivedOn: string;
  supplierName: string;
  materialId: string;
  materialCode: string;
  materialName: string;
  supplierBatch: string;
  internalBatch: string;
  quantity: string;
}

export interface InspectionSummary {
  id: string;
  inspectionNumber: string;
  inspectionType: string;
  supplierName: string | null;
  materialCode: string;
  materialName: string;
  batchNumber: string;
  status: string;
  evaluatedResult: string | null;
  finalResult: string | null;
  disposition: string | null;
}

export interface InspectionResult {
  parameterCode: string;
  sampleNumber: number;
  valueNumeric: string | null;
  valueText: string | null;
  valueBoolean: boolean | null;
  valueDate: string | null;
  evaluation: string;
  remarks: string | null;
  /** The instrument that took the measurement, when the inspector said which. */
  instrumentId: string | null;
  /** When it was measured, which for a result recorded offline is before it was sent. */
  measuredAt: string;
}

export interface InspectionDecision {
  decision: string;
  note: string | null;
  decidedBy: string;
  decidedAt: string;
}

export interface Inspection {
  id: string;
  inspectionNumber: string;
  /** Set when a production batch, or returned goods of one, were inspected. */
  productionBatchId?: string | null;
  inspectionType: string;
  supplierName: string | null;
  materialCode: string;
  materialName: string;
  batchNumber: string;
  quantity: string;
  /** The unit of quantity: the lot's material's, or the batch's product's. */
  uomId: string;
  /** The lot as received when counted in another unit, such as 2 REEL for 8000 PCS; else null. */
  enteredQuantity: string | null;
  enteredUomId: string | null;
  sampleSize: number;
  /** Under double sampling: the first sample was inconclusive, and the sample size now counts both. */
  secondSampleDrawn: boolean;
  status: string;
  evaluatedResult: string | null;
  finalResult: string | null;
  disposition: string | null;
  submittedAt: string | null;
  approvedAt: string | null;
  specification: {
    templateCode: string;
    templateName: string;
    versionNumber: number;
    samplingType: string;
    acceptanceNumber: number;
    parameters: ParameterSpec[];
    /** The rest only under AQL sampling, and absent from inspections started before switching existed. */
    rejectionNumber: number | null;
    severity: "NORMAL" | "TIGHTENED" | "REDUCED" | null;
    codeLetter: string | null;
    aql: string | null;
    inspectionLevel: string | null;
    /** Under double sampling, the second sample; its numbers count both samples together. */
    secondSample?: {
      sampleSize: number;
      acceptanceNumber: number;
      rejectionNumber: number;
    } | null;
  };
  results: InspectionResult[];
  instruments: UsedInstrument[];
  /** The earlier inspection this one checks again, after a failed calibration. */
  reinspectionOf: InspectionLink | null;
  /** The latest inspection checking this one's goods again. */
  reinspectedBy: InspectionLink | null;
  decisions: InspectionDecision[];
}

export interface Invitation {
  id: string;
  email: string;
  expiresAt: string;
  expired: boolean;
}

export interface InvitationPreview {
  organizationName: string;
  email: string;
  existingAccount: boolean;
}

export interface AppNotification {
  id: string;
  type: string;
  title: string;
  body: string;
  link: string | null;
  createdAt: string;
  read: boolean;
}

export interface NotificationPreference {
  type: string;
  emailEnabled: boolean;
}

export interface Assignee {
  id: string;
  fullName: string;
}

export interface DefectCategory {
  id: string;
  code: string;
  name: string;
}

export interface NcrSummary {
  id: string;
  ncrNumber: string;
  title: string;
  status: string;
  severity: string;
  source: string;
  supplierName: string | null;
  materialName: string | null;
  batchNumber: string | null;
  assigneeName: string | null;
  createdAt: string;
}

export interface StatusChange {
  fromStatus: string | null;
  toStatus: string;
  note: string | null;
  actorName: string;
  at: string;
}

/** Where a process incident can be said to have happened. A machine carries its work centre. */
export interface NcrPlaceOption {
  id: string;
  label: string;
  facilityId: string;
  workCenterId: string | null;
}

export interface NcrPlaces {
  lines: NcrPlaceOption[];
  workCenters: NcrPlaceOption[];
  machines: NcrPlaceOption[];
}

export interface Ncr extends NcrSummary {
  /** A process incident's line, work centre and machine, as one label. */
  place: string | null;
  description: string;
  inspectionId: string | null;
  auditId: string | null;
  /** Set when a failed calibration raised the NCR. */
  instrumentId: string | null;
  /** Set when a shop-floor report raised the NCR. */
  workOrderId: string | null;
  /** Set when a customer return, recorded as a quality complaint, raised the NCR. */
  dispatchReversalId: string | null;
  dispatchId: string | null;
  defectCategoryId: string | null;
  defectCategoryName: string | null;
  rejectedQuantity: string | null;
  rejectedUomId: string | null;
  assignedTo: string | null;
  containmentAction: string | null;
  rootCause: string | null;
  outcomeNote: string | null;
  raisedByName: string;
  verificationRequestedBy: string | null;
  closedAt: string | null;
  /** The organisation's rule needs a closed CAPA before verification. */
  capaRequired: boolean;
  /** A CAPA raised on this NCR must have its fix verified. */
  effectivenessRequired: boolean;
  capas: {
    id: string;
    capaNumber: string;
    title: string;
    status: string;
    linkNote: string | null;
  }[];
  history: StatusChange[];
}

export interface CapaSummary {
  id: string;
  capaNumber: string;
  title: string;
  status: string;
  ownerName: string | null;
  targetDate: string;
  overdue: boolean;
}

export interface CapaAction {
  id: string;
  actionType: "CORRECTIVE" | "PREVENTIVE";
  description: string;
  ownerId: string;
  ownerName: string | null;
  targetDate: string;
  completedAt: string | null;
  completionNote: string | null;
}

export interface Capa extends CapaSummary {
  problemStatement: string;
  ncrId: string | null;
  ncrNumber: string | null;
  rootCause: string | null;
  fiveWhys: string[];
  fishbone: Record<string, string[]>;
  ownerId: string;
  effectivenessRequired: boolean;
  outcomeNote: string | null;
  closedAt: string | null;
  actions: CapaAction[];
  verifications: {
    effective: boolean;
    method: string;
    note: string;
    verifiedBy: string;
    at: string;
  }[];
  history: StatusChange[];
  /** NCRs linked to this CAPA after it was raised, because they share its root cause. */
  linkedNcrs: { id: string; ncrNumber: string; status: string; note: string }[];
}

export interface Customer {
  id: string;
  code: string;
  name: string;
  gstin: string | null;
  contactPerson: string | null;
  email: string | null;
  phone: string | null;
  address: string | null;
}

export interface ReleasedLot {
  itemId: string;
  materialId: string;
  materialCode: string;
  materialName: string;
  internalBatch: string;
  remainingQuantity: string;
  /** Set aside for work orders, out of what remains. */
  reservedQuantity: string;
  uomId: string;
  /** The plant it is at: its goods receipt's, or the one it was transferred to. */
  facilityId: string;
}

export interface ProductionBatch {
  id: string;
  batchNumber: string;
  productId: string;
  productCode: string;
  productName: string;
  uomId: string;
  facilityId: string;
  status: string;
  plannedQuantity: string;
  producedQuantity: string | null;
  availableQuantity: string;
  expiryDate: string | null;
  expired: boolean;
  yieldReason: string | null;
}

export interface BatchDetail {
  batch: ProductionBatch;
  /** Its units may have serial numbers. */
  takesSerials: boolean;
  consumptions: {
    id: string;
    sourceBatch: string;
    description: string;
    /** In the source's unit, {@link uomId}. */
    quantity: string;
    uomId: string;
    /** As typed, when a unit was named. */
    enteredQuantity: string | null;
    enteredUomId: string | null;
    at: string;
    reversalReason: string | null;
  }[];
  serialNumbers: string[];
}

export interface Dispatch {
  shippedOn: string | null;
  carrierReference: string | null;
  id: string;
  dispatchNumber: string;
  customerId: string;
  customerName: string;
  dispatchedOn: string;
  reference: string | null;
  lines: {
    id: string;
    batchNumber: string;
    productCode: string;
    productName: string;
    quantity: string;
    returnedQuantity: string;
    expectedQuantity: string;
    /** The unit the batch is counted in, such as LTR or PCS. */
    unit: string | null;
    batchId: string;
    productId: string;
    /** As typed in another unit, such as "5 CTN". */
    entered: string | null;
  }[];
  reversalReason: string | null;
  reversedAt: string | null;
  createdAt: string;
}

/** How much of a dispatch has come back, is on its way back, or is still with the customer. */
export interface ReversalSummary {
  dispatchId: string;
  status: string;
  dispatchedQuantity: string;
  reversedQuantity: string;
  remainingQuantity: string;
  expectedQuantity: string;
  pendingQuantity: string;
  acceptedQuantity: string;
  rejectedQuantity: string;
  /** The same quantities by unit, such as "400 LTR · 5 PCS". The numbers above add up lines of any unit. */
  labels: {
    dispatched: string;
    reversed: string;
    pending: string;
    remaining: string;
  };
}

/** One entry of the organisation's own audit trail. {@code actor} is null for an event the system raised itself. */
export interface AuditEntry {
  id: string;
  userId: string | null;
  actor: string | null;
  action: string;
  entityType: string;
  entityId: string | null;
  occurredAt: string;
  ipAddress: string | null;
  correlationId: string | null;
  reason: string | null;
  before: Record<string, unknown> | null;
  after: Record<string, unknown> | null;
}

export interface SearchHit {
  batchNumber: string;
  serialNumber: string | null;
  kind: string;
  description: string;
  matchedOn: string;
}

export interface TraceNode {
  id: string;
  kind: "LOT" | "PRODUCTION_BATCH";
  batchNumber: string;
  code: string;
  name: string;
  quantity: string;
  uomId: string;
  status: string;
  supplierName: string | null;
  supplierBatch: string | null;
  receiptNumber: string | null;
  purchaseOrderNumber: string | null;
}

export interface TimelineEvent {
  at: string;
  kind: string;
  title: string;
  batchNumber: string | null;
  status: string | null;
  link: string | null;
  /** The event has a day but no time: `at` is that day's midnight UTC. */
  dateOnly?: boolean;
}

export interface TraceReport {
  subject: TraceNode;
  backward: TraceNode[];
  forward: TraceNode[];
  dispatches: Dispatch[];
  returns: DispatchReturn[];
  unconfirmedCustomers: string[];
  recall: RecallLine[];
  affectedCustomers: string[];
  serialNumbers: string[];
  timeline: TimelineEvent[];
}

export interface CorrectionSummary {
  id: string;
  correctionNumber: string;
  targetType: "LOT" | "CONSUMPTION" | "SERIALS";
  status: string;
  subject: string;
  reason: string;
  requestedByName: string | null;
}

export interface DataCheck {
  code: string;
  total: number;
  records: { reference: string; detail: string; link: string }[];
}

export interface CorrectionDetail extends CorrectionSummary {
  productionBatchId: string | null;
  requestedBy: string;
  additionalApproval: boolean;
  approvalsNeeded: number;
  changes: {
    field: string;
    originalValue: string | null;
    correctedValue: string;
  }[];
  approvals: {
    approverId: string;
    approverName: string | null;
    note: string | null;
    at: string;
  }[];
  impact: {
    inspected: boolean;
    batches: string[];
    customers: string[];
    transferredLots: string[];
  } | null;
  decisionNote: string | null;
  appliedAt: string | null;
}

export interface DispatchReturn {
  id: string;
  reversalNumber: string;
  dispatchNumber: string;
  customerName: string;
  returnReference: string;
  reversalDate: string;
  reason: string;
  status: string;
  recordedByName: string | null;
  items: {
    id: string;
    batchNumber: string;
    productCode: string;
    quantity: string;
    serialNumbers: string[];
    status: string;
    disposition: string | null;
    unit: string | null;
    entered: string | null;
  }[];
  /** The NCR the return raised as a quality complaint, if any. */
  ncrId: string | null;
  ncrNumber: string | null;
}

export interface RecallLine {
  dispatchId: string;
  dispatchNumber: string;
  customerId: string;
  customerName: string;
  dispatchedOn: string;
  shippedOn: string | null;
  quantity: string;
  returnedQuantity: string;
  outstandingQuantity: string;
  /** The unit of what this line sent, such as M or PCS: a dispatch of two units is two lines. */
  unit: string | null;
}

/** Recall quantities by unit, such as "100.5 M · 5 PCS": units are never added together. */
export interface RecallTotals {
  dispatched: string;
  returned: string;
  outstanding: string;
  oneUnit: boolean;
}

export interface SerialSearchResult {
  serialNumber: string;
  productCode: string;
  productName: string;
  batchNumber: string;
  facilityName: string;
  manufacturedAt: string | null;
  inspectionStatus: string | null;
  qualityStatus: string;
  dispatchStatus: string;
  customerName: string | null;
  dispatchNumber: string | null;
  dispatchedOn: string | null;
}

export interface SerialTrace {
  serialNumber: string;
  batchNumber: string;
  productCode: string;
  productName: string;
  batchStatus: string;
  manufacturedAt: string | null;
  inspections: {
    id: string;
    inspectionNumber: string;
    inspectionType: string;
    status: string;
    finalResult: string | null;
    disposition: string | null;
  }[];
  deliveries: {
    dispatchId: string;
    dispatchNumber: string;
    customerName: string;
    dispatchedOn: string;
    shippedOn: string | null;
    returned: boolean;
  }[];
}

export interface RecallSummary {
  id: string;
  recallNumber: string;
  recallDate: string;
  reason: string;
  status: string;
  batchNumbers: string[];
}

export interface ClosureReview {
  customers: number;
  contacted: number;
  acknowledged: number;
  exceptions: number;
  unresolvedCustomers: string[];
  dispatchedQuantity: string;
  returnedQuantity: string;
  outstandingQuantity: string;
  capaStatus: string | null;
  blockers: string[];
  totals: RecallTotals;
  /** Recalled stock not yet rejected that is still in the organisation's plants, such as "PB-2026-00002 (GM100): 104 PCS". */
  stockOnHand: string[];
}

export interface RecallDetail {
  id: string;
  recallNumber: string;
  recallDate: string;
  reason: string;
  instructions: string;
  capaId: string | null;
  status: "OPEN" | "PENDING_CLOSURE" | "CLOSED";
  batchNumbers: string[];
  closureNote: string | null;
  closureRequestedById: string | null;
  closureRequestedBy: string | null;
  closureRequestedAt: string | null;
  closedBy: string | null;
  closedAt: string | null;
  review: ClosureReview;
  hazardClass: "CLASS_I" | "CLASS_II" | "CLASS_III" | null;
  regulator: string | null;
  regulatorReference: string | null;
  regulatorNotifiedOn: string | null;
  /** Days after the recall date that customers have to acknowledge it before its approvers are told. */
  responseDays: number;
}

export interface RecallDashboard {
  totalCustomers: number;
  pending: number;
  contactAttempts: number;
  contacted: number;
  acknowledged: number;
  unreachable: number;
  returnsInProgress: number;
  resolved: number;
  outstandingFollowUps: number;
  dispatchedQuantity: string;
  returnedQuantity: string;
  outstandingQuantity: string;
  totals: RecallTotals;
}

export interface RecallContact {
  id: string;
  customerId: string;
  customerCode: string;
  customerName: string;
  status: string;
  contactPerson: string | null;
  contactDetails: string | null;
  assignedTo: string | null;
  assignedName: string | null;
  followUpOn: string | null;
  notes: string | null;
  exceptionReason: string | null;
  attempts: number;
  lastAttemptAt: string | null;
  acknowledgedOn: string | null;
  quantity: string;
  returnedQuantity: string;
  outstandingQuantity: string;
  totals: RecallTotals;
}

export interface RecallHistoryEntry {
  id: string;
  kind: "ATTEMPT" | "ACKNOWLEDGEMENT";
  customerName: string;
  method: string | null;
  contactPerson: string | null;
  at: string;
  on: string;
  outcome: string | null;
  customerResponse: string | null;
  notes: string | null;
  recordedBy: string | null;
  kindLabel: string;
  outcomeLabel: string;
}

export interface RecallReport {
  organizationName: string;
  organizationLegalName: string | null;
  organizationAddress: string | null;
  organizationGstin: string | null;
  generatedLabel: string;
  recall: RecallDetail;
  products: {
    code: string;
    name: string;
    batchNumber: string;
    status: string;
  }[];
  customers: {
    code: string;
    name: string;
    contactPerson: string | null;
    email: string | null;
    phone: string | null;
    address: string | null;
    status: string;
    attempts: number;
    acknowledgedOn: string | null;
    exceptionReason: string | null;
    quantity: string;
    returnedQuantity: string;
    outstandingQuantity: string;
    totals: RecallTotals;
  }[];
  dispatches: RecallLine[];
  serialNumbers: string[];
  inspections: {
    id: string;
    inspectionNumber: string;
    inspectionType: string;
    batchNumber: string;
    status: string;
    finalResult: string | null;
    disposition: string | null;
  }[];
  ncrs: {
    id: string;
    ncrNumber: string;
    title: string;
    severity: string;
    status: string;
  }[];
  history: RecallHistoryEntry[];
}

export interface UsedInstrument {
  id: string;
  instrumentCode: string;
  name: string;
  nextDueOn: string;
  /** Where the inspection stands if the instrument later failed calibration. Null when it was never in doubt. */
  impactReview: "PENDING" | "RESULT_STANDS" | "REINSPECT" | null;
  /** The parameters it measured. Empty when no result names it. */
  parameters: string[];
}

/** Where the goods an inspection checked went, for a failed calibration's review. */
export interface InspectionReach {
  inspected: string;
  usedIn: string[];
  customers: string[];
  /** The production batches a recall would cover. */
  recallable: string[];
}

export interface InspectionLink {
  id: string;
  inspectionNumber: string;
  status: string;
}

export interface ImpactReview {
  id: string;
  inspectionId: string;
  inspectionNumber: string;
  usedOn: string;
  decision: "RESULT_STANDS" | "REINSPECT" | null;
  note: string | null;
  decidedByName: string | null;
  decidedAt: string | null;
  /** The parameters the failed instrument measured. Empty when no result names it, so all are in doubt. */
  parameters: string[];
}

/** The inspections in doubt after one failed calibration, and the NCR it raised. */
export interface ImpactReviewGroup {
  calibrationId: string;
  calibratedOn: string;
  ncrId: string | null;
  ncrNumber: string | null;
  ncrStatus: string | null;
  pending: number;
  reviews: ImpactReview[];
  /** Shop-floor operations it measured, which the NCR covers. */
  otherUses: { label: string; link: string; usedOn: string }[];
}

export interface Instrument {
  id: string;
  instrumentCode: string;
  name: string;
  category: string;
  manufacturer: string | null;
  model: string | null;
  serialNumber: string | null;
  facilityId: string;
  location: string | null;
  custodianId: string | null;
  custodianName: string | null;
  frequencyDays: number;
  lastCalibratedOn: string | null;
  nextDueOn: string;
  status: "ACTIVE" | "OUT_OF_SERVICE" | "RETIRED";
  statusReason: string | null;
  dueState: "OK" | "DUE_SOON" | "OVERDUE";
}

export interface CalibrationRecord {
  id: string;
  calibratedOn: string;
  result: "PASS" | "ADJUSTED" | "FAIL";
  performedBy: string;
  certificateNumber: string | null;
  notes: string | null;
  nextDueOn: string;
  recordedAt: string;
}

/** One use of an instrument: an inspection, or a record another module reports, such as a shop-floor operation. */
export interface InstrumentUse {
  inspectionId: string | null;
  inspectionNumber: string | null;
  label: string;
  link: string;
  usedOn: string;
  suspect: boolean;
}

/** An instrument that can measure now. */
export interface InstrumentOption {
  id: string;
  instrumentCode: string;
  name: string;
  nextDueOn: string;
}

export interface ChecklistSummary {
  id: string;
  code: string;
  name: string;
}

export interface Checklist extends ChecklistSummary {
  items: {
    position: number;
    question: string;
    clauseReference: string | null;
  }[];
}

export interface AuditSummary {
  id: string;
  auditNumber: string;
  auditType: string;
  title: string;
  status: string;
  plannedOn: string;
  leadAuditorName: string | null;
  overdue: boolean;
}

export interface AuditItem {
  id: string;
  position: number;
  question: string;
  clauseReference: string | null;
  result: "CONFORMING" | "NONCONFORMING" | "NOT_APPLICABLE" | null;
  note: string | null;
}

export interface AuditFinding {
  id: string;
  number: number;
  grade: string;
  statement: string;
  evidence: string;
  clauseReference: string | null;
  itemPosition: number | null;
  ncr: {
    id: string;
    ncrNumber: string;
    status: string;
    finished: boolean;
    capas: { id: string; capaNumber: string; title: string; status: string }[];
  } | null;
}

export interface Audit {
  id: string;
  auditNumber: string;
  auditType: string;
  title: string;
  scope: string;
  facilityId: string;
  facilityName: string;
  supplierName: string | null;
  productName: string | null;
  checklistName: string | null;
  plannedOn: string;
  leadAuditorId: string;
  leadAuditorName: string | null;
  status:
    | "PLANNED"
    | "IN_PROGRESS"
    | "COMPLETED"
    | "PENDING_CLOSURE"
    | "CLOSED"
    | "CANCELLED";
  summary: string | null;
  closureRequestedBy: string | null;
  closureRequestedByName: string | null;
  closureNote: string | null;
  closedByName: string | null;
  closedAt: string | null;
  cancelReason: string | null;
  repeatEveryMonths: number | null;
  nextAuditId: string | null;
  nextAuditNumber: string | null;
  items: AuditItem[];
  findings: AuditFinding[];
  review: {
    items: number;
    answered: number;
    conforming: number;
    nonconforming: number;
    notApplicable: number;
    blockers: string[];
  };
}

export interface AuditReport {
  organizationName: string;
  organizationLegalName: string | null;
  organizationAddress: string | null;
  generatedLabel: string;
  audit: Audit;
}

export interface Kpis {
  totalInspections: number | null;
  passedInspections: number | null;
  failedInspections: number | null;
  inspectionPassRate: number | null;
  openNcrs: number | null;
  closedNcrs: number | null;
  openCapas: number | null;
  overdueCapas: number | null;
  supplierRejectionRate: number | null;
  materialRejectionRate: number | null;
  defectRate: number | null;
  firstPassYield: number | null;
  turnaroundHours: number | null;
}

export interface QualityShare {
  name: string;
  inspections: number;
  passed: number;
  passRate: number | null;
}

export interface SupplierScore {
  name: string;
  lots: number;
  rejectedLots: number;
  rejectionRate: number | null;
  ncrs: number;
  openNcrs: number;
}

/**
 * Each figure, chart and kind of recent activity is null, or left out, for someone without the view permission of
 * its records.
 */
export interface Overview {
  from: string;
  to: string;
  kpis: Kpis;
  inspectionTrend:
    | {
        month: string;
        passed: number;
        failed: number;
        rejectedLots: number;
      }[]
    | null;
  suppliers: SupplierScore[] | null;
  defects:
    | {
        category: string;
        ncrs: number;
        share: number;
        cumulativeShare: number;
      }[]
    | null;
  products: QualityShare[] | null;
  facilities: QualityShare[] | null;
  ncrAgeing: { label: string; ncrs: number }[] | null;
  capaTrend: { month: string; opened: number; closed: number }[] | null;
  pending: {
    inspectionsAwaitingApproval: number | null;
    ncrsAwaitingClosure: number | null;
    auditsAwaitingClosure: number | null;
  };
  recent: {
    kind: string;
    reference: string;
    link: string;
    status: string;
    on: string;
  }[];
  production: ProductionFigures | null;
}

/** Production in the period. Open and late work orders are as of now. */
export interface ProductionFigures {
  openWorkOrders: number;
  lateWorkOrders: number;
  completedWorkOrders: number;
  onTimeRate: number | null;
  /** Rejected and scrapped of everything processed on the shop floor. */
  lossRate: number | null;
  /** Null without the manufacturing view permission. */
  unplannedDowntimeMinutes: number | null;
}

export interface ReportTable {
  title: string;
  organizationName: string;
  facilityLabel: string;
  periodLabel: string;
  generatedLabel: string;
  note: string;
  columns: { label: string; weight: number; numeric: boolean }[];
  rows: (string | null)[][];
  truncated: boolean;
}

export type BillingCycle = "MONTHLY" | "ANNUAL";

export interface Plan {
  id: string;
  code: string;
  name: string;
  description: string;
  monthlyPrice: number | null;
  annualPrice: number | null;
  taxPercent: number;
  maxUsers: number | null;
  maxFacilities: number | null;
  features: string[];
  graceDays: number;
  active: boolean;
  version: number;
  currency: string;
  publicVisible: boolean;
  archivedAt: string | null;
  displayOrder: number;
  maxStorageMb: number | null;
  maxMonthlyInspections: number | null;
  maxAttachments: number | null;
  featureValues: Record<string, unknown>;
}

export interface PlanVersion {
  version: number;
  snapshot: Record<string, unknown>;
  reason: string | null;
  changedBy: string | null;
  changedAt: string;
}

export interface PlatformMonth {
  month: string;
  mrr: number;
  paying: number;
  registered: number;
  converted: number;
  collected: number;
  cancelled: number;
}

export interface PlatformDashboard {
  from: string;
  to: string;
  organisations: number;
  active: number;
  trials: number;
  grace: number;
  readOnly: number;
  expired: number;
  mrr: number;
  arr: number;
  outstanding: number;
  outstandingInvoices: number;
  collected: number;
  refunded: number;
  netCollected: number;
  collectionRate: number | null;
  churnRate: number | null;
  plans: { name: string; count: number }[];
  months: PlatformMonth[];
}

export interface UsageTotals {
  organisations: number;
  users: number;
  facilities: number;
  storageBytes: number;
  inspections: number;
  attachments: number;
}

export interface OrganisationDetail {
  tenantId: string;
  name: string;
  legalName: string | null;
  gstin: string | null;
  contactEmail: string | null;
  contactPhone: string | null;
  countryCode: string;
  timezone: string;
  registeredAt: string;
  suspendedAt: string | null;
  suspensionReason: string | null;
  subscription: Subscription;
  /** Null for a team that does not see usage. Invoices, payments and activity are empty the same way. */
  usage: {
    inspections: number;
    ncrs: number;
    capas: number;
    attachments: number;
    attachmentBytes: number;
  } | null;
  invoices: Invoice[];
  payments: Payment[];
  activity: { action: string; entityType: string; occurredAt: string }[];
  /** Set once closed: its data is erased on eraseAfter, unless reopened first. */
  closure: OrganisationClosure | null;
  /** Whether the reader may close, reopen and export it: a Super Admin. */
  mayClose: boolean;
}

export interface OrganisationClosure {
  closedAt: string;
  reason: string;
  eraseAfter: string;
  erasedAt: string | null;
}

export interface Subscription {
  planCode: string;
  planName: string;
  state: "TRIAL" | "ACTIVE" | "GRACE" | "READ_ONLY";
  billingCycle: BillingCycle | null;
  endsAt: string;
  readOnlyFrom: string;
  cancelledAt: string | null;
  users: number;
  maxUsers: number | null;
  facilities: number;
  maxFacilities: number | null;
  features: string[];
  storageBytes: number;
  maxStorageMb: number | null;
  inspectionsThisMonth: number;
  maxMonthlyInspections: number | null;
  attachments: number;
  maxAttachments: number | null;
}

export interface Invoice {
  id: string;
  invoiceNumber: string;
  planName: string;
  billingCycle: BillingCycle;
  amount: number;
  taxPercent: number;
  taxAmount: number;
  total: number;
  status: "ISSUED" | "PAID" | "VOID";
  issuedOn: string;
  dueOn: string;
  paidAt: string | null;
  taxTreatment: "INTRA_STATE" | "INTER_STATE" | "UNDETERMINED" | null;
  placeOfSupply: string | null;
  cgstAmount: number | null;
  sgstAmount: number | null;
  igstAmount: number | null;
  sacCode: string | null;
  sellerGstin: string | null;
  buyerName: string;
  buyerGstin: string | null;
  periodStartsAt: string | null;
  periodEndsAt: string | null;
  /** Before any credit for unused time; null on invoices raised before proration. */
  listPrice: number | null;
  prorationCredit: number | null;
  prorationNote: string | null;
  extraDays: number;
  /** The promotion code it was raised with, its percentage, and what it took off before GST. */
  promotionCode: string | null;
  promotionPercent: number | null;
  promotionDiscount: number | null;
  /** Raised on its own to renew the paid period. */
  renewal: boolean;
}

export interface Payment {
  id: string;
  invoiceId: string;
  provider: string;
  providerReference: string;
  amount: number;
  status: "SUCCEEDED" | "FAILED";
  failureReason: string | null;
  occurredAt: string;
  method: string | null;
  paidOn: string | null;
}

export interface TenantSubscription {
  tenantId: string;
  organizationName: string;
  subscription: Subscription;
  openInvoices: Invoice[];
  gstin: string | null;
  contactEmail: string | null;
  registeredAt: string;
  subscriptionId: string;
  suspendedAt: string | null;
  nextDue: string | null;
}

export interface OrganisationList {
  total: number;
  items: TenantSubscription[];
}

export interface PlatformInvoice {
  id: string;
  tenantId: string;
  organisation: string;
  invoiceNumber: string;
  planName: string;
  billingCycle: BillingCycle;
  periodStartsAt: string | null;
  periodEndsAt: string | null;
  amount: number;
  taxAmount: number;
  total: number;
  paid: number;
  outstanding: number;
  status: Invoice["status"];
  issuedOn: string;
  dueOn: string;
}

export interface InvoiceList {
  total: number;
  items: PlatformInvoice[];
}

export interface PlatformPayment {
  id: string;
  tenantId: string;
  organisation: string;
  invoiceId: string;
  invoiceNumber: string;
  provider: string;
  reference: string;
  method: string | null;
  amount: number;
  status: Payment["status"];
  failureReason: string | null;
  paidOn: string | null;
  notes: string | null;
  recordedBy: string | null;
  recordedAt: string;
}

export interface PaymentList {
  total: number;
  items: PlatformPayment[];
}

export interface TrialSummary {
  endingIn3Days: number;
  endingIn7Days: number;
  convertedThisMonth: number;
  conversionRate: number | null;
}

export interface Feature {
  code: string;
  name: string;
  description: string;
  valueType: "BOOLEAN" | "NUMBER" | "TEXT" | "STRUCTURED";
  active: boolean;
  defaultEnabled: boolean;
  enforced: boolean;
  /** APP: the product takes it away from a plan without it. TEAM: people deliver it, and the product cannot. */
  delivery: "APP" | "TEAM";
  organisations: number;
  version: number;
}

export interface FeatureOrganisationList {
  total: number;
  items: { tenantId: string; name: string; planName: string }[];
}

export interface UsageRow {
  tenantId: string;
  name: string;
  planName: string;
  features: string[];
  users: number;
  maxUsers: number | null;
  facilities: number;
  maxFacilities: number | null;
  storageBytes: number;
  maxStorageMb: number | null;
  inspections: number;
  maxMonthlyInspections: number | null;
  attachments: number;
  maxAttachments: number | null;
  level: "OK" | "NEAR" | "REACHED";
  upgradeTo: string | null;
}

export interface UsageList {
  total: number;
  items: UsageRow[];
}

export interface UsageHistory {
  takenOn: string;
  users: number;
  facilities: number;
  storageBytes: number;
  inspections: number;
  attachments: number;
}

export interface PlatformAnalytics {
  from: string;
  to: string;
  mrr: number;
  arr: number;
  openingMrr: number;
  openingCustomers: number;
  closingCustomers: number;
  newCustomers: number;
  registered: number;
  converted: number;
  trialConversion: number | null;
  lostCustomers: number;
  customerChurn: number | null;
  revenueLost: number;
  revenueChurn: number | null;
  averageRevenue: number | null;
  revenueByPlan: { name: string; mrr: number }[];
  plans: { name: string; count: number }[];
  outstanding: number;
  collected: number;
  refunded: number;
  netCollected: number;
  collectionRate: number | null;
  months: PlatformMonth[];
}

/** A Control Center role. Roles are data: nothing here or in the code depends on a particular one existing. */
export interface ControlCenterRole {
  id: string;
  code: string;
  name: string;
  description: string | null;
  superAdmin: boolean;
  active: boolean;
  version: number;
  holders: number;
  permissions: string[];
  /** Whether the reader may give it to someone. */
  assignable: boolean;
  /** Whether the reader holds it, and so may not change it. */
  held: boolean;
  /** Only a Super Admin gives, takes away or changes it: Super Admin, marked so, or holding a privileged permission. */
  privileged: boolean;
  /** Marked privileged by a Super Admin, whatever it holds. */
  markedPrivileged: boolean;
}

/** A privileged role given by someone other than a Super Admin, for a Super Admin to keep or remove. */
export interface CeilingReviewItem {
  id: string;
  employeeId: string;
  employeeName: string;
  email: string;
  roleCode: string;
  roleName: string;
  scope: string;
  grantedBy: string | null;
  grantedAt: string;
  flaggedAt: string;
}

export interface ControlCenterPermission {
  code: string;
  area: string;
  description: string;
  /** Whether a role holding it can be given over one department or team only. */
  scopable: boolean;
  /** Whether holding it makes a role privileged. */
  privileged: boolean;
}

export type RoleScope = "ORGANISATION" | "DEPARTMENT" | "TEAM";

export interface Department {
  id: string;
  code: string;
  name: string;
  description: string | null;
  headId: string | null;
  headName: string | null;
  active: boolean;
  version: number;
  employees: number;
}

export interface Team {
  id: string;
  departmentId: string;
  name: string;
  description: string | null;
  leadId: string | null;
  leadName: string | null;
  active: boolean;
  version: number;
  employees: number;
}

export type EmploymentStatus =
  "PROBATION" | "ACTIVE" | "ON_LEAVE" | "NOTICE_PERIOD" | "EXITED";

export interface EmployeeEntry {
  id: string;
  employeeNumber: string;
  fullName: string;
  email: string;
  designation: string | null;
  departmentId: string | null;
  departmentName: string | null;
  teamId: string | null;
  teamName: string | null;
  managerId: string | null;
  managerName: string | null;
  status: EmploymentStatus;
  joinedOn: string;
  hasAccess: boolean;
}

export interface Employee extends EmployeeEntry {
  exitedOn: string | null;
  version: number;
  /** Whether there is an account, whose address this then is. */
  linked: boolean;
  editable: boolean;
  /** Null to someone who may not read roles. */
  roles: string[] | null;
}

export interface EmployeeHistoryEntry {
  sequence: number;
  kind: string;
  effectiveOn: string;
  fullName: string;
  email: string;
  designation: string | null;
  departmentName: string | null;
  teamName: string | null;
  managerName: string | null;
  status: EmploymentStatus;
  reason: string;
  changedBy: string | null;
  changedAt: string;
}

export interface HierarchyEntry {
  id: string;
  fullName: string;
  designation: string | null;
  managerId: string | null;
  departmentName: string | null;
  teamName: string | null;
  status: EmploymentStatus;
}

export interface OperatorInvitation {
  id: string;
  email: string;
  roleName: string;
  expiresAt: string;
}

/** A page of operators, how many match in all, and whether whoever asked is a Super Admin. */
export interface OperatorList {
  total: number;
  viewerSuperAdmin: boolean;
  items: PlatformOperator[];
}

export interface PlatformOperator {
  userId: string;
  email: string;
  fullName: string;
  roles: string[];
  roleNames: string[];
  /** One for each role, in the same order. */
  scopes: RoleScope[];
  superAdmin: boolean;
  addedAt: string;
  deactivatedAt: string | null;
  addedBy: string | null;
  lastActivity: string | null;
  /** Whether the operator has set up an authenticator app, which is their choice. */
  secondFactor: "NONE" | "PENDING" | "ENROLLED";
}

export interface SecondFactorState {
  state: "NONE" | "PENDING" | "ENROLLED";
  recoveryCodesLeft: number;
}

export interface RecoveryCodes {
  codes: string[];
}

export interface SecondFactorEnrolment {
  secret: string;
  otpauthUri: string;
}

export interface PlatformAuditEntry {
  id: string;
  occurredAt: string;
  actor: string | null;
  action: string;
  entityType: string;
  entityId: string | null;
  organisation: string | null;
  before: Record<string, unknown> | null;
  after: Record<string, unknown> | null;
  reason: string | null;
  correlationId: string | null;
  ipAddress: string | null;
}

export interface PlatformAuditList {
  total: number;
  items: PlatformAuditEntry[];
}

export interface PlatformEmail {
  id: string;
  tenantId: string | null;
  organisation: string | null;
  notificationId: string | null;
  recipient: string;
  template: string;
  status: string;
  attempts: number;
  lastAttempt: string;
  errorType: string | null;
  retryable: boolean;
}

export interface PlatformEmailList {
  total: number;
  items: PlatformEmail[];
}

export interface PlatformNotice {
  id: string;
  sentAt: string;
  type: string;
  title: string;
  organisation: string;
  tenantId: string;
  recipient: string | null;
  emailStatus: string;
}

export interface PlatformNoticeList {
  total: number;
  items: PlatformNotice[];
}

export interface PlatformJob {
  name: string;
  intervalSeconds: number;
  lastStartedAt: string | null;
  lastStatus: string | null;
  lastDurationMs: number | null;
  failuresToday: number;
  stale: boolean;
}

export interface PlatformJobRun {
  startedAt: string;
  durationMs: number;
  tenantsProcessed: number;
  recordsProcessed: number;
  notificationsGenerated: number;
  failureCount: number;
  status: string;
}

export interface PlatformSettings {
  defaultTrialDays: number;
  defaultGraceDays: number;
  maintenanceMode: boolean;
  registrationOpen: boolean;
  supportEmail: string | null;
  version: number;
  updatedAt: string;
}

export interface PlatformAnnouncement {
  id: string;
  title: string;
  message: string;
  severity: string;
  audience: string;
  startsOn: string;
  endsOn: string;
  active: boolean;
  email: boolean;
  version: number;
}

export interface CustomerNotices {
  maintenance: boolean;
  supportEmail: string | null;
  announcements: {
    id: string;
    title: string;
    message: string;
    severity: string;
  }[];
}

export interface SupportTicket {
  id: string;
  tenantId: string;
  organisation: string;
  subject: string;
  status: string;
  openedBy: string;
  raisedByCustomer: boolean;
  createdAt: string;
  updatedAt: string;
  version: number;
}

export interface SupportTicketList {
  total: number;
  items: SupportTicket[];
}

export interface TicketNote {
  id: string;
  author: string;
  body: string;
  shared: boolean;
  createdAt: string;
}

/** A support request raised by the signed-in organisation. */
export interface CustomerTicket {
  id: string;
  subject: string;
  status: string;
  openedBy: string;
  createdAt: string;
  updatedAt: string;
}

export interface SupportMessage {
  id: string;
  author: string;
  fromSupport: boolean;
  body: string;
  createdAt: string;
}

export interface SupportError {
  occurredAt: string;
  template: string;
  errorType: string | null;
}

export type ManufacturingModel = "DISCRETE" | "PROCESS" | "HYBRID";

export interface ManufacturingSettings {
  manufacturingModel: ManufacturingModel;
  separateApprover: boolean;
  /** Releasing a work order needs an approved BOM or recipe in effect. */
  workOrderRequiresBom: boolean;
  /** Releasing a work order needs an approved routing in effect. */
  workOrderRequiresRouting: boolean;
  /** Release reserves what the order needs from the oldest free lots. */
  reserveOnRelease: boolean;
  /** Production starts only once all material is reserved and sub-assemblies are in stock. */
  startRequiresMaterials: boolean;
  /** More than an order needs may be issued. */
  allowOverIssue: boolean;
  /** An operation becomes ready only once the one before it is complete. */
  operationsInSequence: boolean;
  /** How far past the order quantity the first operation may report, in percent. */
  overReportPercent: string;
  /** Starting an operation at a work centre with machines needs one of them. */
  operationRequiresMachine: boolean;
  /** A receipt this far below the order quantity, in percent, still closes the order as completed. */
  completionTolerancePercent: string;
  /** Material use further off than this, in percent, needs a reason at receipt. */
  materialVariancePercent: string;
  /** Closing waits until the batch's final inspection has decided. */
  completionRequiresFinalInspection: boolean;
  /** Discrete products are received with one serial number for each unit. */
  serialTracking: boolean;
  /** Goods rejected or scrapped on an operation raise an NCR. */
  rejectionRaisesNcr: boolean;
}

export interface ProductManufacturingSettings {
  productId: string;
  /** Null when a hybrid organisation has not chosen for this product. */
  manufacturingModel: Exclude<ManufacturingModel, "HYBRID"> | null;
  chosen: boolean;
}

export interface WorkCenter {
  id: string;
  code: string;
  name: string;
  description: string | null;
  facilityId: string;
  facilityCode: string | null;
  productionLineId: string | null;
  productionLineCode: string | null;
  archived: boolean;
  capacityUnits: number;
  labourRate: string | null;
  machineRate: string | null;
  overheadRate: string | null;
  /** The facility's shifts it works; empty for all of them. */
  shiftIds: string[];
}

export type MachineStatus =
  "AVAILABLE" | "RUNNING" | "IDLE" | "MAINTENANCE" | "BREAKDOWN" | "INACTIVE";

export interface Machine {
  id: string;
  code: string;
  name: string;
  manufacturer: string | null;
  model: string | null;
  serialNumber: string | null;
  workCenterId: string;
  workCenterCode: string | null;
  facilityId: string | null;
  status: MachineStatus;
  statusReason: string | null;
  statusChangedAt: string;
  nextStatuses: MachineStatus[];
}

export interface MachineStatusEvent {
  fromStatus: MachineStatus | null;
  toStatus: MachineStatus;
  reason: string | null;
  changedBy: string | null;
  changedByName: string | null;
  changedAt: string;
}

export type RevisionStatus = "DRAFT" | "SUBMITTED" | "APPROVED" | "OBSOLETE";

export interface Revision {
  id: string;
  kind: "BOM" | "RECIPE" | "ROUTING";
  productId: string;
  productCode: string | null;
  productName: string | null;
  productUomId: string | null;
  revision: number;
  status: RevisionStatus;
  /** Null for a routing. */
  baseQuantity: string | null;
  changeNote: string | null;
  reviewNote: string | null;
  effectiveFrom: string | null;
  effectiveTo: string | null;
  inEffect: boolean;
  submittedBy: string | null;
  submittedByName: string | null;
  submittedAt: string | null;
  approvedBy: string | null;
  approvedByName: string | null;
  approvedAt: string | null;
  obsoletedAt: string | null;
  createdAt: string;
}

export interface BomLine {
  id: string;
  lineNumber: number;
  componentType: "MATERIAL" | "PRODUCT";
  componentId: string;
  componentCode: string;
  componentName: string;
  quantity: string;
  uomId: string;
  /** The quantity in the component's own unit, such as 9 PCS for 0.00225 REEL; null when the line is in it. */
  stockQuantity: string | null;
  stockUomId: string | null;
  scrapPercent: string;
  scales: boolean;
  notes: string | null;
  /** Materials approved to stand in for a material line, one for one in its unit. */
  alternates: { materialId: string; code: string; name: string }[];
}

export interface ProcessParameter {
  id: string;
  code: string;
  name: string;
  unit: string | null;
  target: string | null;
  minimum: string | null;
  maximum: string | null;
}

export interface BomDetail {
  revision: Revision;
  lines: BomLine[];
  parameters: ProcessParameter[];
}

export interface ExplosionRow {
  level: number;
  componentType: "MATERIAL" | "PRODUCT";
  componentId: string;
  componentCode: string;
  componentName: string;
  quantity: string;
  uomId: string;
  exploded: boolean;
}

export interface Explosion {
  quantity: string;
  uomId: string;
  on: string;
  rows: ExplosionRow[];
  totals: Omit<ExplosionRow, "level" | "exploded">[];
}

export interface ScaledRecipe {
  batchSize: string;
  uomId: string;
  factor: string;
  /** withScrap: the quantity with the line's scrap allowance, which a work order of this size needs. */
  lines: (Omit<BomLine, "id" | "scrapPercent" | "notes" | "alternates"> & {
    withScrap: string;
  })[];
  parameters: ProcessParameter[];
}

export interface RoutingOperation {
  id: string;
  sequence: number;
  name: string;
  workCenterId: string;
  workCenterCode: string;
  workCenterName: string;
  setupMinutes: string;
  runMinutes: string;
  instructions: string | null;
  parameters: ProcessParameter[];
}

export interface RoutingDetail {
  revision: Revision;
  operations: RoutingOperation[];
}

export type PlanStatus = "DRAFT" | "APPROVED" | "CLOSED" | "CANCELLED";

export interface ProductionPlan {
  id: string;
  planNumber: string;
  name: string;
  facilityId: string;
  facilityCode: string;
  periodStart: string;
  periodEnd: string;
  status: PlanStatus;
  statusReason: string | null;
  notes: string | null;
  approvedBy: string | null;
  approvedByName: string | null;
  approvedAt: string | null;
  createdAt: string;
}

export interface PlanLine {
  id: string;
  productId: string;
  productCode: string;
  productName: string;
  uomId: string;
  quantity: string;
  dueDate: string;
  notes: string | null;
  /** What its work orders, cancelled ones aside, add up to. */
  orderedQuantity: string;
  remainingQuantity: string;
  overOrdered: boolean;
  workOrders: {
    id: string;
    workOrderNumber: string;
    status: WorkOrderStatus;
    quantity: string;
  }[];
}

export interface PlanDetail {
  plan: ProductionPlan;
  lines: PlanLine[];
}

export type WorkOrderStatus =
  | "DRAFT"
  | "SUBMITTED"
  | "APPROVED"
  | "RELEASED"
  | "IN_PROGRESS"
  | "ON_HOLD"
  | "PARTIALLY_COMPLETED"
  | "COMPLETED"
  | "CANCELLED";

export type WorkOrderPriority = "LOW" | "NORMAL" | "HIGH" | "URGENT";

export interface WorkOrder {
  id: string;
  workOrderNumber: string;
  productId: string;
  productCode: string;
  productName: string;
  facilityId: string;
  facilityCode: string;
  productionLineId: string | null;
  productionLineCode: string | null;
  quantity: string;
  uomId: string;
  /** The quantity as typed in another unit, such as "5 CTN". */
  entered?: string | null;
  enteredQuantity?: string | null;
  enteredUomId?: string | null;
  plannedStart: string;
  plannedEnd: string;
  priority: WorkOrderPriority;
  status: WorkOrderStatus;
  heldFrom: WorkOrderStatus | null;
  statusReason: string | null;
  notes: string | null;
  planId: string | null;
  planNumber: string | null;
  planLineId: string | null;
  createdBy: string | null;
  overPlanReason: string | null;
  /** What was planned and ordered on the plan line when going above it was approved. */
  overPlanPlanned: string | null;
  overPlanOrdered: string | null;
  productionBatchId: string | null;
  productionBatchNumber: string | null;
  submittedBy: string | null;
  submittedByName: string | null;
  submittedAt: string | null;
  approvedBy: string | null;
  approvedByName: string | null;
  approvedAt: string | null;
  releasedBy: string | null;
  releasedByName: string | null;
  releasedAt: string | null;
  startedAt: string | null;
  completedAt: string | null;
  createdAt: string;
}

export interface WorkOrderDetail {
  workOrder: WorkOrder;
  /** What a release would use, or did use, and what would stop it. */
  definition: {
    definitionKind: "BOM" | "RECIPE" | null;
    definitionId: string | null;
    definitionRevision: number | null;
    routingId: string | null;
    routingRevision: number | null;
    problems: string[];
    /** The recipe's process conditions, for orders made to a recipe. */
    processParameters: ProcessParameter[];
  };
  materials: {
    lineNumber: number;
    componentType: "MATERIAL" | "PRODUCT";
    componentId: string;
    componentCode: string;
    componentName: string;
    requiredQuantity: string;
    uomId: string;
  }[];
  operations: {
    id: string;
    sequence: number;
    name: string;
    workCenterId: string;
    workCenterCode: string;
    workCenterName: string;
    plannedSetupMinutes: string;
    plannedRunMinutes: string;
    instructions: string | null;
    status: OperationStatus;
    statusReason: string | null;
    operatorName: string | null;
    machineCode: string | null;
    /** What can come into it: the order quantity first, then the good output of the operation before. */
    input: string;
    goodQuantity: string;
    rejectedQuantity: string;
    scrapQuantity: string;
    /** Input not yet processed: work in progress in front of it. */
    waiting: string;
  }[];
  history: {
    fromStatus: WorkOrderStatus | null;
    toStatus: WorkOrderStatus;
    reason: string | null;
    changedBy: string | null;
    changedByName: string | null;
    changedAt: string;
  }[];
}

export interface WorkOrderMaterials {
  lines: {
    lineNumber: number;
    componentType: "MATERIAL" | "PRODUCT";
    componentId: string;
    componentCode: string;
    componentName: string;
    uomId: string;
    required: string;
    issued: string;
    reserved: string;
    /** Needed and neither issued nor reserved. */
    outstanding: string;
    available: string;
    shortage: string;
    /** Expired lots are left out, and the rest come first expiring first. */
    sources: {
      sourceType: "LOT" | "BATCH";
      id: string;
      number: string;
      receivedOn: string | null;
      freeQuantity: string;
      uomId: string;
      expiryDate: string | null;
      /** A lot of an approved substitute: its material's code. */
      substituteCode: string | null;
    }[];
    /** Free stock of approved substitutes, in the line's unit, not counted in available. */
    substituteAvailable: string;
  }[];
  reservations: {
    id: string;
    lineNumber: number;
    lotId: string;
    lotNumber: string;
    quantity: string;
    openQuantity: string;
    uomId: string;
    createdAt: string;
  }[];
  consumptions: {
    id: string;
    lineNumber: number | null;
    sourceType: "LOT" | "BATCH";
    sourceId: string;
    sourceNumber: string;
    componentCode: string;
    componentName: string;
    quantity: string;
    uomId: string;
  }[];
  movements: {
    id: string;
    movementType: "RESERVED" | "UNRESERVED" | "ISSUED" | "RETURNED";
    lineNumber: number | null;
    sourceNumber: string;
    quantity: string;
    uomId: string;
    reason: string | null;
    movedBy: string | null;
    movedByName: string | null;
    movedAt: string;
  }[];
  shortages: string[];
}

export type OperationStatus =
  | "PENDING"
  | "READY"
  | "IN_PROGRESS"
  | "PAUSED"
  | "COMPLETED"
  | "BLOCKED"
  | "CANCELLED";

export type LossCategory =
  | "MACHINE_BREAKDOWN"
  | "MATERIAL_SHORTAGE"
  | "POWER_FAILURE"
  | "QUALITY_ISSUE"
  | "OPERATOR_UNAVAILABLE"
  | "PLANNED_MAINTENANCE"
  | "CHANGEOVER"
  | "ORDER_ON_HOLD"
  | "SHIFT_END"
  | "OTHER";

/** A work order operation on the shop floor. Quantities are in the work order's unit. */
export interface OperationSummary {
  id: string;
  workOrderId: string;
  workOrderNumber: string;
  workOrderStatus: WorkOrderStatus;
  priority: WorkOrder["priority"];
  plannedEnd: string;
  productId: string;
  productCode: string;
  productName: string;
  facilityId: string;
  facilityCode: string;
  sequence: number;
  name: string;
  workCenterId: string;
  workCenterCode: string;
  workCenterName: string;
  status: OperationStatus;
  statusReason: string | null;
  operatorId: string | null;
  operatorName: string | null;
  machineId: string | null;
  machineCode: string | null;
  uomId: string;
  orderQuantity: string;
  input: string;
  processed: string;
  goodQuantity: string;
  rejectedQuantity: string;
  scrapQuantity: string;
  reworkQuantity: string;
  waiting: string;
  startedAt: string | null;
  completedAt: string | null;
}

export interface OperationDetail {
  operation: OperationSummary;
  instructions: string | null;
  plannedSetupMinutes: string;
  plannedRunMinutes: string;
  runningSeconds: number;
  actualSetupMinutes: string | null;
  blockedFrom: OperationStatus | null;
  /** An earlier operation is still open, so this one cannot be completed. */
  previousOpen: boolean;
  parameters: {
    code: string;
    name: string;
    unit: string | null;
    target: string | null;
    minimum: string | null;
    maximum: string | null;
    source: "OPERATION" | "RECIPE";
  }[];
  reports: {
    id: string;
    goodQuantity: string;
    rejectedQuantity: string;
    scrapQuantity: string;
    reworkQuantity: string;
    reversesReportId: string | null;
    reversed: boolean;
    comment: string | null;
    defectCategoryId: string | null;
    reportedBy: string | null;
    reportedByName: string | null;
    reportedAt: string;
  }[];
  measurements: {
    id: string;
    parameterCode: string;
    parameterName: string;
    unit: string | null;
    target: string | null;
    minimum: string | null;
    maximum: string | null;
    value: string;
    withinLimits: boolean;
    comment: string | null;
    instrumentId: string | null;
    instrumentCode: string | null;
    measuredBy: string | null;
    measuredByName: string | null;
    measuredAt: string;
  }[];
  events: {
    id: string;
    eventType:
      | "READY"
      | "STARTED"
      | "PAUSED"
      | "RESUMED"
      | "COMPLETED"
      | "BLOCKED"
      | "UNBLOCKED"
      | "CANCELLED"
      | "ASSIGNED"
      | "COMMENT";
    fromStatus: OperationStatus | null;
    toStatus: OperationStatus | null;
    lossCategory: LossCategory | null;
    operatorName: string | null;
    machineCode: string | null;
    comment: string | null;
    by: string | null;
    byName: string | null;
    at: string;
  }[];
  machines: {
    id: string;
    code: string;
    name: string;
    status: string;
    busy: boolean;
  }[];
  operators: { id: string; name: string }[];
  /** Instruments that can measure here now, the machines' own first. */
  instruments: InstrumentOption[];
  /** The production batch's status: on hold or rejected, nothing more is made on it. */
  batchStatus: string | null;
  gates: QualityGate[];
}

export type CheckpointStage =
  "OPERATION_START" | "IN_PROCESS" | "OPERATION_COMPLETION" | "FINAL_RELEASE";

export interface QualityCheckpoint {
  id: string;
  name: string;
  stage: CheckpointStage;
  templateId: string;
  templateCode: string;
  templateName: string;
  inspectionType: string;
  productId: string | null;
  productCode: string | null;
  workCenterId: string | null;
  workCenterCode: string | null;
  operationSequence: number | null;
  mandatory: boolean;
  archived: boolean;
}

export type GateStatus =
  "PENDING" | "IN_INSPECTION" | "ON_HOLD" | "PASSED" | "FAILED";

export interface GateInspection {
  id: string;
  inspectionNumber: string;
  status: string;
  finalResult: string | null;
  disposition: string | null;
  createdAt: string;
}

export interface QualityGate {
  id: string;
  name: string;
  stage: CheckpointStage;
  mandatory: boolean;
  operationId: string | null;
  operationSequence: number | null;
  operationName: string | null;
  templateId: string;
  templateCode: string;
  templateName: string;
  /** Read from the latest inspection. */
  status: GateStatus;
  inspections: GateInspection[];
}

export type ReworkStatus =
  | "OPEN"
  | "APPROVED"
  | "IN_PROGRESS"
  | "AWAITING_INSPECTION"
  | "CLOSED"
  | "CANCELLED";

export interface ReworkSummary {
  id: string;
  reworkNumber: string;
  workOrderId: string;
  workOrderNumber: string;
  productionBatchId: string;
  batchNumber: string | null;
  productCode: string | null;
  productName: string | null;
  operationId: string | null;
  operationSequence: number | null;
  ncrId: string | null;
  ncrNumber: string | null;
  quantity: string;
  uomId: string;
  status: ReworkStatus;
  finalDisposition: string | null;
  createdAt: string;
}

export interface ReworkDetail {
  rework: ReworkSummary;
  reason: string;
  instructions: string | null;
  statusReason: string | null;
  sourceInspectionId: string | null;
  sourceInspectionNumber: string | null;
  approvedBy: string | null;
  approvedByName: string | null;
  approvedAt: string | null;
  startedAt: string | null;
  completedAt: string | null;
  reworkedQuantity: string | null;
  scrappedQuantity: string | null;
  reinspection: GateInspection | null;
  closedAt: string | null;
  steps: {
    id: string;
    sequence: number;
    description: string;
    workCenterId: string | null;
    workCenterCode: string | null;
    completedBy: string | null;
    completedByName: string | null;
    completedAt: string | null;
    note: string | null;
  }[];
  history: {
    fromStatus: ReworkStatus | null;
    toStatus: ReworkStatus;
    reason: string | null;
    changedBy: string | null;
    changedByName: string | null;
    changedAt: string;
  }[];
  /** The viewer raised it and approval is separated, so someone else approves it. */
  othersMustApprove: boolean;
  /** The batch is completed, so a final inspection can check it. */
  batchCompleted: boolean;
}

export interface WorkOrderQuality {
  batchId: string | null;
  batchNumber: string | null;
  batchStatus: string | null;
  onHold: boolean;
  gates: QualityGate[];
  /** Empty without permission to see NCRs. */
  ncrs: {
    id: string;
    ncrNumber: string;
    title: string;
    status: string;
    severity: string;
  }[];
  capas: {
    id: string;
    capaNumber: string;
    title: string;
    status: string;
    ncrId: string;
  }[];
  reworkOrders: ReworkSummary[];
  rejected: {
    rejected: string;
    toRework: string;
    scrapped: string;
    inRework: string;
    reworkedAccepted: string;
  };
  /** What completion waits for. */
  unresolved: string[];
}

/** A material line at receipt: what the received quantity needed against what was issued. */
export interface MaterialVariance {
  lineNumber: number;
  componentCode: string;
  componentName: string;
  uomId: string;
  expected: string;
  issued: string;
  difference: string;
  percent: string | null;
  /** Further off than the organisation's material variance tolerance. */
  outside: boolean;
}

export interface FinishedGoodsReceipt {
  id: string;
  quantity: string;
  orderedQuantity: string;
  expectedQuantity: string | null;
  rejectedQuantity: string;
  scrapQuantity: string;
  reworkedQuantity: string;
  shortReason: string | null;
  varianceReason: string | null;
  materials: MaterialVariance[];
  serialCount: number;
  receivedBy: string | null;
  receivedByName: string | null;
  receivedAt: string;
}

/** Receiving a work order's finished goods and closing it. */
export interface WorkOrderCompletion {
  orderedQuantity: string;
  /** What the operations turned out good, with accepted rework; null without operations. */
  expectedQuantity: string | null;
  rejectedQuantity: string;
  scrapQuantity: string;
  reworkedQuantity: string;
  serialsRequired: boolean;
  materials: MaterialVariance[];
  receiveBlockers: string[];
  receipt: FinishedGoodsReceipt | null;
  closeBlockers: string[];
  /** How the order closes, or closed, once received. */
  closesAs: "COMPLETED" | "PARTIALLY_COMPLETED" | null;
  completedAt: string | null;
  completedByName: string | null;
  /** What the product expects of what was ordered, in percent; null when anything will do. */
  yieldMin: string | null;
  yieldMax: string | null;
}

/** How a batch was made, when a work order made it. */
export interface ProductionRecord {
  workOrderId: string;
  workOrderNumber: string;
  status: WorkOrderStatus;
  definitionKind: "BOM" | "RECIPE" | null;
  definitionRevision: number | null;
  routingRevision: number | null;
  operations: {
    sequence: number;
    name: string;
    workCenterCode: string | null;
    status: string;
    operators: string[];
    machines: string[];
    startedAt: string | null;
    completedAt: string | null;
    goodQuantity: string;
    rejectedQuantity: string;
    scrapQuantity: string;
  }[];
  gates: string[];
  reworkOrders: string[];
  receipt: FinishedGoodsReceipt | null;
}

export type DowntimeSource = "SHOP_FLOOR" | "MACHINE" | "MANUAL";

export interface DowntimeRecord {
  id: string;
  facilityId: string;
  facilityCode: string | null;
  workCenterId: string;
  workCenterCode: string | null;
  machineId: string | null;
  machineCode: string | null;
  workOrderId: string | null;
  workOrderNumber: string | null;
  operationId: string | null;
  operationSequence: number | null;
  source: DowntimeSource;
  category: LossCategory;
  planned: boolean;
  startedAt: string;
  endedAt: string | null;
  minutes: string;
  reason: string;
  responsibleDepartmentId: string | null;
  /** The department's name as it was when chosen. */
  responsibleDepartment: string | null;
  comments: string | null;
  recordedByName: string | null;
  endedByName: string | null;
}

/** A department named with its facility, for choosing one from several plants at once. */
export interface DepartmentOption {
  id: string;
  facilityId: string;
  facilityCode: string | null;
  code: string;
  name: string;
}

export type DowntimeGroupBy =
  | "MACHINE"
  | "WORK_CENTER"
  | "PRODUCTION_LINE"
  | "FACILITY"
  | "CATEGORY"
  | "DEPARTMENT";

export interface DowntimeSummaryRow {
  key: string;
  label: string;
  stops: number;
  minutes: string;
  plannedMinutes: string;
  unplannedMinutes: string;
}

export interface DowntimeSummary {
  from: string;
  to: string;
  timezone: string;
  groupBy: DowntimeGroupBy;
  rows: DowntimeSummaryRow[];
  totalMinutes: string;
  plannedMinutes: string;
  unplannedMinutes: string;
}

export interface DayLoad {
  date: string;
  capacityMinutes: string;
  plannedDowntimeMinutes: string;
  loadMinutes: string;
  overloaded: boolean;
}

export interface CentreLoad {
  id: string;
  code: string;
  name: string;
  units: number;
  days: DayLoad[];
}

export interface ScheduledOrder {
  id: string;
  workOrderNumber: string;
  productCode: string;
  status: WorkOrderStatus;
  priority: WorkOrderPriority;
  plannedStart: string;
  plannedEnd: string;
  remainingMinutes: string;
  warnings: string[];
}

export interface SchedulingConflict {
  workCenterId: string;
  workCenterCode: string;
  date: string;
  capacityMinutes: string;
  loadMinutes: string;
  workOrderNumbers: string[];
}

export interface SchedulingBoard {
  facilityId: string;
  from: string;
  to: string;
  timezone: string;
  shiftsDefined: boolean;
  workCenters: CentreLoad[];
  orders: ScheduledOrder[];
  conflicts: SchedulingConflict[];
}

/** Money as text, in the organisation's currency; null when it is not known. */
export interface CostTotals {
  material: string | null;
  labour: string | null;
  machine: string | null;
  overhead: string | null;
  scrap: string | null;
  rework: string | null;
  total: string | null;
  unit: string | null;
}

export interface WorkOrderCost {
  workOrderId: string;
  workOrderNumber: string;
  status: WorkOrderStatus;
  currency: string;
  orderedQuantity: string;
  receivedQuantity: string;
  materials: {
    lineNumber: number;
    componentCode: string;
    componentName: string;
    uomId: string;
    plannedQuantity: string;
    plannedCost: string | null;
    issuedQuantity: string;
    actualCost: string | null;
  }[];
  operations: {
    sequence: number;
    name: string;
    workCenterCode: string;
    plannedHours: string;
    actualHours: string;
    plannedCost: string | null;
    actualCost: string | null;
  }[];
  planned: CostTotals;
  actual: CostTotals;
  complete: boolean;
  missing: string[];
}

export interface CostSummary {
  from: string;
  to: string;
  currency: string;
  orders: {
    workOrderId: string;
    workOrderNumber: string;
    productCode: string;
    status: WorkOrderStatus;
    completedAt: string | null;
    orderedQuantity: string;
    receivedQuantity: string;
    plannedTotal: string | null;
    actualTotal: string | null;
    plannedUnit: string | null;
    actualUnit: string | null;
    complete: boolean;
  }[];
  plannedTotal: string | null;
  actualTotal: string | null;
  complete: boolean;
}

export interface ProductOutput {
  productId: string;
  productCode: string;
  productName: string;
  uomId: string;
  ordered: string | null;
  received: string | null;
  orders: number;
}

export interface MachineOee {
  machineId: string | null;
  machineCode: string | null;
  workCenterCode: string | null;
  shiftMinutes: string | null;
  plannedDowntimeMinutes: string | null;
  plannedProductionMinutes: string | null;
  runningMinutes: string | null;
  /** Of the running minutes, those spent setting up: lost availability. */
  setupMinutes: string | null;
  unplannedDowntimeMinutes: string | null;
  utilisation: string | null;
  availability: string | null;
  performance: string | null;
  quality: string | null;
  oee: string | null;
  notes: string[];
}

export interface ProductionAnalytics {
  from: string;
  to: string;
  timezone: string;
  facilityId: string | null;
  production: ProductOutput[];
  plannedVersusActual: ProductOutput[];
  ordersCompleted: number;
  ordersPartiallyCompleted: number;
  ordersOnTime: number;
  workOrderStatus: { status: WorkOrderStatus; count: number }[];
  quality: {
    processed: string;
    good: string;
    rejected: string;
    scrap: string;
    rework: string;
    rejectionRate: string | null;
    scrapRate: string | null;
    reworkRate: string | null;
    /** The quantities per unit they were reported in. With more than one, the totals above mix units. */
    byUnit?: {
      uomId: string | null;
      processed: string;
      good: string;
      rejected: string;
      scrap: string;
      rework: string;
    }[];
  };
  efficiency: {
    operations: number;
    plannedMinutes: string;
    actualMinutes: string;
    percent: string | null;
  };
  materialVariance: {
    receipts: number;
    lines: number;
    linesOutside: number;
    averageAbsolutePercent: string | null;
  };
  machines: MachineOee[];
  overall: MachineOee;
  downtimeByCategory: DowntimeSummaryRow[];
  /** Absent for those who may not see production cost. */
  cost?: CostSummary | null;
}

/** Part of a lot or batch on a stock transfer, and what it became at the other plant once received. */
export interface TransferLine {
  kind: "LOT" | "BATCH";
  sourceId: string;
  sourceNumber: string;
  itemCode: string;
  itemName: string;
  quantity: string;
  uomId: string;
  receivedId: string | null;
  receivedNumber: string | null;
  unit: string | null;
  entered: string | null;
}

export interface StockTransfer {
  id: string;
  transferNumber: string;
  fromFacilityId: string;
  fromFacilityName: string;
  toFacilityId: string;
  toFacilityName: string;
  status: "IN_TRANSIT" | "RECEIVED" | "CANCELLED";
  sentOn: string;
  receivedOn: string | null;
  note: string | null;
  cancelReason: string | null;
  createdAt: string;
  items: TransferLine[];
}

export interface RefundView {
  id: string;
  provider: "RAZORPAY" | "CASHFREE" | "MANUAL";
  reference: string;
  amount: number;
  status: "PENDING" | "SUCCEEDED" | "FAILED";
  failureReason: string | null;
  refundedOn: string | null;
}

/** Takes back part or all of a paid invoice, with its GST, and the refund that went with it. */
export interface CreditNote {
  id: string;
  creditNoteNumber: string;
  invoiceId: string;
  invoiceNumber: string;
  amount: number;
  taxAmount: number;
  total: number;
  reason: string;
  issuedOn: string;
  endsAccess: boolean;
  refund: RefundView | null;
}

/** What an invoice would be, before it is raised. */
export interface InvoicePreview {
  listPrice: number;
  credit: number;
  creditNote: string | null;
  extraDays: number;
  amount: number;
  taxAmount: number;
  total: number;
  /** The open invoice it would replace. */
  replaces: string | null;
}

/** A payment the gateway took that no invoice could take. */
export interface UnappliedPayment {
  tenantId: string;
  organisation: string;
  orderId: string;
  gatewayOrderId: string;
  invoiceNumber: string;
  /** What Razorpay said came in, or null when it has not said. */
  amount: number | null;
  currency: string | null;
  since: string;
  /** Waiting for a decision, or refunded and waiting for Razorpay to confirm it. */
  status: "NEEDS_REVIEW" | "REFUND_PENDING";
  /** How its latest refund stands, if it has one. A failed one leaves it to review again. */
  /** Why it is waiting. */
  reason: string | null;
  /** References of payments recorded by hand on the invoice it was for. */
  paidByHand: string | null;
  refundStatus: "PENDING" | "SUCCEEDED" | "FAILED" | null;
  refundFailure: string | null;
}

/** A report exported to Excel in the background, for the person who asked. */
export interface ReportExport {
  id: string;
  report: string;
  title: string;
  from: string;
  to: string;
  status: "QUEUED" | "RUNNING" | "READY" | "FAILED" | "EXPIRED";
  rowCount: number | null;
  truncated: boolean;
  sizeBytes: number | null;
  failure: string | null;
  requestedAt: string;
  expiresAt: string | null;
}

/** "1 {unitCode} = {factor} of the item's own unit", for one material or product. */
export interface UnitConversion {
  id: string;
  uomId: string;
  unitCode: string;
  factor: string;
}

/** A material's or product's own unit, its conversions, and every unit its quantities may be entered in. */
export interface ItemUnits {
  stockUnitId: string;
  conversions: UnitConversion[];
  enterableUnitIds: string[];
}

/** The Control Center's first page. A part is null when the reader may not read what it counts everywhere. */
export interface ControlCenterOverview {
  customers: {
    organisations: number;
    active: number;
    trials: number;
    grace: number;
    readOnly: number;
  } | null;
  billing: {
    unpaidInvoices: number;
    unpaid: number;
    overdueInvoices: number;
  } | null;
  support: {
    open: number;
    inProgress: number;
    waitingForCustomer: number;
  } | null;
  people: {
    employees: number;
    onProbation: number;
    onLeave: number;
    onNotice: number;
    unplaced: number;
    joinedThisMonth: number;
    leftThisMonth: number;
    departments: { id: string; name: string; count: number }[];
  } | null;
  organisation: {
    departments: number;
    departmentsWithoutHead: number;
    teams: number;
    teamsWithoutLead: number;
  } | null;
  access: {
    roles: number;
    inactiveRoles: number;
    unusedRoles: number;
    permissions: number;
  } | null;
  security: {
    operators: number;
    withoutAuthenticator: number;
    openInvitations: number;
    changesThisWeek: number;
  } | null;
}

export type TaskPriority = "LOW" | "MEDIUM" | "HIGH" | "URGENT";
export type StateCategory = "OPEN" | "ACTIVE" | "DONE" | "CANCELLED";

export interface TaskEntry {
  id: string;
  number: string;
  title: string;
  priority: TaskPriority;
  stateName: string;
  stateCategory: StateCategory;
  workflowName: string;
  departmentName: string | null;
  teamName: string | null;
  dueOn: string | null;
  assignees: string[];
  createdByName: string;
  updatedAt: string;
}

export interface Task {
  id: string;
  number: string;
  title: string;
  description: string | null;
  priority: TaskPriority;
  workflowId: string;
  workflowName: string;
  stateId: string;
  stateName: string;
  stateCategory: StateCategory;
  departmentId: string | null;
  departmentName: string | null;
  teamId: string | null;
  teamName: string | null;
  dueOn: string | null;
  createdById: string;
  createdByName: string;
  createdAt: string;
  updatedAt: string;
  closedAt: string | null;
  version: number;
  /** VIEW, WORK (they started it or have it) or MANAGE. */
  access: "VIEW" | "WORK" | "MANAGE";
  mayAssign: boolean;
  assignees: { id: string; name: string; since: string }[];
  nextStates: TaskNextState[];
  /** A move asked for and waiting for approval; while it waits the task makes no other move. */
  pendingMove: PendingMove | null;
}

/** A move the task can make from where it is, and what it needs. `allowed`: whether the reader holds its permission. */
export interface TaskNextState {
  id: string;
  name: string;
  category: StateCategory;
  permission: string | null;
  noteRequired: boolean;
  approvalRule: string | null;
  allowed: boolean;
}

export interface PendingMove {
  stateName: string;
  requestId: string;
  requestNumber: string;
  requestedBy: string;
  requestedAt: string;
  note: string | null;
  mine: boolean;
}

/** A task on a board, with the version a move from the board is made against. */
export interface BoardCard {
  id: string;
  number: string;
  title: string;
  priority: TaskPriority;
  stateId: string;
  dueOn: string | null;
  assignees: string[];
  departmentName: string | null;
  version: number;
  /** The state a move waiting for approval would take it to. */
  waitingFor: string | null;
  closedAt: string | null;
}

export interface TaskBoard {
  workflow: Workflow;
  cards: BoardCard[];
  truncated: boolean;
}

export interface TaskComment {
  id: string;
  author: string;
  body: string;
  createdAt: string;
}

export interface TaskFile {
  id: string;
  fileName: string;
  contentType: string;
  sizeBytes: number;
  uploadedBy: string;
  uploadedAt: string;
  removable: boolean;
}

export interface TaskActivity {
  id: number;
  kind:
    | "CREATED"
    | "CHANGED"
    | "MOVED"
    | "ASSIGNED"
    | "COMMENTED"
    | "FILE_ADDED"
    | "FILE_REMOVED"
    | "MOVE_REQUESTED"
    | "MOVE_REFUSED"
    | "MOVE_WITHDRAWN"
    | "MOVE_LAPSED";
  actor: string;
  before: Record<string, unknown> | null;
  after: Record<string, unknown> | null;
  occurredAt: string;
}

export interface PersonOption {
  id: string;
  fullName: string;
  departmentName: string | null;
}

export interface WorkflowState {
  id?: string;
  code: string;
  name: string;
  category: StateCategory;
  initial: boolean;
  tasks?: number;
  next: string[];
  /** Holders of this permission, reaching a task's department or team, are told when it arrives here. */
  notifyPermission?: string | null;
  /** What the moves out of this state need, for those that need anything. */
  rules?: MoveRule[];
}

export interface MoveRule {
  to: string;
  permission: string | null;
  noteRequired: boolean;
  approvalRuleId: string | null;
  approvalRuleName?: string | null;
}

export interface WorkflowPermission {
  code: string;
  area: string;
  description: string;
  scopable: boolean;
}

export interface Workflow {
  id: string;
  code: string;
  name: string;
  description: string | null;
  departmentId: string | null;
  departmentName: string | null;
  isDefault: boolean;
  active: boolean;
  version: number;
  tasks: number;
  states: WorkflowState[];
}

/** A department, or one of its teams when `teamId` is set. */
export interface TaskPlace {
  departmentId: string;
  departmentName: string;
  teamId: string | null;
  teamName: string | null;
}

export type ApprovalStatus = "PENDING" | "APPROVED" | "REJECTED" | "WITHDRAWN";

export interface ApprovalEntry {
  id: string;
  number: string;
  title: string;
  ruleName: string;
  status: ApprovalStatus;
  departmentName: string | null;
  teamName: string | null;
  requestedByName: string;
  approvals: number;
  approvalsNeeded: number;
  createdAt: string;
  decidedAt: string | null;
}

export interface Approval {
  id: string;
  number: string;
  title: string;
  details: string | null;
  ruleId: string;
  ruleName: string;
  approverPermission: string;
  approvalsNeeded: number;
  selfApproval: boolean;
  status: ApprovalStatus;
  departmentId: string | null;
  departmentName: string | null;
  teamId: string | null;
  teamName: string | null;
  requestedBy: string;
  requestedByName: string;
  createdAt: string;
  decidedAt: string | null;
  /** VIEW, ASKED (whoever asked) or DECIDE (theirs to decide). */
  access: "VIEW" | "ASKED" | "DECIDE";
  mayDecide: boolean;
  mayWithdraw: boolean;
  actions: {
    action: "APPROVED" | "REJECTED" | "WITHDRAWN";
    actor: string;
    note: string | null;
    actedAt: string;
  }[];
  escalations: {
    escalatedTo: string | null;
    escalatedAt: string;
    acknowledgedAt: string | null;
  }[];
}

export interface ApprovalRule {
  id: string;
  code: string;
  name: string;
  description: string | null;
  departmentId: string | null;
  departmentName: string | null;
  approverPermission: string;
  approvalsNeeded: number;
  selfApproval: boolean;
  active: boolean;
  version: number;
  requests: number;
  /** False for rules only a record asks for, such as a discount. */
  askedDirectly: boolean;
}

export interface ApproverPermission {
  code: string;
  area: string;
  description: string;
  scopable: boolean;
}

export interface EscalationRule {
  id: string;
  subject: "APPROVAL" | "TASK";
  departmentId: string | null;
  departmentName: string | null;
  afterHours: number;
  /** Hours an escalation may wait to be seen before it goes a level up; null never. */
  againAfterHours: number | null;
  active: boolean;
  version: number;
  escalations: number;
}

export interface Escalation {
  id: string;
  subject: "APPROVAL" | "TASK" | "TICKET";
  requestId: string | null;
  taskId: string | null;
  ticketId: string | null;
  number: string;
  title: string;
  /** 1 when first escalated; 2 and 3 when the one before was not seen in time. */
  level: number;
  waitingOnName: string | null;
  escalatedToName: string | null;
  escalatedAt: string;
  acknowledgedAt: string | null;
  acknowledgedByName: string | null;
  mayAcknowledge: boolean;
}

export interface EscalationNote {
  escalatedTo: string | null;
  escalatedAt: string;
  acknowledgedAt: string | null;
}

export interface ControlCenterNotification {
  id: string;
  type: string;
  title: string;
  body: string | null;
  link: string | null;
  createdAt: string;
  read: boolean;
}

export interface ControlCenterNotificationPreference {
  type: string;
  name: string;
  description: string;
  emailEnabled: boolean;
}

export interface SupportSla {
  firstResponseDue: string | null;
  firstRespondedAt: string | null;
  firstResponseBreached: boolean;
  resolutionDue: string;
  resolvedAt: string | null;
  resolutionBreached: boolean;
  paused: boolean;
}

export interface SupportDeskEntry {
  id: string;
  number: string;
  tenantId: string;
  organisation: string;
  subject: string;
  status: string;
  raisedByCustomer: boolean;
  category: string;
  categoryName: string;
  priority: string;
  severity: string;
  triaged: boolean;
  assigneeId: string | null;
  assigneeName: string | null;
  sla: SupportSla;
  updatedAt: string;
}

export interface SupportDeskTicket extends SupportDeskEntry {
  openedBy: string;
  createdAt: string;
  version: number;
  detailsVersion: number;
}

export interface SupportActivity {
  kind: string;
  actor: string | null;
  detail: Record<string, unknown>;
  createdAt: string;
}

export interface SupportAssignee {
  id: string;
  fullName: string;
  openTickets: number;
  me: boolean;
}

export interface SlaPolicy {
  priority: string;
  firstResponseMinutes: number;
  resolutionMinutes: number;
  /** Warn whoever has the ticket once this share of a target's working time is used. */
  warnPercent: number;
  /** Working minutes after a miss before it is escalated; null never. */
  escalateAfterMinutes: number | null;
  /** Hours an escalation may wait to be seen before it goes a level up; null never. */
  escalateAgainHours: number | null;
  version: number;
  updatedAt: string;
}

export interface WorkingDay {
  weekday: number;
  opens: string;
  closes: string;
}

export interface SupportHoliday {
  date: string;
  name: string;
}

export interface SalesLead {
  id: string;
  number: string;
  company: string;
  contactName: string | null;
  email: string | null;
  phone: string | null;
  source: string;
  status: string;
  notes: string | null;
  tenantId: string | null;
  organisation: string | null;
  ownerId: string;
  ownerName: string;
  opportunityId: string | null;
  createdAt: string;
  updatedAt: string;
  version: number;
}

export interface SalesOpportunity {
  id: string;
  number: string;
  name: string;
  company: string;
  leadId: string | null;
  leadNumber: string | null;
  tenantId: string | null;
  organisation: string | null;
  stage: string;
  value: number;
  expectedCloseOn: string | null;
  lostReason: string | null;
  closedAt: string | null;
  ownerId: string;
  ownerName: string;
  proposals: number;
  createdAt: string;
  updatedAt: string;
  version: number;
}

export interface SalesStage {
  stage: string;
  deals: number;
  value: number;
}

export interface SalesActivity {
  id: string;
  kind: string;
  body: string;
  occurredAt: string;
  author: string;
}

export interface SalesPerson {
  id: string;
  fullName: string;
  me: boolean;
}

export interface SalesPlan {
  code: string;
  name: string;
  monthlyPrice: number | null;
  annualPrice: number | null;
}

export interface ProposalApproval {
  requestId: string;
  number: string;
  ruleName: string;
  status: string;
  decidedAt: string | null;
}

export interface SalesProposal {
  id: string;
  number: string;
  opportunityId: string;
  opportunityNumber: string;
  opportunityName: string;
  company: string;
  planCode: string;
  planName: string;
  billingPeriod: "MONTHLY" | "ANNUAL";
  listPrice: number;
  discountPercent: number;
  netPrice: number;
  validUntil: string | null;
  notes: string | null;
  status: string;
  submittedAt: string | null;
  createdBy: string;
  createdAt: string;
  updatedAt: string;
  version: number;
  approvals: ProposalApproval[];
}

export interface DiscountLimit {
  ruleId: string;
  ruleCode: string;
  ruleName: string;
  approverPermission: string;
  abovePercent: number;
  version: number;
}

export interface HrRecord {
  employeeId: string;
  fullName: string;
  dateOfBirth: string | null;
  personalEmail: string | null;
  personalPhone: string | null;
  address: string | null;
  emergencyContactName: string | null;
  emergencyContactPhone: string | null;
  version: number;
  updatedAt: string | null;
  /** False for HR who may not read pay: the pay fields are then null. */
  payVisible: boolean;
  payGrade: string | null;
  annualCtc: number | null;
  payVersion: number | null;
  editable: boolean;
  payEditable: boolean;
}

export interface HrDocument {
  id: string;
  kind: string;
  fileName: string;
  contentType: string;
  sizeBytes: number;
  uploadedBy: string;
  uploadedAt: string;
}

export interface HrHoliday {
  date: string;
  name: string;
}

export interface LeaveType {
  code: string;
  name: string;
  annualDays: number | null;
  paid: boolean;
  active: boolean;
  position: number;
  version: number;
}

export interface LeaveBalance {
  leaveType: string;
  name: string;
  paid: boolean;
  entitled: number | null;
  adjusted: number;
  taken: number;
  pending: number;
  remaining: number | null;
}

export interface LeaveRequestEntry {
  id: string;
  number: string;
  employeeId: string;
  employeeName: string;
  leaveType: string;
  leaveTypeName: string;
  startsOn: string;
  endsOn: string;
  halfDay: boolean;
  days: number;
  reason: string | null;
  status: string;
  approverId: string | null;
  approverName: string | null;
  decidedBy: string | null;
  decidedAt: string | null;
  decisionNote: string | null;
  createdAt: string;
  version: number;
  decidable: boolean;
}

export interface AttendanceDay {
  day: string;
  kind: string;
  checkedInAt: string | null;
  checkedOutAt: string | null;
  workedMinutes: number | null;
  corrected: boolean;
  correctedReason: string | null;
  leaveNumber: string | null;
  holiday: string | null;
  version: number | null;
}

export interface HrRole {
  code: string;
  name: string;
  held: boolean;
  changeable: boolean;
}

export interface SecurityIncident {
  id: string;
  number: string;
  title: string;
  description: string;
  category: string;
  severity: string;
  status: string;
  organisationId: string | null;
  organisation: string | null;
  detectedAt: string;
  containedAt: string | null;
  resolvedAt: string | null;
  closedAt: string | null;
  rootCause: string | null;
  lessons: string | null;
  reportedBy: string;
  reportedByName: string;
  ownerId: string | null;
  ownerName: string | null;
  createdAt: string;
  updatedAt: string;
  version: number;
}

export interface SecurityActivity {
  kind: string;
  body: string;
  actor: string | null;
  createdAt: string;
}

export interface Vulnerability {
  id: string;
  number: string;
  title: string;
  description: string | null;
  severity: string;
  cvss: number | null;
  asset: string;
  source: string;
  status: string;
  foundOn: string;
  dueOn: string;
  overdue: boolean;
  fixedAt: string | null;
  fixNote: string | null;
  ownerId: string | null;
  ownerName: string | null;
  reportedByName: string;
  exceptionStatus: string | null;
  exceptionExpiresOn: string | null;
  createdAt: string;
  version: number;
}

export interface VulnerabilityPolicy {
  severity: string;
  fixDays: number;
  version: number;
}

export interface SecurityPerson {
  id: string;
  fullName: string;
  me: boolean;
}

export interface SignIn {
  id: string;
  userId: string | null;
  email: string;
  outcome: string;
  secondFactor: boolean;
  lockedAccount: boolean;
  address: string;
  device: string;
  operator: boolean;
  occurredAt: string;
}

export interface SignInAlert {
  id: string;
  number: string;
  rule: string;
  userId: string | null;
  email: string | null;
  address: string;
  device: string | null;
  detail: string;
  status: string;
  note: string | null;
  incidentId: string | null;
  incidentNumber: string | null;
  decidedBy: string | null;
  decidedAt: string | null;
  createdAt: string;
  version: number;
}

/** Never anything of an organisation's data: only how many the account belongs to. */
export interface SignInAccount {
  id: string;
  email: string;
  status: string;
  operator: boolean;
  organisations: number;
  secondFactor: boolean;
  lastSignIn: string | null;
  sessions: number;
  sessionsEndedAt: string | null;
}

export interface SignInAlertDetail {
  alert: SignInAlert;
  account: SignInAccount | null;
  recent: SignIn[];
}

export interface SignInSettings {
  retentionDays: number;
  stuffingAccounts: number;
  stuffingMinutes: number;
  version: number;
}

export interface AccessReview {
  id: string;
  number: string;
  name: string;
  status: string;
  dueOn: string | null;
  startedBy: string;
  startedAt: string;
  closedAt: string | null;
  items: number;
  decided: number;
  revoked: number;
}

export interface AccessReviewItem {
  id: string;
  employeeId: string;
  employeeName: string;
  department: string | null;
  roleCode: string;
  roleName: string;
  scope: string;
  grantedAt: string | null;
  decision: string | null;
  note: string | null;
  decidedBy: string | null;
  decidedAt: string | null;
  decidable: boolean;
  revocable: boolean;
}

export interface Opening {
  id: string;
  number: string;
  title: string;
  description: string | null;
  departmentId: string;
  department: string;
  hiringManagerId: string | null;
  hiringManager: string | null;
  headcount: number;
  hired: number;
  budgetMin: number | null;
  budgetMax: number;
  status: string;
  requestId: string | null;
  raisedBy: string;
  closedAt: string | null;
  closeNote: string | null;
  candidates: number;
  activeCandidates: number;
  createdAt: string;
  version: number;
}

export interface Candidate {
  id: string;
  number: string;
  openingId: string;
  openingNumber: string;
  openingTitle: string;
  fullName: string | null;
  email: string | null;
  phone: string | null;
  source: string;
  referredBy: string | null;
  referredByName: string | null;
  notes: string | null;
  stage: string;
  stageChangedAt: string;
  closedAt: string | null;
  closeReason: string | null;
  resumeFileName: string | null;
  resumeSizeBytes: number | null;
  employeeId: string | null;
  erasedAt: string | null;
  addedBy: string;
  createdAt: string;
  version: number;
}

export interface PanelSeat {
  employeeId: string;
  employeeName: string;
  rating: number | null;
  recommendation: string | null;
  notes: string | null;
  submittedAt: string | null;
  me: boolean;
  hidden: boolean;
}

export interface Interview {
  id: string;
  round: string;
  mode: string;
  scheduledAt: string;
  durationMinutes: number;
  status: string;
  version: number;
  panel: PanelSeat[];
}

export interface JobOffer {
  id: string;
  annualCtc: number;
  joinsOn: string;
  status: string;
  requestId: string | null;
  madeBy: string;
  settledAt: string | null;
  createdAt: string;
  version: number;
  aboveBudget: boolean;
}

export interface CandidateDetail {
  candidate: Candidate;
  interviews: Interview[];
  offers: JobOffer[];
  activity: { body: string; actor: string | null; createdAt: string }[];
}

export interface MyInterview {
  id: string;
  candidateId: string;
  candidateNumber: string;
  candidateName: string | null;
  openingTitle: string;
  round: string;
  mode: string;
  scheduledAt: string;
  durationMinutes: number;
  status: string;
  submitted: boolean;
}

export interface RecruitmentPerson {
  id: string;
  fullName: string;
  department: string | null;
}

/** Title and text are the published version's, or the draft's before it was first published. */
export interface KbArticle {
  id: string;
  number: string;
  title: string;
  summary: string | null;
  body: string;
  audience: string;
  category: string;
  categoryName: string;
  status: string;
  revision: number | null;
  publishedAt: string | null;
  workingStatus: string | null;
  workingRevision: number | null;
  ownerId: string | null;
  ownerName: string | null;
  reviewMonths: number;
  reviewDueOn: string | null;
  retiredAt: string | null;
  retiredNote: string | null;
  tickets: number;
  createdAt: string;
  updatedAt: string;
  version: number;
  /** The reader owns it, and so says when it has been reviewed. */
  owned: boolean;
}

export interface KbVersion {
  id: string;
  revision: number;
  title: string;
  summary: string | null;
  body: string;
  audience: string;
  category: string;
  status: string;
  startedBy: string;
  editedBy: string;
  submittedAt: string | null;
  decidedBy: string | null;
  decidedAt: string | null;
  decisionNote: string | null;
  publishedAt: string | null;
  updatedAt: string;
  mine: boolean;
}

export interface KbArticleDetail {
  article: KbArticle;
  versions: KbVersion[];
}

export interface KbTicketArticle {
  id: string;
  number: string;
  title: string;
  summary: string | null;
  audience: string;
  categoryName: string;
  linked: boolean;
  tickets: number;
}

export interface HelpArticle {
  id: string;
  number: string;
  title: string;
  summary: string | null;
  body: string | null;
  category: string;
  categoryName: string;
  publishedAt: string;
}

/** A promotion code. Plans and cycles are null for any. Mine: the reader wrote or changed it. */
export interface Promotion {
  id: string;
  number: string;
  code: string;
  description: string;
  percent: number;
  startsOn: string;
  endsOn: string | null;
  maxUses: number | null;
  uses: number;
  paidUses: number;
  discountGiven: number;
  planIds: string[] | null;
  planNames: string[] | null;
  cycles: string[] | null;
  status: string;
  createdBy: string;
  editedBy: string;
  submittedAt: string | null;
  decidedBy: string | null;
  decidedAt: string | null;
  decisionNote: string | null;
  liveAt: string | null;
  endedBy: string | null;
  endedAt: string | null;
  endedNote: string | null;
  mine: boolean;
  createdAt: string;
  updatedAt: string;
  version: number;
}

export interface PromotionRedemption {
  id: string;
  organisation: string;
  invoiceNumber: string;
  planName: string;
  listPrice: number;
  discount: number;
  invoiceStatus: string;
  createdAt: string;
}

export interface PromotionDetail {
  promotion: Promotion;
  redemptions: PromotionRedemption[];
}

export interface PromotionOffer {
  code: string;
  percent: number;
  planIds: string[] | null;
  cycles: string[] | null;
  endsOn: string | null;
}

export type DatasetColumnType =
  "TEXT" | "NUMBER" | "MONTH" | "DATE" | "BOOLEAN";

export interface DatasetColumn {
  name: string;
  label: string;
  type: DatasetColumnType;
  description: string;
}

/** A fixed set of columns over Control Center data, read only by roles it is opened to. */
export interface Dataset {
  code: string;
  name: string;
  description: string;
  grain: string;
  ownerPermission: string;
  /** The area of the permission whose holders decide who reads it. */
  ownerArea: string;
  readable: boolean;
  /** Whether the reader decides who reads it. */
  owns: boolean;
  columns: DatasetColumn[];
}

export type DatasetAccessStatus = "REQUESTED" | "OPEN" | "REFUSED" | "CLOSED";

export interface DatasetAccess {
  id: string;
  datasetCode: string;
  datasetName: string;
  roleId: string;
  roleCode: string;
  roleName: string;
  status: DatasetAccessStatus;
  requestedBy: string;
  requestReason: string;
  requestedAt: string;
  decidedBy: string | null;
  decidedAt: string | null;
  decisionNote: string | null;
  closedBy: string | null;
  closedAt: string | null;
  closedReason: string | null;
  mayDecide: boolean;
  mayClose: boolean;
  version: number;
}

export interface DatasetRole {
  id: string;
  code: string;
  name: string;
}

export type FilterOp =
  | "EQ"
  | "NE"
  | "GT"
  | "GTE"
  | "LT"
  | "LTE"
  | "CONTAINS"
  | "EMPTY"
  | "NOT_EMPTY"
  | "IN_SEGMENT"
  | "NOT_IN_SEGMENT";
export type MeasureFn = "COUNT" | "SUM" | "AVG" | "MIN" | "MAX";
export type ReportChart = "NONE" | "BAR" | "LINE";

export interface ReportFilter {
  column: string;
  op: FilterOp;
  value?: string | null;
}

export interface ReportDefinition {
  columns?: string[] | null;
  filters?: ReportFilter[] | null;
  groupBy?: string | null;
  measure?: { fn: MeasureFn; column?: string | null } | null;
  chart?: ReportChart | null;
  /** Months to forecast after the line of the dataset's months, 1 to 12. */
  forecastMonths?: number | null;
  /** A second column: each group's figure for each of its values. */
  splitBy?: string | null;
}

export interface SavedReport {
  id: string;
  number: string;
  name: string;
  description: string | null;
  datasetCode: string;
  datasetName: string;
  definition: ReportDefinition;
  shared: boolean;
  owner: string;
  mine: boolean;
  /** Whether its dataset is open to the reader, so that it can be run. */
  readable: boolean;
  createdAt: string;
  updatedAt: string;
  version: number;
}

export type ReportCell = string | number | boolean | null;

export interface DatasetReportResult {
  datasetCode: string;
  from: string;
  to: string;
  grouped: boolean;
  chart: ReportChart;
  columns: { name: string; label: string; type: DatasetColumnType }[];
  rows: ReportCell[][];
  /** The dataset's rows after the filters. */
  sourceRows: number;
  /** Only the first rows are shown; an export carries them all. */
  truncated: boolean;
  forecast: ReportForecast | null;
  /** A split report's chart: at most eight series, the last perhaps all the other values together. */
  series: ReportSeries[] | null;
  /** For the chart: a group, the index of its series, and the figure. */
  chartRows: [ReportCell, number, ReportCell][] | null;
}

export interface ReportSeries {
  value: ReportCell;
  other: boolean;
}

export interface ForecastPoint {
  month: string;
  value: number;
  low: number;
  high: number;
}

/** A straight-line trend over the report's complete months, with an 80% range. */
export interface ReportForecast {
  method: "LINEAR_TREND";
  months: number;
  /** Complete months the line is drawn through. */
  basedOn: number;
  firstMonth: string | null;
  lastMonth: string | null;
  points: ForecastPoint[];
  /** How far off the method was over the last three known months, as a share of them, in percent. */
  backtestError: number | null;
  /** The current month: shown, not used. */
  partialMonth: string | null;
  /** Why there is no forecast. */
  note: string | null;
}

/** A named group of organisations: in a month, those with a row of the dataset meeting every condition. */
export interface Segment {
  id: string;
  number: string;
  name: string;
  description: string | null;
  datasetCode: string;
  datasetName: string;
  conditions: ReportFilter[];
  shared: boolean;
  owner: string;
  mine: boolean;
  readable: boolean;
  createdAt: string;
  updatedAt: string;
  version: number;
}

export interface SegmentResult {
  datasetCode: string;
  from: string;
  to: string;
  month: string;
  sizes: { month: string; organisations: number }[];
  members: { organisation: string; rows: number }[];
}

export interface StageWeight {
  stage: string;
  weightPercent: number;
  version: number;
  updatedAt: string;
}

export interface AnalyticsExport {
  id: string;
  reportId: string | null;
  reportName: string | null;
  datasetCode: string;
  datasetName: string;
  from: string;
  to: string;
  exportedBy: string;
  reason: string;
  rows: number;
  fileName: string;
  createdAt: string;
  expiresAt: string;
  /** Whether its file can still be downloaded: for seven days. */
  available: boolean;
  mine: boolean;
}

export type ScheduleFrequency = "WEEKLY" | "MONTHLY";

/** A person's subscription to a report. Each run is an export of theirs. */
export interface ReportSchedule {
  id: string;
  reportId: string;
  reportNumber: string;
  reportName: string;
  datasetCode: string;
  datasetName: string;
  subscriber: string;
  mine: boolean;
  frequency: ScheduleFrequency;
  /** Complete months each run covers; one for a weekly run. */
  months: number;
  reason: string;
  status: "ACTIVE" | "PAUSED";
  pausedReason: string | null;
  pausedAt: string | null;
  nextRunAt: string;
  lastRunAt: string | null;
  lastExportId: string | null;
  createdAt: string;
  version: number;
}

/** Sales deals or recruitment candidates: the two pipelines with steps of their own. */
export type PipelineKind = "OPPORTUNITY" | "CANDIDATE";

/** A named step within one open status of a pipeline. */
export interface PipelineStage {
  id: string;
  pipeline: PipelineKind;
  status: string;
  name: string;
  position: number;
  active: boolean;
  version: number;
  /** How many records are at it now. */
  records: number;
}

/** Where one record is: its status, its step, and the steps of its status it could be put at. */
export interface RecordPlace {
  status: string;
  stageId: string | null;
  stageName: string | null;
  version: number;
  open: boolean;
  choices: { id: string; name: string }[];
}

export interface PipelineCard {
  id: string;
  number: string;
  title: string | null;
  /** A deal's company, or a candidate's opening. */
  detail: string | null;
  status: string;
  stageId: string | null;
  value: number | null;
  ownerName: string | null;
  since: string | null;
  version: number;
}

export interface PipelineBoardData {
  pipeline: PipelineKind;
  stages: PipelineStage[];
  cards: PipelineCard[];
  truncated: boolean;
}

/** A fixed measure of department performance. No department code: measured for every department and team. */
export interface PerformanceMeasure {
  code: string;
  departmentCode: string | null;
  name: string;
  description: string;
  unit: "COUNT" | "PERCENT" | "HOURS" | "DAYS" | "RUPEES";
  better: "HIGHER" | "LOWER";
}

/** A department as a whole (no team), or one of its teams, that the reader may see. */
export interface PerformanceUnit {
  departmentId: string;
  departmentCode: string;
  departmentName: string;
  teamId: string | null;
  teamName: string | null;
}

export interface PerformanceOverview {
  units: PerformanceUnit[];
  measures: PerformanceMeasure[];
}

/** One measure's figure for a month, "YYYY-MM". No value: nothing to measure. */
export interface PerformanceFigure {
  month: string;
  soFar: boolean;
  value: number | null;
  basis: number | null;
  /** The target it had, if any, and whether it was met: as recorded, or as it stands this month. */
  targetComparison: "AT_LEAST" | "AT_MOST" | null;
  targetValue: number | null;
  met: boolean | null;
}

/** A target set for a department and measure from a month on. NONE: no target from then. */
export interface PerformanceTarget {
  measureCode: string;
  comparison: "AT_LEAST" | "AT_MOST" | "NONE";
  value: number | null;
  fromMonth: string;
  setBy: string;
  setAt: string;
  reason: string;
}

export interface PerformanceScorecard {
  unit: PerformanceUnit;
  months: string[];
  lines: { measure: PerformanceMeasure; figures: PerformanceFigure[] }[];
}

/** Something still with an employee, to hand over before they leave. */
export interface OpenWork {
  kind:
    | "TASK"
    | "TICKET"
    | "LEAD"
    | "DEAL"
    | "VULNERABILITY"
    | "INCIDENT"
    | "OPENING"
    | "INTERVIEW"
    | "ESCALATION"
    | "ARTICLE"
    | "CUSTOMER_FOLLOW_UP";
  id: string;
  number: string | null;
  title: string | null;
  link: string;
  since: string;
}

/** A privileged role held for 90 days at a time, or waiting for a second Super Admin to approve it. */
export interface PrivilegedRoleItem {
  id: string | null;
  employeeId: string;
  employeeName: string;
  roleCode: string;
  roleName: string;
  scope: string;
  grantedAt: string | null;
  expiresAt: string | null;
  waitingKind: "GRANT" | "RENEW" | null;
  waitingApprovalId: string | null;
  waitingApproval: string | null;
}

/** An entry of the Control Center's own audit log. {@code actor} is "System" for what a job did. */
export interface ControlCenterAuditEntry {
  id: string;
  occurredAt: string;
  actor: string | null;
  action: string;
  department: string | null;
  entityType: string;
  entityId: string;
  before: Record<string, unknown> | null;
  after: Record<string, unknown> | null;
  reason: string;
  ipAddress: string | null;
  correlationId: string | null;
}

/** An export of the Control Center audit log; its file is kept for seven days. */
export interface AuditExport {
  id: string;
  filters: Record<string, string>;
  exportedBy: string;
  reason: string;
  rowCount: number;
  fileName: string;
  createdAt: string;
  expiresAt: string;
  available: boolean;
  mine: boolean;
}

export type HealthLevel = "HEALTHY" | "WATCH" | "AT_RISK";

/** A paying organisation's health, worked out each day, with the reasons and who follows it up. */
export interface CustomerHealth {
  tenantId: string;
  organisation: string;
  plan: string | null;
  level: HealthLevel;
  reasons: { code: string; label: string }[];
  levelSince: string;
  assessedAt: string;
  followUp: { employeeId: string; name: string; note: string | null; since: string } | null;
  version: number;
}

export interface CustomerHealthList {
  total: number;
  counts: { healthy: number; watch: number; atRisk: number };
  items: CustomerHealth[];
}

export interface FollowUpChoice {
  employeeId: string;
  name: string;
}

/** The customer's rating of their resolved request; it may be given or changed until changeUntil. */
export interface RequestRating {
  score: number | null;
  comment: string | null;
  ratedAt: string | null;
  changeUntil: string | null;
  canRate: boolean;
}

/** A customer's rating of a ticket, as Support sees it. */
export interface TicketRating {
  score: number;
  comment: string | null;
  ratedBy: string;
  ratedAt: string;
  changedAt: string;
}
