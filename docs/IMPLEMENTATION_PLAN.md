# Implementation Plan

The first commercially usable release is the end of Phase 5: secure, configurable IQC end to end, with the
account emails a real customer needs.

| Phase | Scope | Exit criteria | Status |
|---|---|---|---|
| 1 Foundation | Project structure, Docker, Flyway, response model, errors, logging, OpenAPI, health | Stack starts and all checks pass | **Done** |
| 2 Identity and tenancy | Registration, login, JWT, refresh rotation, onboarding, memberships, RBAC, TenantContext, RLS, audit log | Two organisations proven isolated by tests | **Done** |
| 3 Master data | Facilities, departments, suppliers, products, materials, UoM, purchase orders, receipts, attachments | PO to receipt workflow in the UI | **Done** |
| 4 Inspection engine | Template builder and versioning, evaluation engine, sampling, execution, approval, disposition, report | **IQC usable end to end on a phone** | **Done** |
| 5 Notifications and account email | In-app and email notifications, invitations, email verification, password reset, IP rate limiting, scheduled jobs | Inspection events notify the right people, and a user can join and recover an account by email | **Done** |
| 6 NCR and CAPA | Lifecycles, containment, root cause, verification, closure | Failed inspection flows through to closed CAPA | **Done** |
| 7 Traceability | Batch graph, forward and backward trace, timeline, search | Raw material to dispatch traced | **Done** |
| 8 Calibration and audit | Instruments, QR, calibration records, audits, findings | Overdue instruments notify and audit findings raise NCRs | **Done** |
| 9 Analytics | Dashboard, scorecards, Pareto, PDF and Excel exports | Reports honour tenant and facility scope | **Done** |
| 10 Subscription | Plans, trials, limits, invoices | Limits enforced, prices editable by admin | **Done** |
| 12 Control Center | Platform dashboard, plans, organisations, then billing, entitlements, operators and support. See [PLATFORM_ADMIN.md](PLATFORM_ADMIN.md) | Every acceptance item in the owner's brief | **All 5 phases built** |
| 13 Manufacturing | BOMs, recipes, routings, work centres and machines, then work orders, inventory, shop floor, quality gates, completion and advanced analytics. See [MANUFACTURING.md](MANUFACTURING.md) | Each of its seven phases tested and documented | **All 7 phases built** |
| 11 Production | Terraform, ECS, RDS, S3, Secrets Manager, CI/CD, monitoring, backups | Deployed and restore-tested | **In progress**: UAT Terraform written, not applied. See [DEPLOYMENT.md](DEPLOYMENT.md) |

Later: Module 12 (AI) after Phase 9, because it depends on accumulated data. SMS and WhatsApp stay behind
a notification channel interface.

Phase 11 started on 18 November 2026, with UAT first. It follows the rule of adding each scaling layer only when its bottleneck appears: two app instances behind a load balancer and a database with a standby now; caching, read replicas, a message queue and sharding only when measurements call for them.

## Since phase 13

Built after the phases above, between 18 November and 1 December 2026:

| Area | Change |
|---|---|
| SPC | Control charts with Cp and Cpk, from a bounded query ([ANALYTICS.md](ANALYTICS.md)) |
| Calendar | State and All India holidays, weekly and alternate days off, and a holiday calendar for every member |
| Units | Units page and item conversions; entered units across purchasing, production and dispatch |
| Products and batches | Shelf life and expiry, serial numbers by product, expected yield, certificates of analysis |
| Recalls | Closure accounts for every shipment, return, transfer and stock on hand; goods back after a closed recall need recall permission |
| Control | A second person approves suppliers, plan excess and serial corrections; data checks; one CAPA for several NCRs |
| Billing | Razorpay in place of Cashfree, a job for missed webhooks, refunds retried, net collected |
| Operations | Backup and restore, multi-instance and billing migration drills ([DEPLOYMENT.md](DEPLOYMENT.md)) |
| Human testing | The reports are in `human-tested*.md` |

## Known gaps

Deliberately left for a later phase. None of them weakens tenant isolation.

