# API Contracts

Base path `/api/v1`. The running service is the source of truth for what exists: see `/v3/api-docs`.

**Implemented:** system info, health, authentication, organizations, users, roles, permissions and audit logs (Phases 1 and 2), and facilities, suppliers, materials, products, purchase orders, material receipts and attachments (Phase 3), inspection templates and inspections (Phase 4), notifications, invitations and account email (Phase 5), NCRs and CAPAs (Phase 6), production, dispatch and traceability (Phase 7), calibration and audits (8), analytics and reports (9), subscriptions (10), the Control Center (12) and manufacturing (13).

## Response envelope

Every response uses this shape. Implemented in `ApiResponse`.

```json
{ "success": true, "data": { }, "timestamp": "2026-10-31T04:00:00Z", "correlationId": "…" }
```

```json
{
  "success": false,
  "error": {
    "code": "VALIDATION_FAILED",
    "message": "Request validation failed",
    "violations": [{ "field": "name", "message": "must not be blank" }]
  },
  "timestamp": "2026-10-31T04:00:00Z",
  "correlationId": "…"
}
```

## Errors

| HTTP | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Fields or parameters are invalid; see `violations` |
| 400 | `MALFORMED_REQUEST` | The body cannot be parsed |
| 401 | `UNAUTHENTICATED` | Token missing, invalid or expired; membership no longer active |
| 401 | `INVALID_CREDENTIALS`, `INVALID_REFRESH_TOKEN` | Sign-in failed; session has ended |
| 403 | `FORBIDDEN` | Permission missing, within the caller's tenant |
| 403 | `NO_ACTIVE_MEMBERSHIP` | Valid account, but no active organisation |
| 404 | `RESOURCE_NOT_FOUND` | Not found, **or owned by another tenant** |
| 405, 415 | `METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE` | |
| 409 | `CONFLICT`, `CONCURRENT_MODIFICATION` | Duplicate data; stale `version` |
| 422 | `BUSINESS_RULE_VIOLATION` | Valid request refused by a rule, such as an illegal state transition |
| 422 | `RECALL_HOLD` | A dispatch includes goods under an open recall. Send `recallOverrideReason` (needs `RECALL_MANAGE`) to dispatch them anyway |
| 500 | `INTERNAL_ERROR` | Details only in logs, found with the correlation ID |

Codes are stable. Clients should branch on `code`, not on `message`.

## Lists

`GET /suppliers?page=0&size=25&sort=name,asc&status=APPROVED&q=steel`. `size` has a maximum of 100, and sort
fields are allow-listed per endpoint. `data` is a `PageResponse`:

```json
{ "items": [], "page": 0, "size": 25, "totalItems": 0, "totalPages": 0 }
```

## Conventions

- JSON in `camelCase`. Timestamps are ISO-8601 UTC; decimals are strings, to preserve precision.
- Mutable records return `version`, and updates must send it back.
- State changes are explicit action endpoints (`POST /ncrs/{id}/close`), never a writable `status` field.
- `DELETE` archives a record. Records referenced by quality history cannot be deleted.
- Archiving a product, material or facility returns `422` while production still uses it, and the message lists each use:
  - a product with an open work order, an approved BOM, recipe or routing in effect, or a BOM line that uses it as a
    component;
  - a material on a line of an approved BOM or recipe in effect, on an open work order, or with open reservations;
  - a facility with a work centre in use, an open work order or an open production plan.
- Products, materials, suppliers, facilities, work centres, inspection templates and audit checklists list archived
  records with `archived=true`, and `POST .../{id}/restore` brings one back (`204`; `422` when it is not archived). Restoring
  needs the permission that archiving needs, and is audited as `<RECORD>_RESTORED`. Codes stay unique across archived
  records, so a restore never clashes.
- Requests never carry a tenant ID.

## Authentication