| Gap | Planned |
|---|---|
| The client address is only as reliable as the proxy in front of the web app, which must append `X-Forwarded-For`. In AWS the load balancer does, and the backend has no route from it (see [DEPLOYMENT.md](DEPLOYMENT.md)) | Done in the UAT Terraform |
| Lockout is per address (10 failures, 15 minutes), with an account-wide limit of 50 that spares addresses the owner signed in from, so a stranger cannot lock the owner out. A CAPTCHA or growing delay is still open | Before public launch |
| An expired sign-up is emptied after 30 days, not deleted, because its audit rows cannot be removed. Its suspended organisation row stays. With unverified login allowed, nothing is expired | By design |
| The bell updates live over server-sent events, with a 5-minute poll behind it. Connections are held per instance, so running several instances needs a shared channel (such as PostgreSQL `LISTEN`/`NOTIFY`) before every page hears every change. Only email and in-app channels exist | When a user needs it |
| An administrator can upload a PNG or JPEG logo (up to 256 KB). It shows in the menu, on the organisation's emails and at the top of its PDF reports (inspection, production record, audit, recall and the report exports). Invoices are ProductionOS's own documents and carry none. There are no brand colours | When a user needs it |
| With verification switched off for private use, registration reveals that an email has an account | Private use only |
| Sampling is fixed, percentage, every unit, or AQL by ISO 2859-1: single or double sampling (Tables III-A to III-C; single where the standard has no double plan or the lot is too small for two samples) at general levels I to III and special levels S-1 to S-4, with normal, tightened and reduced plans and the switching rules, per template and supplier (reduced needs a score of 30 and a manager's decision; five rejections on tightened discontinue the series until resumed). Tables follow ANSI Z1.4 / MIL-STD-105E, so reduced plans keep their gap between Ac and Re. Under double sampling only a lot accepted on its first sample adds to the switching score. Multiple plans are not built. An AQL plan over 500 samples is refused | When a customer needs them |
| A one-person organisation can review its own inspections, NCR closures and CAPA verifications once an administrator turns this on under Settings. It applies only while there is one active member, and each use needs a reason, recorded as `SELF_REVIEW`. An administrator could deactivate everyone else to use it, but both steps are in the audit log | Review after real use |
| Each organisation chooses which NCR severities need a closed CAPA and which need a verified fix (default: critical and major). An administrator can rename the NCR statuses (such as Quarantine for Containment); the names show on every screen and in the NCR report. The steps, their order and the rules tied to them are fixed | When a user needs it |
| A change to the CAPA rule applies to open NCRs at once. A CAPA keeps the verification rule it was raised under | By design |
| An NCR raised on a held lot has no rejected quantity, and a later reject does not fill it in | Review after real use |
| NCRs are raised automatically from failed inspections, audit findings, failed calibrations, shop-floor rejects (when Manufacturing settings ask) returns recorded as quality complaints, and complaints with nothing sent back (such as a phone call), recorded on the dispatch. Evidence can be attached to the CAPA as a whole or to each action (`CAPA_ACTION`); both follow the CAPA's permissions and lock when it is finished. An administrator can require evidence on each action before it is completed | When a user needs it |
| An inspection takes the one published template that fits when none is chosen: the material's or product's own before a general one, of IQC for a lot, the type due at a batch's stage, or FQC/OQC for returns. When several or none fit, the person chooses, and the start dialogs list only fitting templates with that one preselected | Review after real use |
| Production batches take IPQC and FQC, and once released an optional OQC of what is left to ship. Nothing is dispatched from a batch while its OQC is open; dispatch waits for the decision (or a cancellation). The other template types have no production flow | When a user needs it |
| Quantities can be entered in any unit the item converts from: units of the same kind, and the item's own conversions (1 DRUM = 200 KG). A typed amount must convert exactly to 6 decimal places. Units are added on the Units of measure page. A conversion is never edited, and cannot be removed while something is entered in its unit | By design |
| A customer who returned everything still shows as having received the batch. This is deliberate: a recall should reach them | By design |
| A return covers any lines of one dispatch at once. A return across several dispatches is recorded once per dispatch. Crediting or refunding the customer for a return is not built; it stays in the factory's own accounts (subscription credit notes and refunds are built, below) | When a user needs it |
| Global search stops at 10 matches of each kind (customers and dispatches now open their own pages) | When a user needs it |
| A lot's internal batch number cannot be corrected, because other records refer to it by number. It is generated, so it cannot be mistyped | By design |
| A corrected lot keeps its original purchase order line, and a finished NCR keeps its original supplier and material | By design: history is preserved |
| A correction of an inspected lot does not trigger reinspection. It needs two approvers, who decide whether to act | Review after real use |
| A counted batch that is always serialised, or has serial numbers on hand, is dispatched and transferred by number. A product without serial numbers ships by batch, and a trace then shows the customer by batch, not by unit | By design |
| A dispatch only counts as shipped once someone confirms it. Traces flag it until then, and managers get a daily reminder after three days | Review after real use |
| A limited member sees only records placed in their facilities. Anything that cannot be placed stays with unlimited members: older manual NCRs and CAPAs, and new ones raised without a facility | By design |
| A dispatch leaves from one plant. Older dispatches carrying goods from two plants stay hidden from a member limited to one of them, as do their returns | By design |
| A lot from another plant cannot be consumed by a member limited elsewhere. Stock moves between plants by a transfer, which sends any part of a lot or batch | Review after real use |
| Serial numbers move with goods between plants. A wrong number is replaced or removed by an approved correction, but not once it has left, has come back from a customer, or its batch is under an open recall | By design |
| Older records that do not meet a newer rule (no expiry date, incomplete serial numbers, orders above plan without a reason) are listed under data checks and changed only by hand | By design |
| A batch's expiry date can be set or brought forward, never extended. Nothing reminds anyone of batches about to expire | Review after real use |
| A certificate of analysis carries the final inspection's results only, and is made on request rather than kept | When a user needs it |
| A batch trace can still show inspections and NCRs of a lot from another plant, because lineage must stay whole | By design |
| A dispatch of a batch under an open recall, or of anything made from it, is refused. Someone with `RECALL_MANAGE` can override with a reason, which is audited, and the customer joins the recall at once. Every built-in role that can dispatch can also manage recalls, so in practice the override is a reason, not a second person | Review after real use |
| A dispatch recorded before a recall started can still have its shipment confirmed. The recall already covers its customer | Review after real use |
| Recording an instrument on an inspection is optional. Each measurement may name the instrument that took it | Review after real use |
| A decision to reinspect after a failed calibration holds the goods that are left and starts the new inspection. What was already used or dispatched is shown, with its recall report, but recalling it is a person's decision | By design |
| A recorded audit finding cannot be edited. A wrong one is handled by cancelling its NCR, and it stays on the report | Review after real use |
| `tenant_settings` holds the review rule, the two NCR and CAPA rules, the action evidence rule and the CAPA escalation days so far | Grows as rules are added |
| Dashboard figures are kept for 60 seconds per organisation, period and facility scope. Anything written to the audit log clears them at once on the same instance. Other changes, and changes on another instance, show within 60 seconds | When figures must agree across instances: a shared cache, or PostgreSQL `NOTIFY` to clear them |
| Key figures and charts need `REPORT_VIEW` and the view permission of their records, like reports. The figures are worked out once per organisation and kept; what a person may not view is taken out on each request | By design |
| The material rejection rate converts quantities to the base unit of their kind. Kinds that cannot be added together, such as kilograms and pieces, each get a rate, and the figure weighs those rates by their lots. The material rejection report shows each material in its own unit | Review after real use |
| NCRs raised before unit conversion keep their rejected quantity without a unit | By design |
| Razorpay checkout has taken two payments in Razorpay's test mode, by hand (human-tested.md, W23). Failure, duplicate webhooks and bad signatures are tested only against a local stand-in. Live keys have not been used | Before enabling live keys |
| A credit note takes back money; it does not change the invoice it is against, which stays `PAID`. A credit note's refund that fails at Razorpay can be made again, through Razorpay or by bank transfer; a refund of a payment no invoice could take goes back to review and can be sent again | When a user needs it |
| A renewal invoice is raised on its own, but the customer pays it. There are no saved cards or automatic debits (Razorpay recurring payments) | When a user needs it |
| CGST, SGST, IGST, place of supply and SAC are worked out from GSTINs and, without one, the state the buyer gives; a GSTR-1 export exists (6b). No accountant has reviewed this. It does not cover exemptions, SEZ supplies or exports. The seller's GSTIN and SAC must be set before an invoice goes to a customer | Before the first paid customer |
| A plan change is prorated: the unused part of every paid period is credited once against the new plan, before GST, and a credit larger than the new price becomes extra days at the new plan's rate. Renewing the same plan adds time and needs no credit | Review after real use |
| The starting user and facility limits, grace period and annual prices are placeholders, editable under Plans. The trial length is under Platform settings | Owner to confirm before launch |
| Which features each plan includes is an interpretation of the brief's table. Starter has no dashboards or reports | Owner to confirm before launch |
| Account emails, such as reset links, cannot be retried, because a resent link would have expired. Failed ones show in the email log | By design |
| An emailed announcement goes once, to members active when it starts. Someone who joins later sees only the banner | Review after real use |
| Operators see a new customer request in the support console. Nothing emails them when one is raised | Review after real use |
| Support sees a customer's records only after the customer's administrator grants access for 24 hours, 3 days or 7 days, which they can withdraw at any time. A session is read-only (any write is refused, whatever the endpoint allows), lasts at most 30 minutes, needs an operator who handles customers and their password again, and is checked against the grant on every request. The customer sees each session's reason and every page read. Support cannot act on the customer's behalf | If support ever needs to change records |
| Settings have no default currency, because only INR exists, and no notification defaults, because each person sets their own | When either is needed |
| Maintenance mode removes change permissions, so a member's action is refused. Signing in, reading, billing and account actions still work | Review after real use |
| Everyone signs in with a password, and an authenticator code if they have set one up, which is optional. Recovery codes, an administrator or a Super Admin help with a lost phone (see [PLATFORM_ADMIN.md](PLATFORM_ADMIN.md)). An organisation cannot yet require it of its members | Review after real use |
| A payment reference pays one invoice across the platform, which a unique index enforces | Done (V19) |
| `NCR_CAPA`, `REPORTS`, `ADVANCED` and `MANUFACTURING` are enforced. A feature added in the Control Center is listed but restricts nothing until code enforces it | When a feature is sold |
| Attachments and report exports use local disk locally, in dev and in SIT, and S3 in UAT (`STORAGE_PROVIDER=s3`). S3 storage is tested against an S3-compatible server, not yet against AWS | With the first AWS deployment |
| All seven manufacturing phases are built, through finished-goods receipt and OEE. Each phase's own limits are listed in [MANUFACTURING.md](MANUFACTURING.md) | Review after real use |

## Definition of done for each phase

Migrations, validation, error handling, audit events on critical actions, unit and integration tests,
tenant isolation tests for every new tenant-owned table, updated docs, and a report of open issues.