| Method and path | Purpose |
|---|---|
| `POST /auth/register` | Create a user and organisation |
| `POST /auth/login` | Returns tokens and memberships |
| `POST /auth/refresh` | Rotates the refresh token. Reusing an old one more than 10 seconds later revokes the whole family; within 10 seconds it is treated as a parallel-request race |
| `POST /auth/logout` | Revokes the token family |
| `POST /auth/switch-tenant` | New token for another verified membership. An addition to the brief |
| `POST /auth/change-password` | Requires the current password and revokes all sessions. An addition to the brief |
| `PUT`, `DELETE /suppliers/categories/{id}` | Rename or delete. Delete is refused with `409` while any supplier holds it |
| `PUT`, `DELETE /product-categories/{id}` | Rename or delete. Delete is refused with `409` while any material or product holds it |
| `GET /subscription/payment-gateway` | Whether online payment is available, and in which mode |
| `POST /subscription/invoices/{id}/checkout` | Takes no body. Opens or continues a Razorpay order for the invoice's own total, with our reference as its receipt, and returns what Razorpay's checkout needs: `orderId` (ours), `gatewayOrderId` (Razorpay's), `keyId` (public), `amount` in paise, `currency`, `name`, `description`, `customerName`, `customerEmail` and `mode`. The order is reserved under the invoice's row lock first, so a second checkout at the same moment gets the same order, or `409` "A payment for this invoice is being started. Try again in a moment." while Razorpay is creating it. A reservation Razorpay turns out to hold, found by its receipt, is carried on; one it never created is set aside (`ABANDONED`) once the create call has plainly failed, or after two minutes. `409` while a payment no invoice could use waits for review |
| `POST /subscription/gateway-orders/{orderId}/confirm` | Asks Razorpay what happened and applies it, capturing a payment left authorised for the order's amount. Returns `CREATING`, `ACTIVE`, `PAID`, `NEEDS_REVIEW` or `ABANDONED`. A successful payment without an amount, or not in INR, is `NEEDS_REVIEW`; money reaching an abandoned order is still applied |
| `POST /public/webhooks/razorpay` | Razorpay only, checked by the `X-Razorpay-Signature` HMAC of the raw body with `RAZORPAY_WEBHOOK_SECRET`; `404` when no secret is set. Reach it through the web app at `/api/webhooks/razorpay`. A payment or order event makes ProductionOS ask Razorpay about that order; a refund event, which names our order in its notes and our refund in its receipt, makes it ask where that refund stands |
| `GET /subscription/credit-notes` | The organisation's credit notes, newest first, each with its refund |
| `GET /subscription/credit-notes/{id}/pdf` | The credit note as a PDF |
| `POST /platform/organisations/{tenantId}/invoices/{invoiceId}/credit-notes` | Billing operators, with step-up. Takes `amount` (before GST), `reason`, `refundBy` (`GATEWAY` or `BANK`), `reference` and `refundedOn` for a bank refund, and `endAccess`. `422` for an unpaid invoice, more than is left, a gateway refund of an invoice not paid through Razorpay, or ending a period that is not the current one; `409` for a bank reference already used. Above the refund limit it waits for a second person: `202` with `heldActionId`, `approvalId`, `approval` and `summary`; `409` when one already waits for the invoice |
| `GET /platform/organisations/{tenantId}/credit-notes`, `GET .../credit-notes/{id}/pdf` | The same, for an organisation |
| `POST /platform/organisations/{tenantId}/refunds/{refundId}/refresh` | Asks Razorpay where a pending refund stands. If Razorpay never received it, it is sent again under the same reference |
| `POST /platform/organisations/{tenantId}/refunds/{refundId}/retry` | Billing operators, with step-up. Takes `reason`, `refundBy` (`GATEWAY` or `BANK`), and `reference` and `refundedOn` for a bank refund. Makes a credit note's failed refund again; the failed one is kept |
| `GET /platform/organisations/{tenantId}/invoices/{invoiceId}/creditable` | What is left of a paid invoice to credit, before GST |
| `GET /platform/organisations/{tenantId}/invoice-preview` | Billing operators. `planId`, `cycle`, optional `amount`. What raising an invoice would bill: `listPrice`, `credit`, `creditNote`, `extraDays`, `amount`, `taxAmount`, `total` and the invoice it `replaces`. Changes nothing |
| `GET /platform/unapplied-payments` | Gateway orders in `NEEDS_REVIEW` or `REFUND_PENDING`, across organisations, each with `status`, and `refundStatus` and `refundFailure` for its latest refund |
| `POST /platform/organisations/{tenantId}/gateway-orders/{orderId}/refund` | Takes `reason`. Refunds a `NEEDS_REVIEW` order whole through Razorpay; `409` otherwise. The order moves to `REFUND_PENDING` and the refund is committed before Razorpay is asked. It becomes `REFUNDED` only when Razorpay says the refund went through, and goes back to `NEEDS_REVIEW` when it failed. With no answer from Razorpay, the refund stays `PENDING` and the answer is `200`. Above the refund limit, `202` with the approval it waits for |
| `GET /auth/me` | User, current organisation, whether it has a subscription, permissions and memberships. An addition to the brief |

Access token: RS256, 15 minutes, with claims `sub` and `tid` (tenant). Membership and permissions are
loaded on the server for every request, so changes apply at once rather than when the token expires.

Browsers use the Next.js routes under `/api/auth/*`, which hold tokens in httpOnly cookies. The `/api/v1/*`
proxy refuses token-carrying endpoints, and refuses writes from another origin.

## Resources by phase

| Phase | Paths |
|---|---|
| 2 (built) | `/organizations`, `/users` (plus `/{membershipId}/roles`, `/activate`, `/deactivate`), `/roles`, `/permissions`, `/audit-logs` |
| 3 (built) | `/facilities`, `/suppliers`, `/products`, `/materials`, `/purchase-orders`, `/material-receipts` |
| 4 (built) | `/inspection-templates` (plus `GET /{id}/aql-switching` for where each series of lots stands (per supplier, or production lots: `state`, `recentResults`, `switchingScore`, `mayReduce`, tightened counts) and `POST /{id}/aql-switching` with `supplierId`, `state` and `reason` for a manager's switch (`TEMPLATE_MANAGE`; reduced only with a score of 30, a discontinued series resumes only on tightened, audited as `AQL_SWITCHED`); `inspectionLevel` takes `I`, `II`, `III` or `S1` to `S4`; an AQL inspection's `specification` carries `severity`, `codeLetter`, `aql`, `inspectionLevel` and `rejectionNumber`, and under double sampling (a version's `doubleSampling`) a `secondSample` with `sampleSize`, `acceptanceNumber` and `rejectionNumber` counting both samples; submitting an inconclusive first sample answers `200` with the inspection still `IN_PROGRESS`, `secondSampleDrawn` true and the sample size grown, audited as `INSPECTION_SECOND_SAMPLE`, and starting one in a discontinued series is `422`; `PUT /{id}` for the `name`, `materialId` and `productId`, audited as `TEMPLATE_UPDATED`; inspections already started keep their specification; `/{id}/versions`, `/{id}/publish`), `/inspections` (plus `/{id}/execute`, `/submit`, `/approve`, `/send-back`, `/disposition`, `/cancel`, and `GET /{id}/report.pdf`, the report as a PDF built from the frozen specification, named `<inspection number>.pdf`), `/material-receipts/awaiting-inspection`. A draft's `samplingType` is `FIXED`, `PERCENTAGE`, `FULL` or `AQL`. `AQL` takes `aql`, one of the standard columns from `0.010` to `10`, and `inspectionLevel` (`I`, `II`, `III`), and ignores `acceptanceNumber`. Each inspection then takes its sample size and acceptance number from the ISO 2859-1 single sampling plan for normal inspection for its lot size, rounded up to whole units, and the specification records that acceptance number. Under AQL a sample with any failed parameter is one nonconforming unit, and more than the acceptance number fails the inspection |
| 5 (built) | `/auth/password-reset/{request,confirm}`, `/auth/verify-email`, `/auth/resend-verification`, `/auth/verification-status`, `/auth/invitations/{preview,accept}`, `/invitations` (plus `/{id}/resend`, `/{id}/revoke`), `/notifications` (plus `/unread-count`, `/{id}/read`, `/read-all`, `/preferences`, and `/stream`: server-sent events, one `notifications` event when the stream opens and whenever the signed-in user's inbox changes after a commit, including reads in another tab. The event names nothing; the page reads the inbox as usual. A comment every 25 s keeps it open, it closes after 30 minutes and the browser reconnects, and a user keeps at most 5 open, the oldest closed first. Connections are held in each instance's memory, so with several instances a change reaches only pages connected to the one that made it, and the others catch up at the 5-minute poll). `POST /users` is removed: people join by invitation |
| 6 (built) | `/ncrs` (plus `/{id}/assign`, `/containment`, `/investigation`, `/request-verification`, `/send-back`, `/close`, `/reject`, `/cancel`), `/capas` (plus `/{id}/start-analysis`, `/analysis`, `/finish-analysis`, `/actions`, `/actions/{actionId}/complete`, `/start-implementation`, `/submit-verification`, `/verify`, `/close`, `/cancel`), `/defect-categories`, `/quality/assignees` |
| 7 (built) | `/production-batches` (plus `/{id}/consume`, `/{id}/consumptions/{consumptionId}/reverse`, `/complete`, `/serials`), `/customers` (plus `GET /{id}`, archived ones included), `/dispatches` (plus `GET /{id}`, `?customerId=` on the list, `/{id}/reverse` for a dispatch that never happened, `/{id}/reversals`, `/{id}/reversal-summary`), `/dispatch-reversals`, `/material-corrections` (plus `/{id}/submit`, `/approve`, `/reject`, `/cancel`), `/batches/{id}/correction-history`, `/traceability/search`, `/traceability/batches/{batchNumber}`, `/traceability/products/{productId}`, `/material-receipts/released-lots`. `POST /{id}/consume` takes an optional `uomId`: the quantity is converted to the lot's or batch's own unit, and what was typed is kept on the entry. `POST /material-corrections` takes an optional `uomId` too: the quantity is converted to the lot's unit, or the corrected lot's when one is named, and the change shows both. Moved to a lot in another unit with no quantity, the same amount is converted to it. `POST /inspections` now takes `productionBatchId` or `returnItemId` in place of `receiptItemId`. `templateId` is optional: without it the one fitting template is used. `GET /inspections/applicable-templates?receiptItemId=\|productionBatchId=\|returnItemId=` lists the fitting templates and the suggested one. A production batch takes IPQC while in progress, FQC once completed, and an optional OQC once released while it has stock left to ship. An OQC covers that remaining quantity. Accepting it keeps the batch `RELEASED`, `HOLD` puts it `ON_HOLD` until the OQC is decided, `REJECT` makes it `REJECTED`, and `REWORK` sends it back for a new FQC. While an OQC is open on a batch, a dispatch from it is `422` ("Batch … is in outgoing inspection …") |
| 8 | `/instruments`, `/calibrations`, `/audits` |
| 9 | `/analytics/dashboard`, `/analytics/supplier-quality`, `/analytics/inspection-trends`, `/analytics/defect-analysis`, `/reports/{type}` |
| 10 | `/subscription`, `/platform/plans` |

Contracts are finalised in OpenAPI as each phase is built.

## Email verification

| Endpoint | Access | Result |
|---|---|---|
| `POST /auth/register` | Public | `202` with `verificationRequired: true` and no session. The answer is the same for an address already in use. With verification off: `201` and a session |
| `POST /auth/verify-email` | Public | `204`, or `422` with one message for invalid, expired and used links |
| `POST /auth/resend-verification` | Public | Always `202` |
| `GET /auth/verification-status` | Any session, including a pending one | `emailVerified`, `verificationRequired`. Not public |

The right password on an unconfirmed account returns `202` with a restricted access token: no tenant, no refresh token,
and usable only on `verification-status`. Anything else returns `403 EMAIL_NOT_VERIFIED`. A wrong password gets the
usual `401`. Registration never issues a token, because that would show whether an address was already taken. Links are stored hashed, work once, and replace earlier links. Resends are limited to one a minute and five an
hour per account, on top of the IP limit.

Settings are under `app.registration`. The `prod` profile refuses to start unless verification is required and
unverified sign-in is off. Local Docker Compose enforces it too. Integration tests turn it off, except `EmailVerificationIT`.

## Audit log

| Endpoint | Access | Result |
|---|---|---|
| `GET /audit-logs` | `AUDIT_LOG_VIEW` | The organisation's own entries, newest first, paged. Filters `q` (actor's name or email, target type or ID, correlation ID), `action`, `from` and `to` (days in the organisation's time zone, both included). Each entry has `actor` (null for the system), `action`, `entityType`, `entityId`, `occurredAt`, `reason`, `before`, `after`, `ipAddress`, `correlationId`, and `bySupport`: true for what ProductionOS support did in a session the organisation granted, whose `actor` then reads "Support (name)". Members' account-level events, which have no tenant (`EMAIL_VERIFICATION_SENT`, `EMAIL_VERIFIED`, `PASSWORD_RESET_REQUESTED`, `PASSWORD_RESET`, `PASSWORD_CHANGED`, `LOGIN_FAILED`, `USER_LOCKED`, `PENDING_VERIFICATION_LOGIN`, and the retired `EMAIL_LANGUAGE_CHANGED`), appear from the day each member joined |

## Organisation settings

| Endpoint | Access | Result |
|---|---|---|
| `PUT /organizations/{id}` | `TENANT_MANAGE` | The profile: `name`, `legalName`, `gstin`, `industry`, `countryCode`, `timezone`, `currency`, `locale` (always `en-IN`; the app and its email are English only), `address`, `contactPhone` (optional, digits with an optional `+`, spaces, brackets or dashes, 6 to 20 characters), `stateCode` (optional, a two-digit GST state code; it must match the GSTIN's state when both are given, and is the place of supply on invoices when there is no GSTIN), `version`. The Control Center's organisation page shows the contact number |
| `GET /organizations/current/settings` | Any member | `singlePersonReview`, `selfReviewInEffect`, `activeMembers`, `capaRequiredFrom`, `effectivenessRequiredFrom`, `actionEvidenceRequired`, `capaEscalationDays`, `version` (null until first saved) |
| `GET /organizations/current/export` | `TENANT_MANAGE` | A ZIP of everything the organisation holds: `organisation.json` (the organisation and its members), `data/<table>.json` for each kind of record it has, and `files/` with its attachments. Password and key hashes, tokens and sealed values are left out. Audited as `ORGANIZATION_EXPORTED` |
| `GET /organizations/current/logo` | Any member | The organisation's logo as `image/png` or `image/jpeg`, with an `ETag` (a matching `If-None-Match` is `304`) and `nosniff`. `404` when there is none |
| `POST /organizations/current/logo` | `TENANT_MANAGE` | Multipart `file`, up to 256 KB. Only PNG and JPEG are taken, recognised by their content whatever name or type is claimed, so an SVG is `422`. Replaces any earlier logo. Returns `contentType`, `sizeBytes`, `updatedAt`. Every email for the organisation then shows it, attached inline as `cid:logo`; account emails carry none. Its PDF reports show it at the top, embedded; invoices, which ProductionOS issues, do not. Audited as `ORGANIZATION_LOGO_UPDATED` |
| `DELETE /organizations/current/logo` | `TENANT_MANAGE` | `204`. Audited as `ORGANIZATION_LOGO_REMOVED` |
| `GET /support-access` | `TENANT_MANAGE` | The grant in force (`current`, or null), the last 20 grants, and the last 200 support events (`STARTED` with the operator's reason, `VIEWED` with the path read, `CHANGED` with the method and path of a change that succeeded). Each grant has `allowChanges` |
| `POST /support-access` | `TENANT_MANAGE` | `durationHours` 24, 72 or 168, an optional `note` (≤ 500), and `allowChanges` (default false) to let support make changes too, which only 24 hours allows (`422` otherwise). Replaces any grant in force. Audited as `SUPPORT_ACCESS_GRANTED` |
| `POST /support-access/revoke` | `TENANT_MANAGE` | Ends the grant in force, and with it any open support session. `422` when there is none. Audited as `SUPPORT_ACCESS_REVOKED` |
| `GET /platform/organisations/{tenantId}/support-access` | `PLATFORM_ADMIN` | `openUntil`: when the organisation's grant ends, or null; `allowChanges`: the grant lets support make changes |
| `POST /platform/organisations/{tenantId}/support-session` | `PLATFORM_CUSTOMER_MANAGE` and a recent password | `reason` (shown to the organisation). Needs a grant in force (`422` otherwise). Returns an access token for at most 30 minutes or the grant's end; the web tier's `/api/auth/support-session` sets it as the session cookie and never shows it to the page, and the generic proxy refuses this path. Audited in the organisation as `SUPPORT_SESSION_STARTED`. In the session, `/auth/me` has `support: { organizationName, expiresAt, allowChanges }`. Without `allowChanges`, any request other than a read is `403` "Support access is read-only." With it, the session holds every permission the plan allows except `TENANT_MANAGE`, `USER_MANAGE`, `ROLE_MANAGE`, `SUBSCRIPTION_MANAGE`, `PRODUCTION_COST_VIEW`, `DISPOSITION_RECORD`, `TEMPLATE_PUBLISH`, and every `*_APPROVE` and `*_CLOSE`; changes under `/auth/`, `/users`, `/roles`, `/invitations`, `/support-access`, `/support/`, `/subscription`, `/billing`, `/organizations/current` and `/notification` are `403` "Support cannot change this, even with access to make changes." Starting such a session notifies the organisation's `TENANT_MANAGE` holders (`SUPPORT_CHANGES_STARTED`), and its audit entries carry the grant |
| `GET /ncr-status-labels` | Any member | Every NCR status in workflow order: `status`, `standardLabel` (such as "Under investigation"), `label` (the organisation's own name, or null) and `finished` |
| `PUT /ncr-status-labels` | `TENANT_MANAGE` | `{ "labels": { "CONTAINMENT": "Quarantine" } }` replaces every name at once; a status left out, left blank or given its standard name keeps the standard name. Names are trimmed and at most 40 characters, and two statuses may not share a name, ignoring case (`422`). An unknown status is `400`. Only the names change: an NCR's `status` stays the code, and the workflow is unchanged. The NCR report shows the name. Audited as `NCR_STATUS_LABELS_UPDATED` |
| `PUT /organizations/current/settings` | `TENANT_MANAGE` | Takes every rule (`singlePersonReview`, `capaRequiredFrom`, `effectivenessRequiredFrom`, `actionEvidenceRequired`) and the `version` last read. A missing rule is `400`, except `actionEvidenceRequired` and `capaEscalationDays`, which stay as they are when left out, a stale version `409`. Audited as `TENANT_SETTINGS_UPDATED` with before and after |

`selfReviewInEffect` is true while `singlePersonReview` is on and the organisation has one active member. Then that
person may approve or send back their own inspection, close an NCR whose verification they requested, and verify or
close a CAPA they own, close a recall or an audit whose closure they requested, and approve their own material
correction, which then needs no second approval. Each of those needs a note (`note` in the body of the recall and audit
`close` calls), and is recorded in the audit log as `SELF_REVIEW` with the step (`INSPECTION_APPROVE`,
`INSPECTION_SEND_BACK`, `NCR_CLOSE`, `CAPA_VERIFY`, `CAPA_CLOSE`, `RECALL_CLOSE`, `AUDIT_CLOSE`,
`MATERIAL_CORRECTION_APPROVE`) and the reason. Once a second
member is active, the usual rule returns without anyone changing the setting.

`POST /ncrs` takes an optional `source`: `MANUAL` (the default), `SUPPLIER` (needs `supplierId`) or `PROCESS` (needs at least one of `productionLineId`, `workCenterId`, `machineId`, all at one plant, which becomes the NCR's facility; a machine must be at the work centre given). Places on any other source are `422`, as is any source raised by its own record. The detail returns those ids and `place`, a label such as "Work centre WC-2 – Pressing · Machine M-7 – Press 7". `GET /ncrs/places` (`NCR_CREATE`) lists the lines, work centres and machines in the caller's plants, so raising one needs no manufacturing permission. Supplier issues and process incidents can be cancelled like any NCR raised by hand.

With `actionEvidenceRequired` on, `POST /capas/{id}/actions/{actionId}/complete` is refused (`422`) until a file is attached to that action (`CAPA_ACTION`). A file on the CAPA as a whole does not count. It is off by default.

`POST /capas/{id}/actions/{actionId}/complete` takes `CAPA_MANAGE`, or being that action's owner. An owner without `CAPA_VIEW` may also open that CAPA (`GET /capas/{id}`) and see and add its action's evidence until the action is done. Another member without `CAPA_VIEW` gets `404`. The owner's own route is closed while the plan leaves out CAPAs or the subscription is read-only.

`capaEscalationDays` (0 to 90, default 7, 0 never): a CAPA, or an open action of one, that many days past its date is escalated once to every `CAPA_APPROVE` holder at its plant (notification `CAPA_ESCALATED`, audit `CAPA_ESCALATED` or `CAPA_ACTION_ESCALATED`). An older client that leaves it out keeps it as it is.

`capaRequiredFrom` and `effectivenessRequiredFrom` each name the least severe NCR a rule covers: `MINOR` (every NCR),
`MAJOR` (critical and major, the default), `CRITICAL`, or `NEVER`. The first decides which NCRs need a closed CAPA
before `request-verification`, checked at that moment. The second forces `effectivenessRequired` on when a CAPA is
raised on an NCR it covers, and the CAPA keeps that flag. `GET /ncrs/{id}` returns `capaRequired` and
`effectivenessRequired`, worked out for that NCR under the current rules.

## Dispatch cancellation and customer returns

| Action | Endpoint | Rule |
|---|---|---|
| Cancel a dispatch that never happened | `POST /dispatches/{id}/reverse` | Refused once a shipment is confirmed or any return exists. Restocks at once, because the goods never left |
| Confirm goods left | `POST /dispatches/{id}/shipment` | Once only, and never on a cancelled dispatch |
| Record a return | `POST /dispatches/{id}/reversals` | Needs a confirmed shipment. Stock returns only when an inspection accepts the goods. With `qualityComplaint: true` the return also raises one major NCR with source `CUSTOMER_RETURN` (its `dispatchReversalId` set), in the plant of its first batch. A return's `ncrId` and `ncrNumber` name it |
| Record a complaint | `POST /dispatches/{id}/complaints`, `GET /dispatches/{id}/complaints` | For goods the customer kept, such as a phone call. Takes `reference`, `receivedOn` (between the shipment and today), `severity` and `description`, plus an optional `dispatchItemId`. Needs `TRACEABILITY_VIEW` and `NCR_CREATE`, and a confirmed shipment that was not reversed. Each complaint raises its own NCR with source `CUSTOMER_COMPLAINT` (its `dispatchId` set), in the plant of the batch named or the first. The list returns those NCRs, oldest first |

Dispatches, customers and return lines stay on the trace after a full return, so `affectedCustomers` includes everyone
a shipment reached. Only a dispatch cancelled through `/reverse` drops out, because those goods never left.

A return sent with `expected: true` starts as `EXPECTED`: its quantity is held against the dispatch, but it cannot be
inspected. `POST /dispatch-reversals/{id}/receive` records arrival, and `POST /dispatch-reversals/{id}/cancel` releases the
quantity if the goods never come.

`GET /traceability/batches/{number}` also returns `recall` (dispatched, returned and outstanding per dispatch) and
`unconfirmedCustomers`. `GET /traceability/serials/{serial}` lists every customer one unit reached.

`GET /traceability/serials` searches units. `q` is matched in any case, in the column named by `field` (`SERIAL`, `PRODUCT`,
`BATCH`, `CUSTOMER`, `DISPATCH`), or all of them. It also takes `facilityId`, `madeFrom`, `madeTo`, `dispatchedFrom`,
`dispatchedTo`, `page`, `size` and `sort`, and refuses a search with no filter at all.

`PUT /users/{membershipId}/facilities` limits a member to some facilities. An empty list means all of them. Records outside
a member's facilities answer 404.

| Recalls | Permission |
|---|---|
| `GET /recalls`, `GET /recalls/{id}`, `/customers`, `/contact-history`, `/dashboard`, `/report`, `/report.pdf`, `/regulatory-report.pdf` | `RECALL_VIEW` |
| `PUT /recalls/{id}/regulatory` | `RECALL_MANAGE` |
| `POST /recalls`, `PUT /recalls/{id}/customers/{customerId}`, `POST .../contact-attempts`, `POST .../status`, `POST /recalls/{id}/acknowledgements`, `POST /recalls/{id}/request-closure`, `POST /recalls/{id}/batches`, `PUT /recalls/{id}/capa` | `RECALL_MANAGE` |
| `POST /recalls/{id}/customers/{customerId}/exception`, `POST /recalls/{id}/send-back`, `POST /recalls/{id}/close` | `RECALL_CLOSE` |

A sent email is an attempt with the outcome `NO_REPLY`. Only `REACHED` moves a customer to `CONTACTED`, and only an
acknowledgement allows `RESOLVED`. Resolving a customer who still holds recalled units needs a reason. Closing needs every
customer resolved or covered by an exception, any linked CAPA closed, and a second person.

`POST /recalls/{id}/request-closure` takes `note`, `acceptOutstanding` and `releaseStock`. It is `422` while:

- goods remain with customers, unless `acceptOutstanding`;
- recalled batches that are not rejected still have stock in the organisation's plants, unless `releaseStock`;
- a return of recalled goods is undecided, or a transfer of them is not received. No confirmation covers these.

The request records what it confirmed: goods with customers by dispatch, and cleared stock by batch. Approval looks again
and accepts no more than that. Anything new is `422`, and the request is sent back to confirm it. Quantities are totalled
per unit, never across units.

`GET /recalls` takes `q`, matched in any case against the recall number, the reason or a batch number. `GET /dispatches` takes `q` too, matched against the dispatch number, the reference, or the customer's name or code. A member limited to some facilities still sees only what lies wholly inside them.

While a recall is open, `POST /recalls/{id}/batches` adds batches found later (`batchNumbers`, `reason`). Their
customers get contact records as at the start, a batch already in the recall is skipped, and adding none is a 422. It is
audited as `RECALL_BATCHES_ADDED` with the numbers and reason. `PUT /recalls/{id}/capa` links, changes or (with an empty
`capaId`) unlinks the CAPA, audited as `RECALL_CAPA_LINKED`.

`PUT /recalls/{id}/regulatory` records what the regulator is told: `hazardClass` (`CLASS_I`, `CLASS_II`, `CLASS_III` or
null), `regulator`, `regulatorReference`, `regulatorNotifiedOn` (not before the recall date) and `responseDays` (1 to 60,
default 3). Every field is sent; it may change until the recall is closed (`422` after that), and is audited as
`RECALL_REGULATORY_UPDATED` with before and after. `GET /recalls/{id}/regulatory-report.pdf` is the report for the
regulator: interim while the recall is open and final once closed, with the class and reference, products and batches,
reason and the linked CAPA's root cause, quantities and the share recovered, how many customers were reached and
acknowledged, the customers who have not acknowledged, every customer's status, and a declaration to sign.

The `recall-escalations` job runs hourly. A customer on an open recall who has not acknowledged it more than
`responseDays` after the recall date, and is neither resolved nor covered by an exception, is escalated once: one
notification per recall (`RECALL_UNANSWERED`, by email too) to every `RECALL_CLOSE` holder and to whoever is assigned
those customers, audited as `RECALL_CUSTOMERS_ESCALATED`. Being reached is not acknowledging.

| Calibration | Permission |
|---|---|
| `GET /instruments`, `GET /instruments/{id}`, `/calibrations`, `/usage`, `/impact-reviews`, `/qr.svg` | `CALIBRATION_VIEW` |
| `POST /instruments`, `PUT /instruments/{id}`, `POST /instruments/{id}/status`, `POST /instruments/{id}/calibrations`, `POST /instruments/{id}/impact-reviews/{reviewId}/decision` | `CALIBRATION_MANAGE` |
| `GET /instruments/usable`, `POST /inspections/{id}/instruments` | `INSPECTION_EXECUTE` |

A failed calibration lists each inspection that used the instrument since its last good calibration, and raises one MAJOR
NCR (source `CALIBRATION`) for them. Shop-floor operations whose measurements named the instrument in that time are
named in the same NCR. With nothing in doubt, no NCR is raised. `GET /instruments/{id}/impact-reviews` groups
the reviews by failed calibration, newest first, with the NCR, the number still pending, and `otherUses` (`label`,
`link`, `usedOn`) for the operations, which need no decision of their own. `GET /instruments/{id}/usage` lists
inspections and operations alike, each with `label` and `link`; `inspectionId` is null for an operation. A decision takes `decision`
(`RESULT_STANDS` or `REINSPECT`) and a `note`, is made once (`422` after that), and is audited as
`CALIBRATION_IMPACT_DECIDED`. `REINSPECT` holds whatever the inspection released: a lot goes back to awaiting
inspection, and a batch (also for an accepted return) goes `ON_HOLD`, until a new inspection releases it. Stock already
used or dispatched stays where it is. It is `422` on an inspection that is not completed. An NCR raised by a calibration
cannot be cancelled, only rejected, and cannot close while any of its inspections has no decision. Each instrument on an
inspection carries `impactReview`: `PENDING`, `RESULT_STANDS`, `REINSPECT` or null.

Once a `REINSPECT` decision commits, the new inspection starts on its own, in a separate transaction, with the template
the doubted inspection used (an outgoing inspection's held batch takes the inspection due for it). It is audited as
`INSPECTION_REINSPECTION_STARTED`. If it cannot start, because of the plan's monthly limit, a plant the person cannot
reach, or an archived template, the decision and the hold stand and the goods wait in the queue as before. An inspection
returns `reinspectionOf` and `reinspectedBy` (`id`, `inspectionNumber`, `status`, or null). `GET
/traceability/inspections/{id}/reach` (`TRACEABILITY_VIEW`) says what the goods already went into (`usedIn`), who holds
them or what was made from them (`customers`), and `recallable`, the production batches a recall would cover. The
review shows it beside each `REINSPECT` decision, with a link to each batch's recall report.

Each result sent to `POST /inspections/{id}/execute` may carry `measuredAt`, when it was measured, for one recorded
without a connection and sent later; none, or one in the future, means now. Results return `measuredAt`. A result
whose `measuredAt` is earlier than the one already saved for that parameter and sample leaves the saved one in place,
audited as `INSPECTION_RESULT_SUPERSEDED`, so the same offline results can be sent twice safely. `measuredAt` is what
the device reports, not a verified time: a device with a wrong clock sends a wrong time. The result's `updated_at` keeps
when it reached the server. The browser keeps offline results per organisation, person and inspection, and sends only
the signed-in person's.

Each result sent to `POST /inspections/{id}/execute` may name the `instrumentId` that took it. The instrument is then
recorded as used on the inspection, with the same checks as `POST /inspections/{id}/instruments` (active, within its
calibration: `422` otherwise). A result saved again without one keeps the instrument named before. Results return
`instrumentId`; each instrument on an inspection returns `parameters`, the parameters it measured; and each impact
review returns `parameters`, the parameters the failed instrument measured. Empty means no result named it, so the
whole inspection is in doubt.

| Audits | Permission |
|---|---|
| `GET /audit-checklists`, `GET /audit-checklists/{id}`, `GET /audits`, `GET /audits/{id}`, `/report`, `/report.pdf` | `AUDIT_VIEW` |
| `POST`, `PUT`, `DELETE /audit-checklists`; `POST /audits`, `PUT /audits/{id}`, `PUT .../items/{itemId}`, `POST .../start`, `/findings`, `/findings/{findingId}/ncr`, `/complete`, `/request-closure`, `/cancel` | `AUDIT_MANAGE` |
| `POST /audits/{id}/send-back`, `POST /audits/{id}/close` | `AUDIT_CLOSE` |

A major or minor nonconformity raises an NCR with the finding. An audit closes once its NCRs are finished, and needs a second
person.

`POST /audits` and `PUT /audits/{id}` take an optional `repeatEveryMonths` (1 to 36). A `PUT` without it makes the audit a
one-off. Closing a repeating audit plans the next one, with the same checklist, scope and lead auditor, that many months
after its planned date (moved on by whole cycles if that date has passed). The detail returns `repeatEveryMonths`,
`nextAuditId` and `nextAuditNumber`. The repeat is skipped, and `AUDIT_REPEAT_SKIPPED` is logged with the reason, when the
checklist or facility is archived or the lead auditor has left. The QR code holds only a link, which asks whoever scans it to sign in.

## Stock transfers between plants

`/api/v1/stock-transfers`: `GET` (list, `status`, `facilityId`; sortable by `transferNumber`, `sentOn`, `status`,
`createdAt`) and `GET /{id}` need `TRACEABILITY_VIEW`; sending, receiving and cancelling need `TRACEABILITY_MANAGE`.

| Action | Endpoint | Rules |
|---|---|---|
| Send | `POST /stock-transfers` | `fromFacilityId`, `toFacilityId` (another active plant), `sentOn` (not in the future), optional `note`, and up to 50 `items`, each naming a `lotId` or a `batchId` (not both, each once) and a `quantity`, in its own unit unless `uomId` names another the item converts from. A serial-tracked batch also needs `serialNumbers`, one per unit. An expired batch cannot go. Only released stock can go: an unexpired lot's free stock (not reserved for work orders), or a released batch's available stock. Each must be at the sending plant, which the sender must reach. The quantity leaves at once, numbered `STR-`. Audited as `STOCK_TRANSFER_SENT` |
| Receive | `POST /stock-transfers/{id}/receive` | `receivedOn`, between `sentOn` and today. Only someone who can reach the receiving plant. Each line becomes a lot or batch of its own there, numbered after its source with `-T1`, `-T2`…: a lot keeps its goods receipt, supplier batch, inspection result and expiry, and a batch is released. Serial numbers sent with it move to the received batch; until then they are at neither plant. A received batch is recorded as made from its source, so traces, recalls and recall holds reach it; traces from a lot also follow the lots received from it. Audited as `STOCK_TRANSFER_RECEIVED` |
| Cancel | `POST /stock-transfers/{id}/cancel` | `reason`. While in transit, by someone who can reach the sending plant. The stock and its serial numbers go back. Audited as `STOCK_TRANSFER_CANCELLED` |

A transfer is visible to anyone who can reach either plant. A lot's `facilityId` is where it is now. A goods receipt lists
only what the supplier delivered, cannot be voided once any of it was transferred, and a lot received from another plant
is corrected through the lot it came from. A dispatch leaves from one plant: one whose batches are at two plants is
refused (`422`), so dispatch from each plant, or transfer the stock first.

## Analytics and reports

All need `REPORT_VIEW`. `from` and `to` are dates in the organisation's time zone. They default to the last 90 days and
may span two years at most. `facilityId` narrows the result; a facility the caller may not see is a 404.

| Method | Path | Result |
|---|---|---|
| GET | `/api/v1/analytics/overview` | Key figures, chart series, pending approvals, recent activity, and `production`: open and late work orders, work orders completed and on time, shop-floor loss and unplanned downtime. Each figure, chart and kind of recent activity follows the view permission of its records, as its report does: without it the figure or chart is `null` and the activity is left out (inspection figures, trend, product and facility pass rates and material rejection need `INSPECTION_VIEW`; NCR figures, defects and NCR ageing `NCR_VIEW`; CAPA figures and trend `CAPA_VIEW`; supplier rejection and scorecards `SUPPLIER_VIEW`; audits awaiting closure `AUDIT_VIEW`; `production` `WORK_ORDER_VIEW`, and its downtime also `MANUFACTURING_VIEW`) |
| GET | `/api/v1/reports/{slug}` | Report as JSON: columns, up to 5,000 rows, `truncated`. The PDF stops there too; the `.xlsx` holds up to 100,000 rows and says where it stops. Both limits are set under `qualityos.reports` |
| POST | `/api/v1/reports/{slug}/exports` | Takes `from`, `to`, `facilityId`. Exports the whole report to Excel in the background, up to `qualityos.reports.background-rows` (1,000,000), as the person asking: their facilities and permissions, checked again when it runs and at download. `202` with the export; `422` for a bad period, `409` with 3 exports already being made. The person is notified (`REPORT_EXPORT_READY`) when it is ready or fails |
| GET | `/api/v1/reports/exports` | The person's own exports, newest first |
| GET | `/api/v1/reports/exports/{id}/file` | Downloads a ready export. Only its requester; kept 7 days, then `409` |
| GET | `/api/v1/reports/{slug}.pdf` | The same report as a PDF, audited as `REPORT_EXPORTED` |
| GET | `/api/v1/reports/{slug}.xlsx` | The same report as a workbook, audited as `REPORT_EXPORTED` |

Slugs: `inspection`, `supplier-quality`, `material-rejection`, `ncr`, `capa`, `calibration`, `audit`,
`batch-traceability`, `work-orders` and `production-quality` (`WORK_ORDER_VIEW`), `downtime`
(`MANUFACTURING_VIEW`), `oee` (`PRODUCTION_ANALYTICS_VIEW`, at most 366 days) and `production-cost`
(`PRODUCTION_COST_VIEW`, at most 366 days). Each also needs the view permission for what it lists, or the call is a 403.
`oee` and `production-cost` are worked out by the production module's own analytics and costing, through
`ComputedReport`, so the report and the screen agree.

How each figure is defined is in [ANALYTICS.md](ANALYTICS.md).

## Subscription

Reading `/api/v1/subscription` needs only membership. Everything else here needs `SUBSCRIPTION_MANAGE`.

| Method | Path | Result |
|---|---|---|
| GET | `/api/v1/subscription` | Plan, state (`TRIAL`, `ACTIVE`, `GRACE`, `READ_ONLY`), usage and limits |
| GET | `/api/v1/subscription/plans` | Plans on offer |
| POST | `/api/v1/subscription/plan` | Raises an invoice, voiding any open one. Takes effect when paid. Also how to renew. Another plan, chosen while a paid period runs, is charged less the unused value (`listPrice`, `prorationCredit`, `prorationNote`); a credit that covers it settles the invoice at once (`PAID`, total 0) and the rest is `extraDays`. Invoices raised on their own to renew have `renewal: true`. Takes `promotionCode`, which takes its percentage off the list price before any credit (`promotionCode`, `promotionPercent`, `promotionDiscount`); 422 when it cannot be used |
| GET | `/api/v1/subscription/promotions/{code}?cycle=` | Whether the organisation can use a code: `{ code, percent, planIds, cycles, endsOn }` (null for any), or 422 saying why not |
| POST | `/api/v1/subscription/cancel`, `/resume` | Cancelling runs to the end of the period |
| GET | `/api/v1/subscription/invoices`, `/invoices/{id}/pdf`, `/payments` | Billing history |

Adding a user or facility, starting an inspection or storing an attachment that takes the organisation past 80% of a plan
limit, or onto it, sends a `PLAN_LIMIT_WARNING` notification to holders of `SUBSCRIPTION_MANAGE`, the person who acted
included, with a link to billing. Each threshold warns once as it is crossed.

`GET /api/v1/public/plans` needs no sign-in. It serves the website's price list: plans on offer, without ids, tax or
grace settings.

## Platform administration

All need `PLATFORM_ADMIN`, which only a row in `platform_admins` gives. The tenant id in these paths is an operator's
choice of organisation, and the work runs under that organisation's tenant context.

| Method | Path | Result |
|---|---|---|
| GET, PUT | `/api/v1/platform/plans`, `/plans/{id}` | Prices, limits, features, trial and grace days. A plan with subscribers needs `reason`, and its change waits for a second person: `202` with `heldActionId`, `approvalId`, `approval` and `summary` |
| GET | `/api/v1/platform/held-actions` | `PLATFORM_BILLING_VIEW`. With `tenantId`, an organisation's held refunds and credit notes; without, held plan changes. Newest first: `summary`, `requestedBy`, `status` (`WAITING`, `DONE`, `FAILED`, `REFUSED`, `WITHDRAWN`), `result`, `approval` |
| GET, PUT | `/api/v1/platform/refund-limit` | `amount` and `version`. Changing it takes `version`, `amount` and `reason`, Super Admin only (`403` otherwise), `409` when stale |
| POST | `/api/v1/platform/plans` | New plan from `code` and `name`, out of sale |
| POST | `/api/v1/platform/plans/{id}/duplicate` | Copy of a plan's terms, out of sale |
| POST | `/api/v1/platform/plans/{id}/active` | Offers or withdraws a plan. Needs `version` and `reason` |
| POST | `/api/v1/platform/plans/{id}/archive` | Needs `version` and `reason`. Refused while anyone is on the plan |
| GET | `/api/v1/platform/plans/{id}/impact`, `/versions` | Subscriber count, and the plan's saved history |
| GET | `/api/v1/platform/dashboard` | `from`, `to`. Figures are defined in [PLATFORM_ADMIN.md](PLATFORM_ADMIN.md) |
| GET | `/api/v1/platform/organisations` | `q` (name, email, GSTIN), `plan`, `state`, `unpaid`, `registeredFrom`, `registeredTo`, `sort` (`NAME`, `NEWEST`, `ENDING`), `page`, `size` up to 100. Unpaid first by default |
| GET | `/api/v1/platform/organisations/export` | The same filters as CSV, up to 5,000 rows. Leaves an audit event |
| GET | `/api/v1/platform/organisations/{id}` | Profile, subscription, usage counts, invoices, payments, recent event names |
| POST | `/api/v1/platform/organisations/{id}/invoices` | Needs `planId`, `cycle` and `reason`. `amount` is optional and defaults to the list price |
| POST | `/api/v1/platform/organisations/{id}/invoices/{invoiceId}/payments` | Needs `reference`, `amount`, `failed`, `method` and `paidOn`, with optional `notes`. The amount must equal the invoice total, and a reference pays one invoice across the platform |
| POST | `/api/v1/platform/organisations/{id}/extend` | Adds days. Needs `days` and `reason` |
| POST | `/api/v1/platform/organisations/{id}/trial/end` | Ends a running trial, so grace starts now. Needs `reason` |
| POST | `/api/v1/platform/organisations/{id}/cancel`, `/resume` | Needs `reason` |
| POST | `/api/v1/platform/organisations/{id}/suspend`, `/reactivate` | Needs `reason`. 204. Records are untouched |
| POST | `/api/v1/platform/organisations/{id}/close` | Super Admin, with `reason` and the password again. Waits for a second Super Admin: `202` with `heldActionId`, `approvalId`, `approval` and `summary`; `403` for anyone else, `409` when it is closed or a closing already waits |
| POST | `/api/v1/platform/organisations/{id}/reopen` | Super Admin, with `reason` and the password again. 204; `409` when it is not closed or its data was erased |
| POST | `/api/v1/platform/organisations/{id}/export` | Super Admin, with `reason` and the password again. A ZIP of everything the organisation holds, secrets left out. Audited as `ORGANISATION_EXPORTED` |
| GET | `/api/v1/platform/organisations/{id}` | Also `closure` (`closedAt`, `reason`, `eraseAfter`, `erasedAt`), null when open, and `mayClose` |
| GET | `/api/v1/platform/organisations/{id}/invoices/{invoiceId}`, `/pdf` | One invoice with its GST detail, or its PDF |
| GET | `/api/v1/platform/invoices` | `q`, `status`, `overdue`, `from`, `to`, `min`, `max`, `page`, `size`. Includes paid and outstanding |
| GET | `/api/v1/platform/invoices/export` | The same filters as CSV, up to 5,000 rows. Leaves an audit event |
| GET | `/api/v1/platform/invoices/gst-return?month=2026-11` | `PLATFORM_BILLING_VIEW`. A ZIP for GSTR-1: `b2b.csv`, `b2cl.csv`, `b2cs.csv`, `cdnr.csv`, `cdnur.csv`, `hsn(b2b).csv`, `hsn(b2c).csv`, `docs.csv` in the offline tool's layout, `register.csv`, `review.csv` and `README.txt`. Audited as `GST_RETURN_EXPORTED` |
| GET | `/api/v1/platform/payments` | `q` (reference, invoice, organisation), `status`, `from`, `to`, `page`, `size` |
| GET | `/api/v1/platform/trials/summary` | Trials ending in 3 and 7 days, converted this month, conversion rate |
| GET | `/api/v1/platform/analytics`, `/analytics/export` | `from`, `to`. Business figures, or as CSV. The export leaves an audit event |
| GET | `/api/v1/platform/usage`, `/usage/export` | `q`, `alert` (`NEAR`, `REACHED`), `page`, `size`. The export runs to 5,000 rows and leaves an audit event |
| GET | `/api/v1/platform/organisations/{id}/usage/history` | `days`, default 30, up to 366 |
| GET, POST | `/api/v1/platform/features` | The catalogue, with `enforced` and how many organisations have each. POST needs `code`, `name`, `valueType`, `defaultEnabled` |
| PUT | `/api/v1/platform/features/{code}` | `name`, `description`, `defaultEnabled`, `version` |
| POST | `/api/v1/platform/features/{code}/active` | `active`, `version`, `reason` |
| POST | `/api/v1/platform/features/{code}/plans` | `planId`, `included`, `value`, `version`, and `reason` when the plan has subscribers |
| GET | `/api/v1/platform/features/{code}/organisations` | `page`, `size` |

To make someone a platform administrator, an operator runs this as a database superuser:

```sql
SELECT control_center.bootstrap_operator(id, 'SUPER_ADMIN') FROM users WHERE email = 'someone@example.com';
```

## Control Center access

Under `/api/v1/control-center`. A change needs the password again, like the critical actions below. Breaking a rule of
[PLATFORM_ADMIN.md](PLATFORM_ADMIN.md#operator-roles) is refused with 422, and a stale `version` or a taken code or name with 409.

| Method and path | Needs | Purpose |
|---|---|---|
| `GET /roles` | `CC_ROLE_VIEW` or `PLATFORM_OPERATOR_MANAGE` | Every role with its permissions, how many hold it, whether the caller may give it (`assignable`) and whether the caller holds it (`held`) |
| `POST /roles` | `CC_ROLE_MANAGE` | `code`, `name`, `description`, `permissions`, `reason` |
| `PUT /roles/{id}` | `CC_ROLE_MANAGE` | `version`, `name`, `description`, `active`, `permissions`, `reason`. An inactive role gives nothing |
| `PUT /roles/{id}/privileged` | `CC_ROLE_MANAGE`, and a Super Admin | `version`, `privileged`, `reason`. Marks a role privileged or not; holding a privileged permission keeps it so. Each role in `GET /roles` has `privileged` and `markedPrivileged` |
| `GET /roles/ceiling-review` | `CC_ROLE_VIEW` or `PLATFORM_OPERATOR_MANAGE` | Privileged roles given by someone other than a Super Admin. Empty for anyone but a Super Admin |
| `POST /roles/ceiling-review/{assignmentId}` | `CC_ROLE_MANAGE`, and a Super Admin | `decision: KEEP\|REMOVE`, `reason`. Removing someone's only role is refused |
| `GET /roles/privileged-holders` | `CC_ROLE_VIEW` or `PLATFORM_OPERATOR_MANAGE` | Privileged roles held for 90 days (`id`, `expiresAt`) and those waiting to be given (`id` null), each with any waiting approval (`waitingKind: GRANT\|RENEW`, `waitingApprovalId`, `waitingApproval`). Empty for anyone but a Super Admin |
| `POST /roles/privileged-holders/{assignmentId}/renew` | `CC_ROLE_MANAGE`, a Super Admin, password again | `{ reason }`: asks another Super Admin to approve 90 days more from approval. 409 while one waits; 403 for one's own |
| `GET /permissions` | `CC_ROLE_VIEW` or `PLATFORM_OPERATOR_MANAGE` | What a role can be given, with `privileged` when holding it makes a role privileged |
| `GET /audit-logs` | `PLATFORM_AUDIT_VIEW` | The Control Center's own log, newest first, with the department: `page`, `size` up to 100. Filters `actor` (part of an email or name, or `system`), `action` (its start), `entityType`, `entityId` (exact), `departmentId`, `from` and `to` (days in India time, both included). `actor` is `System` for what a job did |
| `POST /audit-logs/exports` | `PLATFORM_AUDIT_VIEW`, password again | The same filters and a `reason`: a CSV of up to 50,000 entries (422 above that), kept seven days. 201 with the export. Audited as `AUDIT_EXPORTED` |
| `GET /audit-logs/exports` | `PLATFORM_AUDIT_VIEW` | One's own exports, a Super Admin's everyone's: `filters`, `reason`, `rowCount`, `fileName`, `expiresAt`, `available`, `mine` |
| `GET /audit-logs/exports/{id}/file` | `PLATFORM_AUDIT_VIEW` | The CSV, only for whoever exported it and only while kept; 404 otherwise |

`PUT /api/v1/platform/operators/{id}` takes `roles`, the codes of every role to hold. Left out, they stay as they are.
`role`, for one only, still works.

`scopes`, such as `{"HR_MANAGER": "DEPARTMENT"}`, limits a role to the holder's `DEPARTMENT` or `TEAM`. A role left out of it keeps its
scope, or reaches the whole `ORGANISATION` when it is new. Adding or inviting someone takes one `scope`. A scope that would give nothing is refused.

## Control Center dashboard

| Method and path | Needs | Purpose |
|---|---|---|
| `GET /api/v1/control-center/dashboard` | Being an operator | The first page's figures, counted now. Each part is `null` unless the caller holds what it counts over the whole organisation |

| Part | Shown with | Figures |
|---|---|---|
| `customers` | `PLATFORM_CUSTOMER_VIEW` | `organisations`, `active`, `trials`, `grace`, `readOnly` |
| `billing` | `PLATFORM_BILLING_VIEW` | `unpaidInvoices`, `unpaid`, `overdueInvoices` |
| `support` | `PLATFORM_SUPPORT_VIEW` | `open`, `inProgress`, `waitingForCustomer` tickets |
| `people` | `CC_EMPLOYEE_VIEW` or `CC_EMPLOYEE_MANAGE` | `employees` (not exited), `onProbation`, `onLeave`, `onNotice`, `unplaced`, `joinedThisMonth`, `leftThisMonth`, `departments` with their counts |
| `organisation` | `CC_ORG_VIEW` or `CC_ORG_MANAGE` | Active `departments` and `teams`, and those `WithoutHead` or `WithoutLead` |
| `access` | `CC_ROLE_VIEW` | Active `roles`, `inactiveRoles`, `unusedRoles` (held by no active operator), `permissions` |
| `security` | `PLATFORM_AUDIT_VIEW` | Active `operators`, those `withoutAuthenticator`, `openInvitations`, Control Center `changesThisWeek` |

A role held over a department or a team opens no part.

## Control Center work

Tasks are reached by whoever started them or has them, with no permission, and by `CC_TASK_VIEW` (read) or `CC_TASK_MANAGE`
(work on and reassign) as far as those roles reach. A task the caller cannot reach answers 404. Changes carry `version`; a stale one
answers 409 and nothing is saved.

| Method and path | Needs | Purpose |
|---|---|---|
| `GET /api/v1/control-center/tasks` | Being an operator | Paged. `view` `ALL` (default), `MINE` (with me) or `CREATED`; `category` `OPEN`, `ACTIVE`, `DONE`, `CANCELLED` or `UNFINISHED`; `q`, `departmentId`, `assigneeId` |
| `POST /api/v1/control-center/tasks` | `CC_TASK_CREATE` | `title`, `description`, `workflowId` (default workflow if left out), `priority` `LOW`–`URGENT`, `departmentId`, `teamId`, `dueOn`, `assigneeIds` |
| `GET /api/v1/control-center/tasks/board?workflowId=&view=&departmentId=&q=` | Being an operator | One workflow's tasks the reader sees (the default workflow if none is named), not finished or finished in the last 14 days, at most 300: `{ workflow, cards: [{ id, number, title, priority, stateId, dueOn, assignees, version, waitingFor }], truncated }` |
| `GET /api/v1/control-center/tasks/{id}` | Reaching it | With `access` (`VIEW`, `WORK`, `MANAGE`), `mayAssign`, `assignees`, `nextStates` (each with `permission`, `noteRequired`, `approvalRule` and `allowed`, whether the reader holds the permission there) and `pendingMove` (`stateName`, `requestId`, `requestNumber`, `requestedBy`, `note`, `mine`), or null |
| `PUT /api/v1/control-center/tasks/{id}` | Working on it | `version` and the fields above but workflow and assignees |
| `POST /api/v1/control-center/tasks/{id}/move` | Working on it | `version`, `stateId`, `note`. Only to a state the workflow allows from the current one (422 otherwise); 403 without the move's permission over the task's department or team; 422 without a note the move needs, or when its approval rule is switched off or for another department; 409 while another move waits for approval. A move needing approval raises an approval request and leaves the task where it is |
| `PUT /api/v1/control-center/tasks/{id}/assignees` | Started it, or `CC_TASK_MANAGE` over it | `version`, `assigneeIds` |
| `GET`, `POST /api/v1/control-center/tasks/{id}/comments` | Reaching it; working on it to add | `body`. Never changes the task's version |
| `GET`, `POST /api/v1/control-center/tasks/{id}/files` | Reaching it; working on it to add | Multipart `file`, checked by content |
| `GET`, `DELETE /api/v1/control-center/task-files/{fileId}` | Reaching its task; whoever added it or manages the task to remove | Removing hides it and keeps it |
| `GET /api/v1/control-center/tasks/{id}/activity` | Reaching it | Every change, oldest first, with `before` and `after` |
| `GET /api/v1/control-center/task-people?q=` | `CC_TASK_CREATE` or `CC_TASK_MANAGE` | People a task can be given to: names and departments only |
| `GET /api/v1/control-center/task-places` | `CC_TASK_CREATE`, `CC_TASK_MANAGE` or `CC_WORKFLOW_MANAGE` | Active departments and teams |
| `GET /api/v1/control-center/workflows` | Being an operator | Every workflow, its states, how many tasks are in each, the moves out of each, and their `rules` and `notifyPermission` |
| `GET /api/v1/control-center/workflows/permissions` | `CC_WORKFLOW_MANAGE` | The permissions a move or a state can name |
| `POST /api/v1/control-center/workflows` | `CC_WORKFLOW_MANAGE`, password again | `code`, `name`, `description`, `departmentId`, `states` (`code`, `name`, `category`, `initial`, `next`, `notifyPermission`, `rules: [{ to, permission, noteRequired, approvalRuleId }]`), `reason`. A rule is for a move the state makes, at most one each; its approval rule must be active, asked for directly, and for the workflow's department or any (422) |
| `PUT /api/v1/control-center/workflows/{id}` | `CC_WORKFLOW_MANAGE`, password again | `version`, `active` and the fields above but `code`. Refuses removing a state with tasks, switching off the default, or taking away a move a task waits for approval to make (422) |

When a move's approval is decided, the task moves if it is still where it was and the move is still allowed; otherwise the
move lapses and whoever asked is told (`TASK_MOVE_LAPSED`). Refused or withdrawn (`POST /approvals/{id}/withdraw`), the
task stays. Whoever may decide the request reads the task. When a task arrives in a state with a `notifyPermission`, its
holders reaching the task's department or team are told (`TASK_ARRIVED`). History adds `MOVE_REQUESTED`, `MOVE_REFUSED`,
`MOVE_WITHDRAWN` and `MOVE_LAPSED`.

## Control Center decisions

Requests are reached by whoever asked, by whoever holds the rule's approver permission as far as it reaches, by
`CC_APPROVAL_VIEW` as far as it reaches, and by whoever a request was escalated to. One the caller cannot reach answers 404.

| Method and path | Needs | Purpose |
|---|---|---|
| `GET /api/v1/control-center/approvals` | Being an operator | Paged. `view` `DECIDE` (waiting for my decision), `MINE` (asked by me) or `ALL`; `status`, `q` |
| `POST /api/v1/control-center/approvals` | `CC_APPROVAL_REQUEST` | `ruleId`, `title`, `details`, `departmentId`, `teamId` |
| `GET /api/v1/control-center/approvals/{id}` | Reaching it | With `access` (`VIEW`, `ASKED`, `DECIDE`), `mayDecide`, `mayWithdraw`, `actions` and `escalations` |
| `POST /api/v1/control-center/approvals/{id}/decision` | The rule's approver permission over it | `decision` `APPROVED` or `REJECTED`, `note` (needed to reject). Whoever asked: 403 unless the rule allows. Already decided: 409 |
| `POST /api/v1/control-center/approvals/{id}/withdraw` | Whoever asked | Optional `note`, while it waits |
| `GET /api/v1/control-center/approval-rules` | Being an operator | Every rule, to choose one when asking |
| `GET /api/v1/control-center/approval-rules/permissions` | `CC_DECISION_RULE_MANAGE` | The permissions a rule can name |
| `POST /api/v1/control-center/approval-rules` | `CC_DECISION_RULE_MANAGE`, password again | `code`, `name`, `description`, `departmentId`, `approverPermission`, `approvalsNeeded` (1–5), `selfApproval`, `reason` |
| `PUT /api/v1/control-center/approval-rules/{id}` | `CC_DECISION_RULE_MANAGE`, password again | `version`, `active` and the fields above but `code`. For requests made afterwards |
| `GET /api/v1/control-center/escalation-rules` | `CC_DECISION_RULE_MANAGE` | Every escalation rule, with how many it has escalated |
| `POST /api/v1/control-center/escalation-rules` | `CC_DECISION_RULE_MANAGE`, password again | `subject` `APPROVAL` or `TASK`, `departmentId`, `afterHours` (1–2160), `againAfterHours` (1–720, or empty for never), `reason`. One per subject and place (409) |
| `PUT /api/v1/control-center/escalation-rules/{id}` | `CC_DECISION_RULE_MANAGE`, password again | `version`, `afterHours`, `againAfterHours`, `active`, `reason`. An escalation not marked seen within `againAfterHours` goes a level up, at most to the third |
| `GET /api/v1/control-center/escalations` | Being an operator; `CC_DECISION_RULE_MANAGE` for `view=ALL` | Paged. `view` `MINE` (escalated to me, default) or `ALL`; `open=true` for those not yet seen. Each has `subject` (`APPROVAL`, `TASK` or `TICKET`), `requestId`, `taskId` or `ticketId`, and `level` (1 to 3) |
| `POST /api/v1/control-center/escalations/{id}/acknowledge` | Whoever it was escalated to | Marks it seen |
| `GET /api/v1/control-center/tasks/{id}/escalations` | Reaching the task | When it was escalated, to whom, and whether seen |

## Control Center support desk

Beside the console's ticket API (`/api/v1/platform/support/tickets`, which keeps notes, replies and status). Times are
ISO instants; targets are working minutes.

| Method and path | Needs | Purpose |
|---|---|---|
| `GET /api/v1/control-center/support/tickets?view=MINE\|UNASSIGNED\|ALL&search=&status=&priority=&category=&breached=&tenantId=&page=&size=` | `PLATFORM_SUPPORT_VIEW` | The queue: running tickets first, soonest due first |
| `GET /api/v1/control-center/support/tickets/{id}` | `PLATFORM_SUPPORT_VIEW` | One ticket with its triage, assignee and `sla` |
| `GET /api/v1/control-center/support/tickets/{id}/activity` | `PLATFORM_SUPPORT_VIEW` | Triage, assignment and missed targets |
| `GET /api/v1/control-center/support/tickets/{id}/rating` | `PLATFORM_SUPPORT_VIEW` | The customer's rating: `score` (1–5), `comment`, `ratedBy`, `ratedAt`, `changedAt`; `null` data when there is none |
| `PUT /api/v1/control-center/support/tickets/{id}/triage` | `PLATFORM_SUPPORT_WORK` | `{ version, category, priority, severity }`; 409 when stale |
| `PUT /api/v1/control-center/support/tickets/{id}/assignee` | `PLATFORM_SUPPORT_WORK` | `{ employeeId }` or `{}` for nobody; others' tickets need `CC_TICKET_ASSIGN` (403) |
| `GET /api/v1/control-center/support/categories` | `PLATFORM_SUPPORT_VIEW` | Categories |
| `GET /api/v1/control-center/support/assignees` | `PLATFORM_SUPPORT_WORK` | Who can have tickets, their open count, and `me` |
| `GET /api/v1/control-center/support/sla-policies` | `PLATFORM_SUPPORT_VIEW` | Targets for each priority, with `warnPercent`, `escalateAfterMinutes` and `escalateAgainHours` |
| `PUT /api/v1/control-center/support/sla-policies/{priority}` | `CC_SLA_MANAGE`, step-up | `{ version, firstResponseMinutes, resolutionMinutes, warnPercent (50–95), escalateAfterMinutes (0–27000 working minutes after a miss, empty for never), escalateAgainHours (1–720, empty for never), reason }` |
| `GET` / `PUT /api/v1/control-center/support/hours` | `PLATFORM_SUPPORT_VIEW` / `CC_SLA_MANAGE`, step-up | The working week: `{ days: [{ weekday, opens, closes }], reason }` |
| `GET` / `POST /api/v1/control-center/support/holidays` | `PLATFORM_SUPPORT_VIEW` / `CC_SLA_MANAGE`, step-up | `{ date, name, reason }`; 409 when already a holiday |
| `DELETE /api/v1/control-center/support/holidays/{date}?reason=` | `CC_SLA_MANAGE`, step-up | Remove a holiday (204) |

## Control Center sales

Money is in rupees. Leads and deals answer 404 to an executive who does not own them; changing someone else's is 403.
Stale versions are 409; rule breaks 422.

| Method and path | Needs | Purpose |
|---|---|---|
| `GET /api/v1/control-center/sales/leads?view=MINE\|ALL&status=&search=&page=&size=` | `CC_SALES_WORK` or `CC_SALES_VIEW_ALL` | Leads, latest first |
| `POST /api/v1/control-center/sales/leads` | `CC_SALES_WORK` | `{ company, contactName, email, phone, source, notes, tenantId, ownerId }`; another owner needs `CC_SALES_MANAGE` |
| `GET` / `PUT /api/v1/control-center/sales/leads/{id}` | read / `CC_SALES_WORK` | One lead; change it with `{ version, ..., status }` |
| `POST /api/v1/control-center/sales/leads/{id}/convert` | `CC_SALES_WORK` | `{ version, name, value, expectedCloseOn }`: the new deal (201) |
| `GET /api/v1/control-center/sales/opportunities?view=&stage=OPEN\|PROSPECTING\|...&search=&page=&size=` | read | Deals |
| `POST /api/v1/control-center/sales/opportunities` | `CC_SALES_WORK` | `{ name, company, tenantId, value, expectedCloseOn, ownerId }` |
| `GET` / `PUT /api/v1/control-center/sales/opportunities/{id}` | read / `CC_SALES_WORK` | `{ version, name, value, expectedCloseOn, tenantId, stage, lostReason }`; `WON` comes only from a proposal |
| `PUT /api/v1/control-center/sales/{leads\|opportunities}/{id}/owner` | `CC_SALES_MANAGE` | `{ ownerId }`, someone in sales |
| `GET` / `POST /api/v1/control-center/sales/{leads\|opportunities}/{id}/activities` | read / `CC_SALES_WORK` | `{ kind: CALL\|EMAIL\|MEETING\|NOTE, body, occurredAt }` |
| `GET /api/v1/control-center/sales/pipeline?view=` | read | Deals and value in each stage |
| `GET /api/v1/control-center/sales/people` | read | Who works in sales, and `me` |
| `GET /api/v1/control-center/sales/plans` | `CC_SALES_WORK` | Plans a proposal can offer, with list prices |
| `GET` / `POST /api/v1/control-center/sales/opportunities/{id}/proposals` | read / `CC_SALES_WORK` | `{ planCode, billingPeriod, listPrice (only for a plan with none), discountPercent, validUntil, notes }` |
| `GET` / `PUT /api/v1/control-center/sales/proposals/{id}` | read / `CC_SALES_WORK` | One proposal with the `approvals` of its latest submission; change a draft or refused one with `{ version, ... }` |
| `POST /api/v1/control-center/sales/proposals/{id}/submit` | `CC_SALES_WORK` | `{ version }`: asks for every approval the discount needs, or approves it at once |
| `POST /api/v1/control-center/sales/proposals/{id}/status` | `CC_SALES_WORK` | `{ version, status: SENT\|ACCEPTED\|DECLINED\|WITHDRAWN }`; accepting wins the deal |
| `GET /api/v1/control-center/sales/discount-limits` | `CC_SALES_WORK`, `CC_SALES_VIEW_ALL` or `CC_DECISION_RULE_MANAGE` | The limits |
| `PUT /api/v1/control-center/sales/discount-limits/{ruleId}` | `CC_DECISION_RULE_MANAGE`, step-up | `{ version, abovePercent, reason }` |
| `GET /api/v1/control-center/sales/stage-weights` | `CC_SALES_WORK` or `CC_SALES_VIEW_ALL` | Each open stage's weight (`PROSPECTING`, `DEMO`, `PROPOSAL`, `NEGOTIATION`) |
| `PUT /api/v1/control-center/sales/stage-weights/{stage}` | `CC_SALES_MANAGE`, step-up | `{ version, weightPercent, reason }`, 0 to 100; 422 when a later stage would be weighted below an earlier one. Audited as `SALES_STAGE_WEIGHT_CHANGED` |

`GET /api/v1/control-center/approval-rules` now gives each rule `askedDirectly`; a rule that is not cannot be asked for
with `POST /api/v1/control-center/approvals` (422).

## Control Center HR

Leave, attendance and one's own record need only Control Center access; the database answers with what is the caller's,
their direct reports', or, for HR, everyone's. Another person's file answers 404 to whoever may not read it.

| Method and path | Needs | Purpose |
|---|---|---|
| `GET /api/v1/control-center/hr/me` | operator | One's own personal file, with pay |
| `GET /api/v1/control-center/hr/records/{employeeId}` | the person, `CC_HR_RECORD_VIEW` | The file; pay fields null and `payVisible` false without `CC_HR_PAY_MANAGE` |
| `PUT /api/v1/control-center/hr/records/{employeeId}` | `CC_HR_RECORD_MANAGE` | `{ version, dateOfBirth, personalEmail, personalPhone, address, emergencyContactName, emergencyContactPhone, reason }` |
| `PUT /api/v1/control-center/hr/records/{employeeId}/pay` | `CC_HR_PAY_MANAGE`, step-up | `{ version, payGrade, annualCtc, reason }`; one's own is 403 |
| `GET` / `POST /api/v1/control-center/hr/records/{employeeId}/documents` | read / `CC_HR_RECORD_MANAGE` | Multipart `file` and `kind` (`OFFER_LETTER`, `CONTRACT`, `ID_PROOF`, `ADDRESS_PROOF`, `EDUCATION`, `OTHER`) |
| `GET` / `DELETE /api/v1/control-center/hr/documents/{id}` | read / `CC_HR_RECORD_MANAGE` | Download (attachment, `no-store`); remove with `?reason=` |
| `GET /api/v1/control-center/hr/holidays?year=` | operator | HR's holidays |
| `POST` / `DELETE /api/v1/control-center/hr/holidays[/{date}]` | `CC_LEAVE_MANAGE`, step-up | `{ date, name, reason }`; remove with `?reason=` |
| `GET /api/v1/control-center/hr/leave-types` | operator | Types and their days a year (`null`: no limit) |
| `POST` / `PUT /api/v1/control-center/hr/leave-types[/{code}]` | `CC_LEAVE_MANAGE`, step-up | `{ code, name, annualDays, paid, reason }` / `{ version, name, annualDays, paid, active, reason }` |
| `GET /api/v1/control-center/hr/leave/balances?employeeId=&year=` | the person, their manager, `CC_LEAVE_MANAGE` | Entitled, adjusted, taken, waiting and left for each type |
| `POST /api/v1/control-center/hr/leave/adjustments` | `CC_LEAVE_MANAGE` | `{ employeeId, leaveType, year, days, reason }`; one's own is 403 |
| `GET /api/v1/control-center/hr/leave?view=MINE\|DECIDE\|TEAM\|ALL&status=&employeeId=` | operator; `ALL` needs `CC_LEAVE_MANAGE` | Requests, each saying whether the caller decides it |
| `POST /api/v1/control-center/hr/leave` | operator | `{ leaveType, startsOn, endsOn, halfDay, reason }` |
| `POST /api/v1/control-center/hr/leave/{id}/decision` | the manager, or HR when none | `{ version, decision: APPROVED\|REJECTED, note }` (a note to refuse) |
| `POST /api/v1/control-center/hr/leave/{id}/cancel` | the person, or HR | `{ version, note }` |
| `GET /api/v1/control-center/hr/attendance?employeeId=&month=` | the person, their manager, `CC_ATTENDANCE_MANAGE` | Each day of the month |
| `POST /api/v1/control-center/hr/attendance/check-in` / `check-out` | operator | Today, India time |
| `PUT /api/v1/control-center/hr/attendance/{employeeId}/{day}` | `CC_ATTENDANCE_MANAGE` | `{ checkedInAt, checkedOutAt, reason }`; one's own is 403 |
| `GET` / `PUT /api/v1/control-center/hr/roles/{employeeId}[/{role}]` | `CC_HR_ROLE_ASSIGN` | HR roles and whether they hold them; `{ hold, reason }` |

## Control Center recruitment

Openings and candidates answer each reader with only what they may read: recruiting everything, a hiring manager their
openings' candidates, an interviewer the candidates they interview. Anyone else gets 404.

| Method and path | Needs | Purpose |
|---|---|---|
| `GET /api/v1/control-center/recruitment/openings?view=ACTIVE\|ALL&search=` | operator | Openings the caller may read |
| `POST /api/v1/control-center/recruitment/openings` | `CC_RECRUIT_MANAGE` | `{ title, description, departmentId, hiringManagerId, headcount, budgetMin, budgetMax }`; waits for approval |
| `GET /api/v1/control-center/recruitment/openings/{id}` | reader | The opening, with counts and its approval |
| `POST /api/v1/control-center/recruitment/openings/{id}/cancel` | `CC_RECRUIT_MANAGE` | `{ version, note }`; refused while an offer is out |
| `POST /api/v1/control-center/recruitment/openings/{id}/candidates` | `CC_RECRUIT_WORK` | `{ fullName, email, phone, source, referredBy, notes }`; only on an open opening |
| `GET /api/v1/control-center/recruitment/candidates?openingId=&stage=&search=` | operator | Candidates the caller may read |
| `GET /api/v1/control-center/recruitment/candidates/{id}` | reader | `{ candidate, interviews, offers, activity }`; scores hidden until the reader gives theirs, offers only to recruiting and the hiring manager |
| `PUT /api/v1/control-center/recruitment/candidates/{id}` | `CC_RECRUIT_WORK` | `{ version, fullName, email, phone, notes }` |
| `POST /api/v1/control-center/recruitment/candidates/{id}/stage` | `CC_RECRUIT_WORK` | `{ version, stage: APPLIED\|SCREENING\|INTERVIEW\|REJECTED\|WITHDRAWN, reason }` |
| `POST` / `GET /api/v1/control-center/recruitment/candidates/{id}/resume` | `CC_RECRUIT_WORK` / reader | Multipart `file`; download as an attachment, `no-store` |
| `POST /api/v1/control-center/recruitment/candidates/{id}/interviews` | `CC_RECRUIT_WORK` | `{ round, mode, scheduledAt, durationMinutes, panel: [employeeId] }` |
| `POST /api/v1/control-center/recruitment/interviews/{id}/cancel` | `CC_RECRUIT_WORK` | `{ version }` |
| `POST /api/v1/control-center/recruitment/interviews/{id}/scorecard` | a panel member | `{ rating: 1..5, recommendation, notes }`; once, after it starts |
| `GET /api/v1/control-center/recruitment/interviews/mine?upcoming=` | operator | Interviews the caller is on |
| `POST /api/v1/control-center/recruitment/candidates/{id}/offers` | `CC_RECRUIT_MANAGE` | `{ annualCtc, joinsOn }`; above budget waits for `CC_HIRING_APPROVE` |
| `POST /api/v1/control-center/recruitment/offers/{id}/settle` | `CC_RECRUIT_MANAGE` | `{ version, outcome: ACCEPTED\|DECLINED\|WITHDRAWN, note }` |
| `POST /api/v1/control-center/recruitment/candidates/{id}/employee` | `CC_EMPLOYEE_MANAGE`, step-up | `{ workEmail, reason }`; from the joining day |
| `GET` / `PUT /api/v1/control-center/recruitment/settings` | recruiting / `CC_RECRUIT_SETTINGS`, step-up | `{ version, retentionMonths, reason }` |
| `GET /api/v1/control-center/recruitment/people` | recruiting | Employees to name as hiring manager, referrer or interviewer |

## Control Center pipeline steps

`{pipeline}` is `OPPORTUNITY` (sales deals) or `CANDIDATE` (recruitment candidates); any other is 404. Keeping steps
needs `CC_SALES_MANAGE` for deals and `CC_RECRUIT_SETTINGS` for candidates.

| Endpoint | Who | Notes |
|---|---|---|
| `GET /api/v1/control-center/pipelines/{pipeline}/stages` | Being an operator | Every step: `{ id, pipeline, status, name, position, active, version, records }` |
| `POST /api/v1/control-center/pipelines/{pipeline}/stages` | Keeping its steps, password again | `{ status, name, position?, reason }`; an open status only, at most ten active in each (422), names unique in their status (409) |
| `PUT /api/v1/control-center/pipelines/{pipeline}/stages/{id}` | Keeping its steps, password again | `{ version, name, position, active, reason }`. Switched off, its records move to the status's next step |
| `DELETE /api/v1/control-center/pipelines/{pipeline}/stages/{id}?version=&reason=` | Keeping its steps, password again | Only when nothing is at it (422) |
| `GET /api/v1/control-center/pipelines/{pipeline}/records/{id}` | Reading the record | `{ status, stageId, stageName, version, open, choices: [{ id, name }] }` |
| `PUT /api/v1/control-center/pipelines/{pipeline}/records/{id}` | Working on the record | `{ version, status, stageId? }`. Another status follows the record's own rules: no winning a deal here, no offer for a candidate (422) |
| `GET /api/v1/control-center/pipelines/{pipeline}/board?view=&openingId=` | Reading deals or candidates | Open records the reader sees, at most 300: `{ pipeline, stages, cards: [{ id, number, title, detail, status, stageId, value, ownerName, since, version }], truncated }` |

## Control Center department performance

| Endpoint | Who | Notes |
|---|---|---|
| `GET /api/v1/control-center/performance` | Being an operator | `{ units: [{ departmentId, departmentCode, departmentName, teamId, teamName }], measures: [{ code, departmentCode, name, description, unit, better }] }`: the departments (no team) and teams the reader may see, and every measure. `unit` is `COUNT`, `PERCENT`, `HOURS`, `DAYS` or `RUPEES`; `better` is `HIGHER` or `LOWER` |
| `GET /api/v1/control-center/performance/departments/{departmentId}?teamId=&months=` | Seeing it | `months` 1 to 12, 12 by default. `{ unit, months: ["YYYY-MM", ...], lines: [{ measure, figures: [{ month, soFar, value, basis }] }] }`: every month asked for and this one, so far. A month not recorded has no figure; `value` null is nothing to measure; `basis` is how many records a share or median is of. 404 for a department or team the reader does not see. Each figure also has `targetComparison` (`AT_LEAST`, `AT_MOST` or null), `targetValue` and `met` (null without a target or a value) |
| `GET /api/v1/control-center/performance/departments/{departmentId}/targets` | Seeing the department as a whole | Every target set: `[{ measureCode, comparison, value, fromMonth, setBy, setAt, reason }]` |
| `PUT /api/v1/control-center/performance/departments/{departmentId}/targets` | `CC_PERFORMANCE_MANAGE`, password again | `{ measureCode, comparison: AT_LEAST\|AT_MOST\|NONE, value, fromMonth: "YYYY-MM", reason }`. 422 for someone in the department, a measure not the department's, a share above 100, or a month before this one. Answers with the department's targets |

A department that missed a target last month is told once the month is recorded (`PERFORMANCE_TARGET_MISSED`): its head
and everyone holding `CC_PERFORMANCE_MANAGE` outside it, or the Super Admins when nobody holding it is outside it. The
`PERFORMANCE` dataset is opened and read like the others.

## Control Center promotion codes

| Method and path | Needs | Purpose |
|---|---|---|
| `GET /api/v1/control-center/promotions?status=DRAFT\|IN_REVIEW\|LIVE\|PAUSED\|ENDED&search=` | promotion reader | Codes, with uses, paid uses and the discount given on paid invoices |
| `POST /api/v1/control-center/promotions` | `CC_PROMOTION_MANAGE` | `{ code, description, percent (0.01–50), startsOn, endsOn, maxUses, planIds, cycles }`; a draft. 409 when the code is taken |
| `GET /api/v1/control-center/promotions/{id}` | promotion reader | `{ promotion, redemptions }`; `mine` when the reader wrote or changed it |
| `PUT /api/v1/control-center/promotions/{id}` | `CC_PROMOTION_MANAGE` | The same terms with `version`; drafts only |
| `POST /api/v1/control-center/promotions/{id}/submit` | `CC_PROMOTION_MANAGE` | `{ version }` |
| `POST /api/v1/control-center/promotions/{id}/decision` | `PLATFORM_BILLING_MANAGE`, not the writer | `{ version, decision: APPROVE\|RETURN, note }`; returning needs a note |
| `POST /api/v1/control-center/promotions/{id}/state` | `CC_PROMOTION_MANAGE` or `PLATFORM_BILLING_MANAGE` | `{ version, action: PAUSE\|RESUME\|END, note }`; ending needs a note |

## Control Center datasets, reports, segments, forecasts, schedules and exports

A dataset is read only by a Super Admin, or by someone holding `PLATFORM_ANALYTICS_VIEW` and a role it is open to (403
otherwise). The team that owns it opens it: Customers and revenue `PLATFORM_BILLING_MANAGE`, Usage
`PLATFORM_CUSTOMER_MANAGE`, Support `CC_SLA_MANAGE`, Sales `CC_SALES_MANAGE`. Figures cover whole months, at most 24 at a
time, a year to this month by default.

| Method and path | Needs | Purpose |
|---|---|---|
| `GET /api/v1/control-center/analytics/datasets` | analytics, `CC_DATASET_REQUEST` or an owner | Each dataset with its columns (`name`, `label`, `type`: TEXT, NUMBER, MONTH, DATE, BOOLEAN), `readable` and `owns` |
| `GET /api/v1/control-center/analytics/datasets/access` | as above | Requests and openings, for those who ask and the owners; `mayDecide`, `mayClose` |
| `GET /api/v1/control-center/analytics/roles` | `CC_DATASET_REQUEST` | Active roles other than Super Admin, to ask for |
| `POST /api/v1/control-center/analytics/datasets/{code}/access` | `CC_DATASET_REQUEST` | `{ roleId, reason }`; 409 when already asked for or open; 422 for Super Admin or an inactive role. Notifies the owners |
| `POST /api/v1/control-center/analytics/datasets/access/{id}/decision` | the dataset's owner | `{ version, decision: OPEN\|REFUSE, note }`; refusing needs a note; 422 for whoever asked; notifies them |
| `POST /api/v1/control-center/analytics/datasets/access/{id}/close` | `CC_DATASET_REQUEST` or the owner | `{ version, reason }` |
| `POST /api/v1/control-center/analytics/preview` | `PLATFORM_ANALYTICS_VIEW` | `{ datasetCode, definition, from, to }`; runs a definition without saving it |
| `GET` / `POST /api/v1/control-center/analytics/reports` | `PLATFORM_ANALYTICS_VIEW` | One's own reports and those shared over a dataset one reads; `{ name, description, datasetCode, definition, shared }` |
| `GET` / `PUT` / `DELETE /api/v1/control-center/analytics/reports/{id}` | `PLATFORM_ANALYTICS_VIEW` | Only its maker changes or deletes it (`version`) |
| `GET /api/v1/control-center/analytics/reports/{id}/result?from=&to=` | `PLATFORM_ANALYTICS_VIEW` | `{ grouped, chart, columns, rows, sourceRows, truncated, forecast, series, chartRows }`; the first 1,000 rows |
| `POST /api/v1/control-center/analytics/reports/{id}/exports` | `PLATFORM_ANALYTICS_EXPORT` | `{ from, to, reason, includeForecast }`; every row as CSV, audited as `ANALYTICS_EXPORTED` with its row count. With `includeForecast`, the columns `Kind` (Actual or Forecast), `Low (80%)` and `High (80%)` follow |
| `GET` / `POST /api/v1/control-center/analytics/segments` | `PLATFORM_ANALYTICS_VIEW` | One's own segments and those shared over a dataset one reads; `{ name, description, datasetCode, conditions, shared }`, 1 to 20 conditions. Numbered `SG-000001` |
| `POST /api/v1/control-center/analytics/segments/preview` | `PLATFORM_ANALYTICS_VIEW` | `{ datasetCode, conditions, from, to, month }`; who would be in it, without saving |
| `GET` / `PUT` / `DELETE /api/v1/control-center/analytics/segments/{id}` | `PLATFORM_ANALYTICS_VIEW` | Only its maker changes or deletes it (`version`); 422 when it would stop being shared under a shared report. Audited as `SEGMENT_CREATED`, `SEGMENT_CHANGED`, `SEGMENT_DELETED` |
| `GET /api/v1/control-center/analytics/segments/{id}/result?from=&to=&month=` | `PLATFORM_ANALYTICS_VIEW` | `{ month, sizes: [{ month, organisations }], members: [{ organisation, rows }] }`: members of `month`, by default the period's last month up to this one |
| `GET /api/v1/control-center/analytics/report-schedules` | `PLATFORM_ANALYTICS_VIEW` | One's own schedules (a Super Admin sees all): `{ reportId, reportNumber, frequency, months, reason, status, pausedReason, nextRunAt, lastRunAt, lastExportId, mine, version }` |
| `PUT /api/v1/control-center/analytics/reports/{id}/schedule` | `PLATFORM_ANALYTICS_EXPORT` | `{ version, frequency: WEEKLY\|MONTHLY, months, reason }`: subscribes oneself (no `version`; 409 when already subscribed) or changes and resumes one's schedule. Only to a report one sees, over a dataset open to one (403). Audited as `REPORT_SCHEDULED`, `REPORT_SCHEDULE_CHANGED` |
| `DELETE /api/v1/control-center/analytics/report-schedules/{id}?version=` | `PLATFORM_ANALYTICS_VIEW` | Only its subscriber stops it (403). Audited as `REPORT_SCHEDULE_STOPPED` |
| `GET /api/v1/control-center/analytics/exports` | `PLATFORM_ANALYTICS_EXPORT` | One's own exports (a Super Admin sees all), with `available` |
| `GET /api/v1/control-center/analytics/exports/{id}/file` | `PLATFORM_ANALYTICS_EXPORT` | The CSV, for its maker, for seven days, while the dataset is still open to them |

A `definition` is `{ columns, filters: [{ column, op, value }], groupBy, measure: { fn, column }, chart }`. Without
`groupBy` it shows the chosen columns of each row; with it, one figure (`COUNT`, `SUM`, `AVG`, `MIN`, `MAX`; all but
`COUNT` of a number) for each value, as `BAR`, or `LINE` when grouped by a month or date. `op` is one of `EQ`, `NE`, `GT`,
`GTE`, `LT`, `LTE` (numbers, months and dates), `CONTAINS` (text), `EMPTY`, `NOT_EMPTY`. A column the dataset lacks is 422.
On `organisation`, `IN_SEGMENT` and `NOT_IN_SEGMENT` take a segment's id: a row is in it when its organisation was in the
segment in the row's `month`. A segment the reader cannot see, or over a dataset not open to them, is 403, without naming
it; a shared report may use only shared segments (422). A segment's own conditions may not name a segment.

`forecastMonths` (1 to 12) is allowed only grouped by `month` as a `LINE`. `forecast` is then `{ method: LINEAR_TREND,
months, basedOn, firstMonth, lastMonth, points: [{ month, value, low, high }], backtestError, partialMonth, note }`: a
least-squares line through the complete months of the period (a month without rows is 0 for `COUNT` and `SUM`, and left
out otherwise), with an 80% prediction interval; counts and totals never go below 0. The current month is
`partialMonth`, shown but not used. With fewer than six complete months, `points` is empty and `note` says why.
`backtestError` is the line fitted without the last three complete months, its misses on them as a percentage of their
total; empty when they were all 0.

`splitBy`, a second column other than `groupBy`, splits each group's figure by its values. `rows` are then `[group,
split value, figure]` for every pair, `series` (at most eight) is what the chart draws: the seven largest values by their
figure over the period and, when there are more, `{ other: true }` for the rest together, worked out from their rows.
`chartRows` are `[group, series index, figure]`. A split report has no forecast (422), and its export lists every pair.

A schedule runs weekly (Mondays, covering the last complete month) or monthly (the 1st, covering the last `months`, 1 to
12) at 09:00 India time. Each run is an ordinary export, made as the subscriber with their reason, and tells them by
notification (`REPORT_DELIVERED`, emailed with a link and no figures). When it cannot run for them (the report is deleted
or no longer shared, its dataset is closed to them, or they may no longer export), it is paused with the reason,
audited as `REPORT_SCHEDULE_PAUSED`, and they are told (`REPORT_SCHEDULE_PAUSED`).

The Customers and Usage datasets show each organisation's plan, billing cycle and status as they stood at the month's end
(now, for the month under way), with `planAsOf`: `Recorded`, from the subscription history; `From invoices`, before the
history began, from the latest invoice paid by then; or `Current`, on trial before any invoice, on the first plan known.
Usage's limits are the plan's as it stood.

Each dataset row also carries its organisation's key, `_org`, so that segments match organisations exactly. It is not a
column: it cannot be shown, filtered, grouped or exported, and no response carries it.

Promotion readers: `CC_PROMOTION_MANAGE`, `PLATFORM_BILLING_VIEW`, `PLATFORM_BILLING_MANAGE` or `CC_SALES_VIEW_ALL`.

## Control Center knowledge base

| Method and path | Needs | Purpose |
|---|---|---|
| `GET /api/v1/control-center/knowledge-base?view=PUBLISHED\|WORKING\|REVIEW\|DUE\|ALL&audience=&category=&search=` | support reader | Articles |
| `POST /api/v1/control-center/knowledge-base` | `PLATFORM_SUPPORT_WORK` | `{ title, summary, body, audience: INTERNAL\|CUSTOMER, category }`; a new draft |
| `GET /api/v1/control-center/knowledge-base/{id}` | support reader | `{ article, versions }`; `owned` when the reader owns it, `mine` on versions they wrote |
| `PUT /api/v1/control-center/knowledge-base/{id}/draft` | `PLATFORM_SUPPORT_WORK` | `{ version, title, summary, body, audience, category }`; starts a draft from the published version if needed |
| `POST /api/v1/control-center/knowledge-base/{id}/submit` / `discard` | `PLATFORM_SUPPORT_WORK` | `{ version }`; discard answers `{ gone }` |
| `POST /api/v1/control-center/knowledge-base/{id}/decision` | `CC_KB_PUBLISH`, not the writer | `{ version, decision: PUBLISH\|RETURN, note }`; returning needs a note |
| `PUT /api/v1/control-center/knowledge-base/{id}/care` | `CC_KB_PUBLISH` | `{ version, ownerId, reviewMonths: 1..24 }` |
| `POST /api/v1/control-center/knowledge-base/{id}/reviewed` | the owner or `CC_KB_PUBLISH` | `{ version }`; next review from today |
| `POST /api/v1/control-center/knowledge-base/{id}/retire` | `CC_KB_PUBLISH` | `{ version, note }` |
| `GET /api/v1/control-center/knowledge-base/tickets/{ticketId}` | support reader | Linked articles, then published ones of the ticket's category |
| `PUT /api/v1/control-center/knowledge-base/tickets/{ticketId}/articles/{articleId}` | `PLATFORM_SUPPORT_WORK` | `{ linked }`; only a published article |
| `GET /api/v1/support/articles?category=&search=` | any member | Published customer articles |
| `GET /api/v1/support/articles/{id}` | any member | One, with its text; 404 for anything else |

## Control Center sign-in monitoring

| Method and path | Needs | Purpose |
|---|---|---|
| `GET /api/v1/control-center/security/sign-ins?userId=&address=&outcome=SUCCESS\|FAILED\|...&search=` | security reader | Every sign-in, latest first: email, outcome, address, device, whether an operator |
| `GET /api/v1/control-center/security/sign-in-alerts?view=OPEN\|ALL` | security reader | Alerts raised from sign-ins |
| `GET /api/v1/control-center/security/sign-in-alerts/{id}` | security reader | `{ alert, account, recent }`: the account (never its organisations' data) and its, or the address's, recent sign-ins |
| `POST /api/v1/control-center/security/sign-in-alerts/{id}/decision` | `CC_SECURITY_WORK` | `{ version, decision: ACKNOWLEDGED\|DISMISSED, note }`; dismissing needs a note |
| `POST /api/v1/control-center/security/sign-in-alerts/{id}/incident` | `CC_SECURITY_WORK` | `{ version, severity, note }`; answers `{ incidentId }` |
| `POST /api/v1/control-center/security/accounts/{userId}/sign-out` | `CC_ACCOUNT_SIGN_OUT`, step-up | `{ reason }`; 204. Ends every session at once |
| `GET` / `PUT /api/v1/control-center/security/sign-in-settings` | security reader / `CC_SECURITY_POLICY_MANAGE`, step-up | `{ version, retentionDays, stuffingAccounts, stuffingMinutes, reason }` |

## Control Center security

Incidents need only Control Center access: the database answers with every incident to security and with their own to
anyone else, and another's incident is 404. Vulnerabilities and access reviews are security's.

| Method and path | Needs | Purpose |
|---|---|---|
| `GET /api/v1/control-center/security/incidents?view=MINE\|OPEN\|ALL&status=&severity=&search=` | operator | Incidents, most severe first |
| `POST /api/v1/control-center/security/incidents` | operator | `{ title, description, category, severity: SEV1..SEV4, organisationId, detectedAt }` |
| `GET /api/v1/control-center/security/incidents/{id}` | the reporter, `CC_SECURITY_VIEW` or `CC_SECURITY_WORK` | `{ incident, activity, mine }` |
| `PUT /api/v1/control-center/security/incidents/{id}` | `CC_SECURITY_WORK`; closing `CC_SECURITY_MANAGE` | `{ version, severity, status, rootCause, lessons }`; closing needs the root cause |
| `POST /api/v1/control-center/security/incidents/{id}/notes` | the reporter, `CC_SECURITY_WORK` | `{ body }` |
| `PUT /api/v1/control-center/security/{incidents\|vulnerabilities}/{id}/owner` | `CC_SECURITY_WORK` to take one nobody has; else `CC_SECURITY_MANAGE` | `{ ownerId }`, null for nobody |
| `GET /api/v1/control-center/security/people` | `CC_SECURITY_WORK` | Who may own security work |
| `GET /api/v1/control-center/security/vulnerabilities?view=MINE\|OPEN\|OVERDUE\|ALL&severity=&search=` | `CC_SECURITY_VIEW`, `CC_SECURITY_WORK` or `CC_SECURITY_MANAGE` | Soonest deadline first |
| `POST /api/v1/control-center/security/vulnerabilities` | `CC_SECURITY_WORK` | `{ title, description, severity: CRITICAL..LOW, cvss, asset, source, foundOn }`; due by the severity's deadline |
| `GET` / `PUT /api/v1/control-center/security/vulnerabilities/{id}` | read / `CC_SECURITY_WORK` | `{ version, severity, cvss, status, note }`; fixed or false positive needs a note |
| `POST /api/v1/control-center/security/vulnerabilities/{id}/risk-exception` | `CC_SECURITY_WORK` | `{ expiresOn, reason }`; answers `{ approvalRequestId }`, decided by `CC_RISK_ACCEPT` |
| `GET /api/v1/control-center/security/policies` | read | Days to fix each severity |
| `PUT /api/v1/control-center/security/policies/{severity}` | `CC_SECURITY_POLICY_MANAGE`, step-up | `{ version, fixDays, reason }` |
| `GET` / `POST /api/v1/control-center/security/access-reviews` | `CC_ACCESS_REVIEW` or `_MANAGE` / `CC_ACCESS_REVIEW_MANAGE` | `{ name, dueOn }`; one open at a time (409) |
| `GET /api/v1/control-center/security/access-reviews/{id}` | `CC_ACCESS_REVIEW` or `_MANAGE` | `{ review, items }`, each line saying whether the caller may decide and revoke it |
| `POST /api/v1/control-center/security/access-reviews/items/{itemId}/decision` | `CC_ACCESS_REVIEW`; revoking step-up | `{ decision: KEEP\|REVOKE, note }`; one's own is 403 |
| `POST /api/v1/control-center/security/access-reviews/{id}/close` | `CC_ACCESS_REVIEW_MANAGE` | Once every line is decided |

## Control Center notifications

Every operator reads only their own; being an operator is all these need. A notification of someone else answers 404.

| Method and path | Needs | Purpose |
|---|---|---|
| `GET /api/v1/control-center/notifications?unread=&page=&size=` | `PLATFORM_ADMIN` | Your notifications, newest first |
| `GET /api/v1/control-center/notifications/unread-count` | `PLATFORM_ADMIN` | `{ count }` for the bell |
| `POST /api/v1/control-center/notifications/{id}/read` | `PLATFORM_ADMIN` | Mark one read (204) |
| `POST /api/v1/control-center/notifications/read-all` | `PLATFORM_ADMIN` | Mark all read (204) |
| `GET /api/v1/control-center/notifications/preferences` | `PLATFORM_ADMIN` | Each type, and whether it is also emailed |
| `PUT /api/v1/control-center/notifications/preferences/{type}` | `PLATFORM_ADMIN` | `{ emailEnabled }`; an unknown type answers 422 |

## Control Center organisation

Under `/api/v1/control-center`. Reading is limited to what the caller's roles reach: anyone else is a 404. Changes need the
password again and a `reason`. Rules are refused with 422, a stale `version` or a taken name, code or email with 409.

| Method and path | Needs | Purpose |
|---|---|---|
| `GET /departments`, `GET /teams` | Any `CC_ORG_` or `CC_EMPLOYEE_` permission | All of them, with their head or lead and how many people |
| `POST /departments` | `CC_ORG_MANAGE` | `code`, `name`, `description` |
| `PUT /departments/{id}` | `CC_ORG_MANAGE` | `version`, `name`, `description`, `headId`, `active`. Closed only once empty |
| `POST /teams` | `CC_ORG_MANAGE` | `departmentId`, `name`, `description` |
| `PUT /teams/{id}` | `CC_ORG_MANAGE` | `version`, `name`, `description`, `leadId`, `active`. A team stays in its department |
| `GET /employees` | `CC_EMPLOYEE_VIEW` or `_MANAGE` | `q`, `departmentId`, `teamId`, `managerId`, `status`, `page`, `size` up to 100. Without a status, everyone who has not left. `ANY` is everyone |
| `POST /employees` | `CC_EMPLOYEE_MANAGE` | `fullName`, `email`, `designation`, `departmentId`, `teamId`, `managerId`, `status`, `joinedOn` |
| `GET /employees/{id}` | `CC_EMPLOYEE_VIEW` or `_MANAGE` | `roles` is null to someone who may not read roles |
| `PUT /employees/{id}` | `CC_EMPLOYEE_MANAGE` | The whole position from `effectiveOn`, with `version`. Leaving (`EXITED`) is refused (422) while any open work is still theirs |
| `GET /employees/{id}/open-work` | `CC_EMPLOYEE_MANAGE`, reaching them | `[{ kind, id, number, title, link, since }]`, `kind` one of `TASK`, `TICKET`, `LEAD`, `DEAL`, `VULNERABILITY`, `INCIDENT`, `OPENING`, `INTERVIEW`, `ESCALATION` |
| `POST /employees/{id}/hand-over` | `CC_EMPLOYEE_MANAGE`, reaching them, password again | `{ kind, toEmployeeId, reason }`: every open item of the kind to one person able to do it (422 otherwise). Answers with what is still theirs |
| `GET /employees/{id}/history` | `CC_EMPLOYEE_VIEW` or `_MANAGE` | Everything as it was after each change, latest first |
| `GET /hierarchy` | `CC_EMPLOYEE_VIEW` or `_MANAGE` | Everyone here now, with their manager |

## Platform operations

All under `/api/v1/platform`, and all need `PLATFORM_ADMIN`. A critical action refused with `REAUTHENTICATION_REQUIRED`
may be sent again after `POST /reauthenticate`.

| Method and path | Also needs | Purpose |
|---|---|---|
| `POST /reauthenticate` | | Confirm the password for 10 minutes. A wrong one gives `REAUTHENTICATION_FAILED` |
| `GET /operators` | `PLATFORM_AUDIT_VIEW` | List operators |
| `POST /operators` | `PLATFORM_OPERATOR_MANAGE` | Add an operator by email, role and reason |
| `PUT /operators/{userId}` | `PLATFORM_OPERATOR_MANAGE` | Change role or active state, with a reason |
| `GET /audit-logs`, `GET /audit-logs/export` | `PLATFORM_AUDIT_VIEW` | Filter by `q`, `action`, `entityType`, `from`, `to` |
| `GET /email-logs` | | Filter by `q`, `status`, `retryable` |
| `POST /organisations/{tenantId}/notifications/{notificationId}/retry-email` | `PLATFORM_CUSTOMER_MANAGE` | Send a given-up email again |
| `GET /notifications` | | Billing notices, by `type` |
| `GET /jobs`, `GET /jobs/{job}/runs` | | Job health and recent runs |

## Platform console

| Method and path | Also needs | Purpose |
|---|---|---|
| `GET /api/v1/platform-notices` | Any member, not `PLATFORM_ADMIN` | Maintenance state, support email and today's announcements |
| `GET`, `POST /api/v1/support/tickets` | Any member | The caller's own requests, or all of the organisation's with `TENANT_MANAGE`. `POST` takes `subject`, `message` and returns `id` |
| `GET /api/v1/support/tickets/{id}`, `GET .../{id}/messages` | Any member who can see it | The request, and its messages and support's replies. Internal notes never appear. Unknown or someone else's is `404` |
| `GET /api/v1/support/tickets/{id}/rating` | Any member who can see it | `score` and `comment` (or null), `ratedAt`, `changeUntil` (14 days after it was resolved; null while not resolved) and `canRate` |
| `PUT /api/v1/support/tickets/{id}/rating` | Any member who can see it | `score` 1–5, `comment` up to 2,000. `422` before it is resolved or more than 14 days after. A 1 or 2 tells whoever had it and Support's leads |
| `POST /api/v1/support/tickets/{id}/replies` | Any member who can see it | `body`. Reopens a ticket that was waiting for the customer or resolved. A closed one is `422` |
| `GET /api/v1/platform/settings` | | Read settings |
| `PUT /api/v1/platform/settings` | `PLATFORM_SETTINGS_MANAGE`, password | Save, with `version` and `reason` |
| `GET /api/v1/platform/announcements` | | List |
| `POST /api/v1/platform/announcements`, `PUT .../{id}` | `PLATFORM_CUSTOMER_MANAGE` | Create or save, with `version` and `reason`. Optional `email: true` also emails every active member it reaches, once per organisation, on or after `startsOn` |
| `GET /api/v1/platform/support/tickets` | | Filter by `tenantId`, `status` |
| `POST /api/v1/platform/support/tickets` | `PLATFORM_CUSTOMER_MANAGE` | Open with `tenantId`, `subject`, `note` |
| `PUT /api/v1/platform/support/tickets/{id}/status` | `PLATFORM_CUSTOMER_MANAGE` | Change status, with `version` |
| `GET`, `POST /api/v1/platform/support/tickets/{id}/notes` | `POST` needs `PLATFORM_CUSTOMER_MANAGE` | Read or add notes. `toCustomer: true` sends a reply the customer sees, only on a ticket they raised (`422` otherwise). Notes show `shared` |
| `GET /api/v1/platform/support/organisations/{tenantId}/errors` | | Failed emails in the last 30 days |

## Recall hold on dispatch

A batch is held while a recall that is not closed (`OPEN` or `PENDING_CLOSURE`) started from it, or from any batch it
was made from. `POST /dispatches` with a held batch returns `422 RECALL_HOLD`, naming the batches and recalls.

`recallOverrideReason` on the same request lets the goods out. The caller needs `RECALL_MANAGE`, or the answer is
`403`. The dispatch is audited as `RECALL_HOLD_OVERRIDDEN` with the recalls and the reason, and its customer is added to
each recall's contact list in the same transaction. Closing the recall releases the hold.

Goods that left before their recall closed go back into stock afterwards only for someone with `RECALL_MANAGE`
(`422 RECALL_HOLD` otherwise): accepting an inspected return needs `recallReleaseReason` on the disposition, and reversing
a dispatch needs its usual reason. Both are audited as `RECALL_STOCK_RESTORED`.


## Manufacturing

All under `/api/v1/manufacturing`. Reading needs `MANUFACTURING_VIEW`. The `MANUFACTURING` plan feature carries
every permission below; after a downgrade only `MANUFACTURING_VIEW` stays. See [MANUFACTURING.md](MANUFACTURING.md).

| Method and path | Also needs | Purpose |
|---|---|---|
| `GET /settings`, `PUT /settings` | `PUT`: `MANUFACTURING_MANAGE` | `manufacturingModel` (DISCRETE, PROCESS, HYBRID), `separateApprover`, and optionally `workOrderRequiresBom` (default true), `workOrderRequiresRouting`, `reserveOnRelease`, `startRequiresMaterials` and `allowOverIssue` (all default false), `operationsInSequence` (default true), `operationRequiresMachine` (default false) and `overReportPercent` (0 to 100, default 0); left out, those keep their value. A model that products still use cannot be dropped |
| `GET /products/{productId}/settings`, `PUT ...` | `PUT`: `MANUFACTURING_MANAGE` | How one product is made. `manufacturingModel` is null while a hybrid organisation has not chosen |
| `GET /work-centers`, `POST /work-centers` | `POST`: `MANUFACTURING_MANAGE` | Filter by `q`, `facilityId`. Limited members see their facilities only |
| `GET /work-centers/{id}`, `PUT ...`, `DELETE ...` | `MANUFACTURING_MANAGE` to change | Detail with machines. `DELETE` archives, and is refused while a machine is not inactive |

Since phase 7 a work centre also takes `capacityUnits` (1 to 1000, default 1; used only when it has no active machines) and optional `labourRate`, `machineRate` and `overheadRate` per hour, in the organisation's currency; a `PUT` without a rate clears it. Facility shifts (`POST /api/v1/facilities/{id}/shifts`) take optional `breakMinutes` (default 0) and `daysOfWeek` (Monday 1, Tuesday 2 … Sunday 64, added together; default 127, every day). A work centre's `shiftIds` lists the facility shifts it works (at most 20, all
active shifts of its own facility; empty or left out, it works all of them); only those count toward its capacity and
machine availability. `POST /api/v1/facilities/{id}/holidays` (`date`, `name`; `409` when the day is already one) and
`DELETE /api/v1/facilities/{id}/holidays/{holidayId}` keep the facility's holidays, returned from the start of this
year on as `holidays` in the facility detail; no shift works on a holiday, for scheduling, OEE and availability alike.
Both are audited (`HOLIDAY_ADDED`, `HOLIDAY_REMOVED`).
See [Holidays and days off](#holidays-and-days-off) for state holidays and weekly offs.

| Method and path | Also needs | Purpose |
|---|---|---|
| `GET /machines`, `POST /machines` | `POST`: `MANUFACTURING_MANAGE` | Filter by `q`, `workCenterId`, `status` |
| `GET /machines/{id}`, `PUT ...` | `PUT`: `MANUFACTURING_MANAGE` | Detail with the last 100 status changes |
| `GET /machines/{id}/instruments`, `POST ...` (`instrumentId`), `DELETE .../{instrumentId}` | `MANUFACTURING_MANAGE` to change | Instruments kept at the machine. Only instruments of the machine's facility that are not retired. Each change returns the list |
| `POST /machines/{id}/status` | `MANUFACTURING_MANAGE` | `status` and `reason`. Only allowed transitions; a reason for maintenance, breakdown and inactive |
| `GET /boms`, `POST /boms` | `POST`: `BOM_MANAGE` | Filter by `q` (product), `productId`, `status`. `POST` takes `productId`, `changeNote`, `baseQuantity`, and `copyFromId` or `fromProductMaterials` |
| `GET /boms/{id}`, `PUT ...`, `DELETE ...` | `BOM_MANAGE` to change | `DELETE` discards a draft that was never submitted |
| `POST /boms/{id}/lines`, `PUT .../lines/{lineId}`, `DELETE ...` | `BOM_MANAGE` | One of `materialId` or `componentProductId`, `quantity`, `uomId`, `scrapPercent`, `scales`, `notes`. Draft only |
| `POST /boms/{id}/submit` | `BOM_MANAGE` | Needs at least one line |
| `POST /boms/{id}/send-back`, `/approve`, `/retire` | `BOM_APPROVE` | `approve` takes optional `effectiveFrom` (today or later) and `note` |
| `GET /boms/{id}/explosion?quantity=&on=` | | Every level, in each component's unit, with scrap, and leaf totals |
| `/recipes/...` | `RECIPE_MANAGE`, `RECIPE_APPROVE` | As `/boms`, plus `POST`/`DELETE /recipes/{id}/parameters` and `GET /recipes/{id}/scaled?batchSize=` (each line's `quantity`, and `withScrap` with its scrap allowance, which a work order of that size needs) |
| `/routings/...` | `ROUTING_MANAGE`, `ROUTING_APPROVE` | As `/boms` without lines, with `POST`/`PUT`/`DELETE /routings/{id}/operations[/{operationId}]` and `.../operations/{operationId}/parameters` |

Refusals are `422` with a message: a BOM for a process product, a circular structure, a unit that does not convert, a
change to anything that is not a draft, approval by the submitter under `separateApprover`, or an effective date before
today or before the current revision's. A second revision in progress for the same product is `409`.

### Production plans and work orders

Reading needs `WORK_ORDER_VIEW`, for plans as well as work orders. Members limited to some facilities see and change
only those facilities' plans and orders; anything else is `404`.

| Method and path | Also needs | Purpose |
|---|---|---|
| `GET /production-plans`, `POST /production-plans` | `POST`: `PRODUCTION_PLAN_MANAGE` | Filter by `q`, `status`, `facilityId`. `POST` takes `name`, `facilityId`, `periodStart`, `periodEnd`, `notes`; the number is `PP-yyyy-nnnnn` |
| `GET /production-plans/{id}`, `PUT ...` | `PUT`: `PRODUCTION_PLAN_MANAGE` | Detail with lines; each line has `orderedQuantity` (its work orders, cancelled ones aside), `remainingQuantity`, `overOrdered` and its work orders. `PUT` on drafts only; the facility cannot change |
| `POST /production-plans/{id}/lines`, `PUT .../lines/{lineId}`, `DELETE ...` | `PRODUCTION_PLAN_MANAGE` | `productId`, `quantity`, `dueDate` within the period, `notes`. Draft only |
| `POST /production-plans/{id}/approve` | `PRODUCTION_PLAN_APPROVE` | Needs a line |
| `POST /production-plans/{id}/close` | `PRODUCTION_PLAN_APPROVE` | Optional `note`. Refused while any of its work orders is open |
| `POST /production-plans/{id}/cancel` | `PRODUCTION_PLAN_APPROVE` | `reason`. Refused if any work order raised from it is not cancelled |
| `GET /work-orders`, `POST /work-orders` | `POST`: `WORK_ORDER_MANAGE` | Filter by `q` (number or product), `status`, `facilityId`, `productId`, `planId`. `POST` takes `productId`, `facilityId`, `productionLineId`, `quantity` (in the product's unit), `plannedStart`, `plannedEnd`, `priority` (LOW, NORMAL, HIGH, URGENT), `notes`, `planLineId`, `uomId` (when `quantity` is in another unit the product converts from) and `overPlanReason`. From a plan line: the plan must be approved, and product and facility must match it. Submitting an order that takes the line above its plan needs `overPlanReason` |
| `GET /work-orders/{id}`, `PUT ...` | `PUT`: `WORK_ORDER_MANAGE` | Detail: the order, `definition` (the BOM or recipe and routing a release would use or did use, and `problems` that would stop it), `materials` and `operations` frozen at release, and the status `history`. `PUT` on drafts only |
| `POST /work-orders/{id}/submit` | `WORK_ORDER_MANAGE` | DRAFT → SUBMITTED |
| `POST /work-orders/{id}/send-back` | `WORK_ORDER_APPROVE` | `note`. SUBMITTED → DRAFT |
| `POST /work-orders/{id}/approve` | `WORK_ORDER_APPROVE` | Optional `note`. SUBMITTED → APPROVED; the submitter cannot approve under `separateApprover`, except as a recorded self-review. An order above its plan is approved by someone who neither raised nor submitted it, whatever that rule says, and is audited as `WORK_ORDER_OVER_PLAN_APPROVED` with what was planned and ordered (`overPlanPlanned`, `overPlanOrdered`) |
| `POST /work-orders/{id}/release` | `WORK_ORDER_RELEASE` | APPROVED → RELEASED. Freezes the BOM or recipe and routing in effect on the planned start and writes the materials and operations |
| `POST /work-orders/{id}/start` | `WORK_ORDER_RELEASE` | RELEASED → IN_PROGRESS. Opens the production batch (`productionBatchId`, `productionBatchNumber`) |
| `POST /work-orders/{id}/hold`, `/resume` | `WORK_ORDER_RELEASE` | `hold` takes `reason`, from APPROVED, RELEASED or IN_PROGRESS; `resume` returns to that status |
| `POST /work-orders/{id}/cancel` | `WORK_ORDER_MANAGE` before approval, `WORK_ORDER_APPROVE` after | `reason`. Never once production has started. Releases the order's reservations |
| `GET /work-orders/{id}/materials` | | Per line: `required`, `issued`, `reserved`, `outstanding`, `available`, `shortage`, and `sources` (free lots or released batches in the facility); `reservations`, `consumptions` (what went into the batch and still stands), `movements`, and `shortages` as sentences |
| `POST /work-orders/{id}/reservations` | `WORK_ORDER_MATERIAL_RESERVE` | `lineNumber`, `lotId`, `quantity` (in the line's unit). Released or in progress; materials only; at most what the line still needs |
| `POST /work-orders/{id}/reservations/auto` | `WORK_ORDER_MATERIAL_RESERVE` | Reserves what every line still needs from the oldest free lots, as far as they go |
| `POST /work-orders/{id}/reservations/{reservationId}/release` | `WORK_ORDER_MATERIAL_RESERVE` | Optional `reason`. Gives back what the reservation still holds |
| `POST /work-orders/{id}/issues` | `WORK_ORDER_MATERIAL_ISSUE` | `lineNumber`, `lotId` or `sourceBatchId`, `quantity` (in the line's unit). In progress only; the order's reservations on the lot are used first; more than needed is refused unless `allowOverIssue` |
| `POST /work-orders/{id}/returns` | `WORK_ORDER_MATERIAL_ISSUE` | `consumptionId`, `quantity` (in the source's unit), `reason` |

A step from the wrong status is `422` naming the order's status; a concurrent change to the same order is `409`.
An order in progress closes as COMPLETED or PARTIALLY_COMPLETED through finished-goods receipt and close, below.

Reserve, automatic reserve, issue and return take an optional `Idempotency-Key` header (1 to 100 characters). A key
already used on the same work order returns the current materials without moving stock again. With
`startRequiresMaterials`, `start` is refused with the shortfalls; otherwise a short start is recorded in the history.
Lots from `GET /material-receipts/released-lots` and elsewhere now carry `reservedQuantity` and `facilityId`; ordinary
consumption takes only `remainingQuantity` less `reservedQuantity`.

Lots can expire. A material takes an optional `shelfLifeDays` (1 to 36500). A receipt item takes an optional
`expiryDate`; left out, it is `receivedOn` plus the material's shelf life, and one before `receivedOn` is `422`. Receipt
items, lots and a work order line's `sources` carry `expiryDate`. Released lots and sources leave out expired lots and
come first expiring first (then lots without expiry, oldest first), which automatic reservation follows. Reserving,
issuing (reserved or not) and consuming an expired lot is `422`. A lot is usable through its expiry date, in the
organisation's time zone.

A BOM or recipe line takes `alternateMaterialIds` (up to 5 active materials, not the line's own, each in a unit of the
same kind; material lines only) and returns `alternates` (`materialId`, `code`, `name`). They are frozen into the work
order's line on release. A work order line's `sources` then list the substitutes' free lots after its own, with
`substituteCode`, and `substituteAvailable` gives their free stock in the line's unit (not part of `available`).
Automatic reservation takes only the line's own material; reserving or issuing a substitute's lot counts one for one
toward the line and is audited as `WORK_ORDER_MATERIAL_SUBSTITUTED`. A material named as a substitute counts as in use
when archiving.

Work order operations now also carry `statusReason`, `operatorName`, `machineCode`, `input`, `goodQuantity`,
`rejectedQuantity`, `scrapQuantity` and `waiting`.

#### Shop floor: `/api/v1/manufacturing/operations`

Reading needs `WORK_ORDER_VIEW`. Quantities are in the work order's unit. Every change returns the operation's detail.

| Endpoint | Permission | Notes |
|---|---|---|
| `GET /operations` | | Open operations of orders in progress or on hold, running first. `status` (repeatable), `facilityId`, `workCenterId`, `mine`, `q` (order number or product), paged |
| `GET /operations/{id}` | | `operation` (with `input`, `processed`, `goodQuantity`, `rejectedQuantity`, `scrapQuantity`, `reworkQuantity`, `waiting`), `instructions`, planned and running times, `parameters`, `reports`, `measurements`, `events`, `machines` at its work centre, `operators` who may run it, `batchStatus`, and its quality `gates` |
| `POST /operations/{id}/start` | `PRODUCTION_EXECUTE` | Optional `machineId`. Ready operations of orders in progress |
| `POST /operations/{id}/pause` | `PRODUCTION_EXECUTE` | `category` (stop reason), optional `reason` |
| `POST /operations/{id}/resume` | `PRODUCTION_EXECUTE` | |
| `POST /operations/{id}/reports` | `PRODUCTION_EXECUTE` | `quantity`, `goodQuantity`, `rejectedQuantity`, `scrapQuantity` (must add up to `quantity`), optional `reworkQuantity` (within rejected), `comment` and `defectCategoryId`. Accepts `Idempotency-Key`. With `rejectionRaisesNcr` on, a report with anything rejected or scrapped raises one NCR (source `PRODUCTION`, severity MINOR) on the order's batch |
| `GET /operations/defect-categories` | `WORK_ORDER_VIEW` | The organisation's defect categories, for the report form, without `NCR_VIEW` |
| `POST /operations/{id}/measurements` | `PRODUCTION_EXECUTE` | `parameterCode`, `value`, optional `comment` and `instrumentId`. The instrument must be at the order's facility, active and within its calibration. Accepts `Idempotency-Key`. The operation's detail offers `instruments`, those kept at its work centre's machines first |
| `POST /operations/{id}/complete` | `PRODUCTION_EXECUTE` | Optional `setupMinutes` and `reason`; the reason is required when less was processed than came in |
| `POST /operations/{id}/comments` | `PRODUCTION_EXECUTE` | `comment` |
| `POST /operations/{id}/assign` | `PRODUCTION_SUPERVISE` | `operatorId`, `machineId`; either may be null to clear |
| `POST /operations/{id}/block` | `PRODUCTION_SUPERVISE` | `category`, `reason` |
| `POST /operations/{id}/unblock` | `PRODUCTION_SUPERVISE` | |
| `POST /operations/{id}/skip` | `PRODUCTION_SUPERVISE` | `reason`. Only when nothing was reported on it |
| `POST /operations/{id}/reports/{reportId}/reverse` | `PRODUCTION_SUPERVISE` | `reason`. Once per report, while the operation is open |

Since phase 5, `start` is refused while a mandatory start gate of the operation has not passed, and `complete` while a
mandatory in-process or completion gate has not. While the batch is on hold or rejected, `start`, `resume`, `reports`,
`measurements` and `complete` are refused. All are `422` with a message naming what is missing.

An operation assigned to someone else is refused with 403 unless the caller holds `PRODUCTION_SUPERVISE`. Photographs
use `/api/v1/attachments` with `entityType=WORK_ORDER_OPERATION`: viewing needs `WORK_ORDER_VIEW`, adding needs
`PRODUCTION_EXECUTE`.

#### Quality checkpoints: `/api/v1/manufacturing/quality-checkpoints`

Reading needs `MANUFACTURING_VIEW`; changes need `QUALITY_CHECKPOINT_MANAGE`.

| Endpoint | Notes |
|---|---|
| `GET /quality-checkpoints` | All checkpoints, by stage and name. `includeArchived=true` adds archived ones. Not paged |
| `POST /quality-checkpoints` | `name`, `stage` (`OPERATION_START`, `IN_PROCESS`, `OPERATION_COMPLETION`, `FINAL_RELEASE`), `templateId` (a published IPQC template for the operation stages, FQC for final release, not for one material), optional `productId`, `workCenterId`, `operationSequence` (not for final release), `mandatory` (default true). `201` |
| `PUT /quality-checkpoints/{id}` | The same body; the stage cannot change. Orders already released keep their gates |
| `DELETE /quality-checkpoints/{id}` | Archives it. `204` |

#### Quality on a work order

| Endpoint | Permission | Notes |
|---|---|---|
| `GET /work-orders/{id}/quality` | `WORK_ORDER_VIEW` | `batchId`, `batchNumber`, `batchStatus`, `onHold`; `gates` (name, stage, mandatory, operation, template, `status` of `PENDING`, `IN_INSPECTION`, `ON_HOLD`, `PASSED` or `FAILED`, and every inspection started for it); `ncrs` and `capas` on the batch (empty without `NCR_VIEW`); `reworkOrders`; `rejected` (`rejected`, `toRework`, `scrapped`, `inRework`, `reworkedAccepted`); `unresolved`, one sentence per mandatory gate not passed and rework order still open |
| `POST /work-orders/{id}/quality-gates/{gateId}/inspections` | `INSPECTION_CREATE` | Starts an inspection of the batch with the gate's template, through the inspection engine. Pending or failed gates, while the order is in progress or on hold; a start check before the operation starts, the others while it runs. Returns the gate |
| `POST /work-orders/{id}/quality-hold` | `INSPECTION_APPROVE` | `reason`. Puts the batch on hold and pauses running operations (`QUALITY_ISSUE`). Only while the batch is in progress; an in-process reinspection releases it. Returns the quality view |

#### Completing a work order

| Endpoint | Permission | Notes |
|---|---|---|
| `GET /work-orders/{id}/completion` | `WORK_ORDER_VIEW` | `orderedQuantity`, `expectedQuantity` (the operations' good output plus accepted rework; null without operations), `rejectedQuantity`, `scrapQuantity`, `reworkedQuantity`, `serialsRequired`, `materials` (per line: `expected`, `issued`, `difference`, `percent`, `outside`), `receiveBlockers`, `receipt`, `closeBlockers`, `closesAs`, `completedAt`, `completedByName` |
| `POST /work-orders/{id}/receipt` | `WORK_ORDER_COMPLETE` | Optional `quantity` (required without operations; otherwise must equal the expected quantity), `shortReason` (required below the order quantity less `completionTolerancePercent`), `varianceReason` (required when a material line is off by more than `materialVariancePercent`), `yieldReason` (required when the yield is outside what the product expects; `shortReason` will do when the order is short), `serialNumbers` (up to 10,000; one per unit when the product is `ALWAYS` serialised, or follows the organisation, `serialTracking` is on and it is made from a BOM). Completes the batch as finished goods and releases open reservations. Optional `Idempotency-Key`: the same key returns the current view; any other second receipt is `422` |
| `POST /work-orders/{id}/complete` | `WORK_ORDER_COMPLETE` | Optional `reason`, required when the order closes short. Needs the receipt, mandatory gates and rework settled, the batch not on hold and, with `completionRequiresFinalInspection`, its final inspection decided. → COMPLETED or PARTIALLY_COMPLETED |
| `GET /work-orders/production-record?batchId=` | `WORK_ORDER_VIEW` | How the batch was made: work order, BOM or recipe revision, routing revision, operations with operators and machines, gates, rework orders, receipt. `data` is null for a batch no work order made, or one in another organisation |
| `GET /work-orders/{id}/production-record.pdf` | `WORK_ORDER_VIEW` | The same record as a PDF, named `<work order number>-production-record.pdf`. `422` when the order has not made a batch yet |

Completing a batch made by a work order through `POST /api/v1/production-batches/{id}/complete` is `422`. The
settings gain `completionTolerancePercent`, `materialVariancePercent` (0 to 100), `completionRequiresFinalInspection`
and `serialTracking`. V31 adds `rejectionRaisesNcr` (default on). An NCR raised by a report carries `workOrderId`.

#### Rework orders: `/api/v1/manufacturing/rework-orders`

Reading needs `WORK_ORDER_VIEW`; members limited to some facilities see only their facilities' rework orders, anything
else is `404`. Every change returns the detail.

| Endpoint | Permission | Notes |
|---|---|---|
| `GET /rework-orders` | | Newest first. `status` (repeatable), `workOrderId`, `q` (rework or work order number), paged |
| `GET /rework-orders/{id}` | | `rework` (number, work order, batch, product, operation, NCR, `quantity`, `status`, `finalDisposition`), `reason`, `instructions`, the source inspection, approval, times, `reworkedQuantity`, `scrappedQuantity`, `reinspection`, `steps`, `history` |
| `POST /rework-orders` | `REWORK_MANAGE` | `workOrderId`, at least one of `operationId`, `inspectionId` (disposed of as REWORK, on this batch), `ncrId` (on this batch), `quantity` (at most what the operation marked for rework and is not on another rework order), `reason`, optional `instructions`, `steps` (1 to 50 of `description`, optional `workCenterId` in the order's facility). The order must be in progress or on hold; the number is `RW-…`. `201` |
| `POST /rework-orders/{id}/approve` | `REWORK_APPROVE` | Optional `note`. OPEN → APPROVED; under `separateApprover`, not by whoever raised it, except as a recorded self-review |
| `POST /rework-orders/{id}/start` | `PRODUCTION_EXECUTE` | APPROVED → IN_PROGRESS |
| `POST /rework-orders/{id}/steps/{stepId}/complete` | `PRODUCTION_EXECUTE` | Optional `note`. Once per step, while in progress |
| `POST /rework-orders/{id}/complete` | `PRODUCTION_EXECUTE` | `reworkedQuantity`, `scrappedQuantity`, adding up to the quantity; every step done. → AWAITING_INSPECTION |
| `POST /rework-orders/{id}/reinspect` | `INSPECTION_CREATE` | Optional `templateId`. Starts the reinspection on the batch; refused while one is under way |
| `POST /rework-orders/{id}/close` | `REWORK_MANAGE` | → CLOSED with the reinspection's disposition. Refused without a reinspection or before it has a decision other than HOLD |
| `POST /rework-orders/{id}/cancel` | `REWORK_MANAGE` | `reason`. Only from OPEN or APPROVED |

#### Downtime: `/api/v1/manufacturing/downtime`

Reading needs `MANUFACTURING_VIEW`; limited members see their facilities only, anything else is `404`. Times are
instants; `minutes` runs to now while a stop is open.

| Endpoint | Permission | Notes |
|---|---|---|
| `GET /downtime` | | Newest first, paged. Filters `facilityId`, `workCenterId`, `machineId`, `workOrderId`, `category`, `open`, `from`, `to` (instants; stops overlapping them) |
| `GET /downtime/{id}` | | One stop: where, `source` (`SHOP_FLOOR`, `MACHINE`, `MANUAL`), `category`, `planned`, times, `minutes`, reason, department, comments, who recorded and ended it |
| `GET /downtime/departments` | | The departments a stop can be blamed on, across the facilities the caller can see, each with `facilityId` and `facilityCode` |
| `GET /downtime/summary` | | `from`, `to` (dates, at most 366 days), optional `facilityId`, `groupBy` (`MACHINE` default, `WORK_CENTER`, `PRODUCTION_LINE`, `FACILITY`, `CATEGORY`, `DEPARTMENT`). Rows of `stops`, `minutes`, `plannedMinutes`, `unplannedMinutes`, and totals |
| `POST /downtime` | `DOWNTIME_MANAGE` | `machineId` or `workCenterId`, optional `workOrderId`, `category` (not `ORDER_ON_HOLD`), `startedAt`, optional `endedAt`, `reason`, optional `responsibleDepartmentId` (one of the facility's active departments), `comments`. Only `PLANNED_MAINTENANCE` may start in the future, and then needs `endedAt`. A stop may not overlap another on the same machine. An open breakdown or maintenance on a machine takes it down, where its status allows, and ending the stop puts it back unless it has since been moved or another stop holds it. `201` |
| `PUT /downtime/{id}` | `DOWNTIME_MANAGE` | Any of `category`, `startedAt`, `endedAt`, `reason`, `responsibleDepartmentId`, `comments`. On a stop not entered by hand only the last three may change |
| `POST /downtime/{id}/end` | `DOWNTIME_MANAGE` | Optional `endedAt` (default now). Manual stops only; the others end when the operation resumes or the machine is set back |

Stops from the floor and from machine status are recorded by the existing endpoints. Evidence uses
`/api/v1/attachments` with `entityType=DOWNTIME`.

#### Scheduling

| Endpoint | Permission | Notes |
|---|---|---|
| `GET /scheduling?facilityId&from&to` | `WORK_ORDER_VIEW` | Up to 62 days. `shiftsDefined`; `workCenters` with `units` and per day `capacityMinutes`, `plannedDowntimeMinutes`, `loadMinutes`, `overloaded`; `orders` by priority with `remainingMinutes` and `warnings`; `conflicts` (centre, day, capacity, load, order numbers) |
| `POST /work-orders/{id}/reschedule` | `WORK_ORDER_MANAGE` | `plannedStart`, `plannedEnd`, optional `priority`, `reason`. Until the order is completed or cancelled. Returns `order`: its place on the board with warnings. Audited as `WORK_ORDER_RESCHEDULED` |

#### Costing: `/api/v1/manufacturing/costing`

Needs `PRODUCTION_COST_VIEW`. Money is text, two decimal places, in the organisation's `currency`; null when unknown.

| Endpoint | Notes |
|---|---|
| `GET /costing/work-orders/{id}` | Released orders only (`422` otherwise). `materials` and `operations` with planned and actual cost; `planned` and `actual` totals (`material`, `labour`, `machine`, `overhead`, `scrap`, `rework`, `total`, `unit`); `complete`, and `missing` listing each missing price or rate |
| `GET /costing/summary?from&to&facilityId` | Orders closed in the period with planned and actual totals and unit costs; overall totals; `complete` |

#### Production analytics

| Endpoint | Permission | Notes |
|---|---|---|
| `GET /analytics?from&to&facilityId` | `PRODUCTION_ANALYTICS_VIEW` | Up to 366 days. `production`, `plannedVersusActual`, `ordersCompleted`, `ordersPartiallyCompleted`, `ordersOnTime`, `workOrderStatus`, `quality` (quantities and rejection, scrap and rework rates), `efficiency`, `materialVariance`, `machines` and `overall` (shift, planned production, running and unplanned downtime minutes; utilisation, availability, performance, quality, OEE; `notes`), `downtimeByCategory`, and `cost` only with `PRODUCTION_COST_VIEW`. Percentages are 0 to 100; a figure without the data it needs is left out, never zero |

## Holidays and days off

No shift works on a day off, for scheduling, OEE and availability alike.

| Endpoint | Access | Notes |
|---|---|---|
| `PUT /facilities/{id}/weekly-off` | `FACILITY_MANAGE` | `daysOfWeek` (Monday 1, Tuesday 2 … Sunday 64, added together; 0 for none). `alternateDay` (Monday 1 … Sunday 7) is off only on the occurrences in a month that `alternateWeeks` names (1st 1, 2nd 2, 3rd 4, 4th 8, 5th 16), so 10 is the 2nd and 4th. `204` |
| `PUT /facilities/{id}/holidays/{holidayId}` | `FACILITY_MANAGE` | Changes a facility's own holiday |
| `GET /state-holidays?year=&region=` | `FACILITY_VIEW` | Holidays kept for a state (its two-digit GST code) or all of India (`ALL`). Every facility there takes them |
| `POST /state-holidays`, `PUT`, `DELETE /state-holidays/{id}` | `FACILITY_MANAGE` | `region`, `date`, `name`. One per region and day |
| `PUT /facilities/{id}/state-holidays/{holidayId}` | `FACILITY_MANAGE` | `working`: whether the facility works on it all the same. `204`. Moving a facility to another state forgets the marks for its old state's holidays |
| `GET /holiday-calendar?from=&to=` | Any member | Days off at the facilities the caller can see, 90 days unless given, 366 at most. `kind` is `HOLIDAY`, `STATE_HOLIDAY`, `WEEKLY_OFF` or `ALTERNATE_OFF` |
| `GET /places/states`, `GET /places/states/{gstCode}/cities?q=` | Signed in | States and their cities, for addresses |

## Units and conversions

| Endpoint | Access | Notes |
|---|---|---|
| `GET /units`, `POST /units` | `PRODUCT_VIEW`; `PRODUCT_MANAGE` to add | A new unit equals a quantity of another (`equalsQuantity`, `equalsUnitId`), or has no factor when it is a reading |
| `GET /items/{id}/units` | `PRODUCT_VIEW` | A material's or product's `stockUnitId`, its `conversions`, and `enterableUnitIds`, every unit a quantity of it may be entered in |
| `POST /items/{id}/unit-conversions` | `PRODUCT_MANAGE` | `uomId` and `factor`: how many stock units one of it holds, such as 1 DRUM = 200 KG. `422` for a unit that already converts, or a shared reading such as °C; `409` when there is one. Never edited |
| `DELETE /items/{id}/unit-conversions/{conversionId}` | `PRODUCT_MANAGE` | `422` naming the record while something is entered in that unit |

Purchase orders, receipts, plans, work orders, batches, dispatches, transfers and returns take a quantity in any of these
units. It is kept in the item's own unit, with what was typed beside it. It must convert exactly to 6 decimal places, and
counted items need whole numbers. An item's own unit cannot change once a quantity is recorded in it or it has
conversions.

## Batch expiry, serial numbers and yield

A product takes `shelfLifeDays` (1 to 36500), `expiresWithContents`, `serialTracking` (`ORGANISATION` by default,
`ALWAYS`, `NEVER`), and `yieldMinPercent` with `yieldMaxPercent` (both or neither).

| Endpoint | Access | Notes |
|---|---|---|
| `POST /production-batches/{id}/complete` | `TRACEABILITY_MANAGE` | `producedQuantity`, optional `uomId`. A yield outside the product's range needs `yieldReason`. The expiry date is set here: the shelf life from today and, with `expiresWithContents`, no later than anything the batch was made from |
| `POST /production-batches/{id}/expiry` | `TRACEABILITY_MANAGE` | `expiryDate`, `reason`. Sets a missing date or brings one forward, never back. Batches received elsewhere from it follow. Audited as `BATCH_EXPIRY_CHANGED` |
| `POST /production-batches/{id}/serials` | `TRACEABILITY_MANAGE` | Up to 10,000 numbers on a completed batch. `422` for a product that is `NEVER` serialised or not counted, or more numbers than units |
| `POST /material-corrections` | As before | To correct serial numbers: `productionBatchId`, `serialNumbers` (up to 500) and `correctedSerialNumbers` in the same order, or none to remove them. Only units on hand that have never come back from a customer, on a batch under no open recall. Someone else approves it. Audited as `SERIALS_CORRECTED` |
| `GET /inspections/certificate.pdf?batchId=&dispatchId=` | `INSPECTION_VIEW` and `TRACEABILITY_VIEW` | Certificate of analysis: the final inspection's results against its frozen specification. With a dispatch, it names the customer and quantity. `422` unless the batch is released, under no open recall and has an accepted final inspection. An expired batch's certificate says so. Goods from another plant are certified by the inspection where they were made |
| `GET /data-checks` | `TRACEABILITY_MANAGE` | Older records that do not meet current rules, up to 100 listed for each check. It changes nothing |

An expired batch cannot be dispatched, shipped, used or transferred. A counted batch that is `ALWAYS` serialised, or has
serial numbers on hand, leaves by number: dispatches and transfers name one per unit, and so do returns of units that
were dispatched by number.

The checks are `BATCH_WITHOUT_EXPIRY`, `SERIALS_INCOMPLETE`, `SERIALS_LEFT_BEHIND`, `SERIALS_NOT_WANTED`,
`BREAKDOWN_NOT_ON_MACHINE` and `ORDER_OVER_PLAN_WITHOUT_REASON`.

## Control charts

Both need `REPORT_VIEW` and `INSPECTION_VIEW`. How the figures are worked out is in [ANALYTICS.md](ANALYTICS.md).

| Endpoint | Notes |
|---|---|
| `GET /spc/parameters?from&to&facilityId` | Parameters with numeric readings in the period |
| `GET /spc/chart?templateId&parameterCode&from&to&facilityId&materialId&productId&chart` | `chart` is `AUTO` (default), `XBAR_R` or `I_MR`. A material or a product, not both. Returns points with their own limits and `signals`, `sigma`, `capability` (`cp`, `cpk`), `excluded`, `truncated`, `subgroupsInPeriod`, `readingsInPeriod`, `preliminary` and `warnings` |

## Supplier approval and shared CAPAs

A supplier is approved or rejected by someone other than whoever submitted it, except as a recorded self-review. Changing
an approved supplier's name, legal name or GSTIN needs approval again.

`POST /ncrs/{id}/capas` (`NCR_ASSIGN`; `capaId`, `note`) links an NCR to an existing CAPA instead of raising another.
`422` for a finished NCR, a cancelled CAPA or one already linked. Audited as `NCR_CAPA_LINKED`.

## Second factor

| Endpoint | Notes |
|---|---|
| `POST /auth/login/second-factor` | `challengeToken` and `code`, from the app or a recovery code. Finishes signing in. `POST /auth/login` and `POST /auth/invitations/accept` answer `202` with the challenge when the account has an authenticator |
| `GET /auth/second-factor` | Any user: `state` and `recoveryCodesLeft` |
| `POST /auth/second-factor/enrolment`, `.../enrolment/confirm` | Sets up an authenticator. The first takes `password`. The second takes `code` and answers ten recovery codes, shown once |
| `POST /auth/second-factor/recovery-codes`, `.../disable` | `password` and `code`. Replaces the recovery codes, or turns it off |
| `POST /users/{membershipId}/second-factor/reset` | `USER_MANAGE`, with the caller's `password`. `422` for oneself, an operator, or someone who also belongs to another organisation; `403` for someone with more access than the caller |
| `POST /platform/accounts/second-factor/reset` | A Super Admin or Security resets a customer's lost authenticator, by `email`, with a `reason` |
| `POST /platform/invitations` | Invites `email` to `role` (its code), with a `reason`. Needs the password again |
| `POST /platform/invitations/{id}/resend` | A new link. The old one stops working. Needs the password again |
| `POST /platform/invitations/{id}/revoke` | Withdraws it |
| `GET /platform/customer-health?level=&q=&followUp=&page=0&size=25` | `PLATFORM_CUSTOMER_VIEW`. Paying organisations' health, worst first. `level` is `HEALTHY`, `WATCH` or `AT_RISK`; `q` an organisation's name; `followUp` `MINE` or `NOBODY`. Returns `total`, `counts` (`healthy`, `watch`, `atRisk`) and `items`, each with `level`, `reasons` (`code`, `label`), `levelSince`, `assessedAt`, `followUp` (`employeeId`, `name`, `note`, `since`, or null) and `version` |
| `GET /platform/customer-health/{tenantId}` | `PLATFORM_CUSTOMER_VIEW`. One organisation's; `404` for one not assessed (a trial, suspended or closed) |
| `GET /platform/customer-health/follow-up-choices` | `PLATFORM_CUSTOMER_MANAGE`. Who may be named: active operators who may see customers |
| `PUT /platform/customer-health/{tenantId}/follow-up` | `PLATFORM_CUSTOMER_MANAGE`. `employeeId` (null for nobody), `note` (up to 1,000), `version`. `409` if changed meanwhile; `422` for a healthy organisation or someone who may not see customers |
| `GET /platform/operators?q=&state=&page=0&size=25` | `PLATFORM_AUDIT_VIEW`. `q` narrows by name or email, `state` is `ACTIVE` or `INACTIVE`; `size` at most 100. Active first, then by email. Returns `total`, `viewerSuperAdmin` and `items` |
| `POST /platform/operators/{userId}/second-factor/reset` | A Super Admin or Security resets a lost authenticator, with a reason. `422` when Security names a Super Admin or themselves |

## Master data

Lists of facilities, suppliers, materials and products are paged (see [Lists](#lists)), and `archived=true` lists archived
ones. Creating is `201`. Archiving (`DELETE`) and `restore` are `204`. `PUT` on those four sends back the `version` last
read.

| Endpoint | Permission | Notes |
|---|---|---|
| `GET /facilities`, `GET /facilities/{id}` | `FACILITY_VIEW` | |
| `POST /facilities`, `PUT /facilities/{id}`, `DELETE /facilities/{id}`, `POST /facilities/{id}/restore` | `FACILITY_MANAGE` | |
| `POST /facilities/{id}/departments`, `DELETE /facilities/{id}/departments/{unitId}` | `FACILITY_MANAGE` | `code`, `name` |
| `POST /facilities/{id}/production-lines`, `DELETE /facilities/{id}/production-lines/{unitId}` | `FACILITY_MANAGE` | `code`, `name` |
| `POST /facilities/{id}/shifts`, `DELETE /facilities/{id}/shifts/{shiftId}` | `FACILITY_MANAGE` | Shifts may not be zero length or overlap |
| `GET /suppliers`, `GET /suppliers/{id}` | `SUPPLIER_VIEW` | |
| `POST /suppliers` | `SUPPLIER_CREATE` | `code`, `name`, optional `legalName`, `gstin`, `categoryId`, contact and address. A GSTIN must agree with the state given |
| `PUT /suppliers/{id}`, `DELETE /suppliers/{id}`, `POST /suppliers/{id}/restore` | `SUPPLIER_UPDATE` | |
| `POST /suppliers/{id}/submit` | `SUPPLIER_UPDATE` | DRAFT or REJECTED → PENDING_APPROVAL |
| `POST /suppliers/{id}/approve` | `SUPPLIER_APPROVE` | PENDING_APPROVAL → APPROVED. `note` only for a self-review |
| `POST /suppliers/{id}/reject` | `SUPPLIER_APPROVE` | `note`. PENDING_APPROVAL → REJECTED |
| `POST /suppliers/{id}/block` | `SUPPLIER_APPROVE` | `note`. APPROVED → BLOCKED |
| `POST /suppliers/{id}/reinstate` | `SUPPLIER_APPROVE` | BLOCKED → APPROVED |
| `POST /suppliers/{id}/contacts`, `DELETE /suppliers/{id}/contacts/{contactId}` | `SUPPLIER_UPDATE` | `name`, optional `designation`, `email`, `phone`, and `primary` |
| `GET /suppliers/categories`, `POST /suppliers/categories` | `SUPPLIER_VIEW`; `SUPPLIER_CREATE` to add | |
| `GET /materials`, `GET /materials/{id}`, `GET /products`, `GET /products/{id}` | `PRODUCT_VIEW` | |
| `POST /materials`, `PUT /materials/{id}`, `DELETE /materials/{id}`, `POST /materials/{id}/restore` | `PRODUCT_MANAGE` | |
| `POST /materials/{id}/specifications`, `DELETE /materials/{id}/specifications/{specificationId}` | `PRODUCT_MANAGE` | `name`, and optional `nominalValue`, `minValue`, `maxValue`, `textValue`, `uomId`, `notes`. The minimum cannot be above the maximum |
| `POST /products`, `PUT /products/{id}`, `DELETE /products/{id}`, `POST /products/{id}/restore` | `PRODUCT_MANAGE` | |
| `POST /products/{id}/specifications`, `DELETE /products/{id}/specifications/{specificationId}` | `PRODUCT_MANAGE` | As for a material |
| `POST /products/{id}/revisions` | `PRODUCT_MANAGE` | `revision`, optional `changeNote`, `effectiveFrom` |
| `POST /products/{id}/materials`, `DELETE /products/{id}/materials/{mappingId}` | `PRODUCT_MANAGE` | The product's flat material list |
| `GET /product-categories`, `POST /product-categories` | `PRODUCT_VIEW`; `PRODUCT_MANAGE` to add | |
| `GET /defect-categories`, `POST /defect-categories`, `DELETE /defect-categories/{id}` | `NCR_VIEW`; `NCR_ASSIGN` to change | `DELETE` archives |

Changing and deleting supplier and product categories is under [Authentication](#authentication).

## Purchasing

| Endpoint | Permission | Notes |
|---|---|---|
| `GET /purchase-orders`, `GET /purchase-orders/{id}` | `PURCHASE_VIEW` | |
| `POST /purchase-orders`, `PUT /purchase-orders/{id}` | `PURCHASE_MANAGE` | `supplierId`, `facilityId`, `orderDate`, optional `expectedDate` and `notes`, and `items` of `materialId`, `quantity`, optional `unitPrice` (per unit ordered) and `uomId` |
| `POST /purchase-orders/{id}/issue` | `PURCHASE_MANAGE` | A draft with items, to an approved supplier |
| `POST /purchase-orders/{id}/cancel` | `PURCHASE_MANAGE` | `reason` when issued. `422` once anything is received: close it instead |
| `POST /purchase-orders/{id}/close` | `PURCHASE_MANAGE` | Issued, partially received or received |
| `GET /material-receipts`, `GET /material-receipts/{id}` | `PURCHASE_VIEW` | |
| `POST /material-receipts` | `RECEIPT_MANAGE` | `purchaseOrderId`, `receivedOn`, optional `deliveryNote` and `notes`, and `items` of `purchaseOrderItemId`, `supplierBatch`, `quantity`, optional `expiryDate` and `uomId` |
| `POST /material-receipts/{id}/void` | `RECEIPT_MANAGE` | `reason`. `422` once inspection has started, or any of it went into production, was sent to another plant or is reserved |
| `GET /dispatch-reversals/awaiting-inspection` | `INSPECTION_CREATE` | Returns waiting to be inspected |

## People, files and system

| Endpoint | Permission | Notes |
|---|---|---|
| `GET /users`, `PUT /users/{membershipId}/roles`, `POST /users/{membershipId}/activate`, `POST /users/{membershipId}/deactivate` | `USER_MANAGE` | |
| `GET /invitations`, `POST /invitations` | `USER_MANAGE` | `email`, `roleIds` |
| `POST /invitations/{id}/resend`, `POST /invitations/{id}/revoke` | `USER_MANAGE` | |
| `GET /roles`, `GET /permissions` | `ROLE_MANAGE` or `USER_MANAGE` | |
| `POST /roles`, `PUT /roles/{id}`, `DELETE /roles/{id}` | `ROLE_MANAGE` | `name`, optional `description`, `permissions`. System roles cannot change, and one assigned to anyone cannot be deleted |
| `GET /attachments?entityType=&entityId=` | The parent record's view permission | A CAPA action's owner may also see its files |
| `POST /attachments` | The parent record's manage permission | Multipart `file`, with `entityType`, `entityId` and optional `category`. `422` when the record is closed. A CAPA action's owner may also add and remove its files until it is done, while the plan allows CAPA work |
| `GET /attachments/{id}/content` | The parent record's view permission | Always a download, with `nosniff` |
| `DELETE /attachments/{id}` | The parent record's manage permission | Hides it, so evidence is kept. `422` when the record is closed |
| `GET /inspection-templates/{id}`, `DELETE /inspection-templates/{id}`, `POST /inspection-templates/{id}/restore` | `TEMPLATE_VIEW`; `TEMPLATE_MANAGE` to change | |
| `POST /inspection-templates/{id}/versions`, `PUT /inspection-templates/{id}/versions/{versionId}` | `TEMPLATE_MANAGE` | Draft versions |
| `POST /inspection-templates/{id}/publish` | `TEMPLATE_PUBLISH` | |
| `POST /audit-checklists/{id}/restore` | `AUDIT_MANAGE` | |
| `GET /system/info` | Public | `application`, `version`, `apiVersion` |
