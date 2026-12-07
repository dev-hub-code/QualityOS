# Control Center: assessment and plan

Status: **slices 1a to 3e and 4a (V19 to V35), 4b (V36), 4c (V37), 4d (V38 and V39) and 4e (V40 and V41) are
built: slice 4 is complete. Slice 5 closes the control gaps found after it: 5a (V42, a leaver's open work handed over)
5b (V43, privileged roles approved by a second Super Admin and held for 90 days), 5c (V44, the Control Center
audit log searched and exported) and 5d (V45, refunds above a limit and changes to plans in use approved by a second
person) are built. Slice 6 closes the gaps found on 7 December 2026: 6a (V46, closing an organisation, exporting all
it holds and erasing it 90 days later) and 6b (V47, a month's GSTR-1 files, the state of a buyer without a GSTIN, and
one platform-wide invoice number series) 6c (V48, the Operators page searched and paged on the server) 6d (V49, customer health) and 6e (V50, customers rate resolved requests) are built.** The owner accepted the recommendations below on 1 December 2026. It answers section 15 of the owner's brief of 1 December 2026. Facts about the
present system were checked in the code and in a running database at V18. "Today" means branch
`feature/platform-team-roles`, whose V18 is not in `dev`.

## 1. Architecture today

- A modular monolith: Java 25, Spring Boot 4, PostgreSQL 18, Flyway, Next.js 16. 17 business modules and `common`.
- `ModuleBoundariesTest` keeps each module's entities and repositories private, keeps `common` free of business modules, and
  keeps controllers away from repositories. A new module joins it by being listed.
- 145 tables. Tenant isolation is row-level security on `tenant_id`. 19 tables have none, by design or because they are
  global, among them `users`, `platform_admins` and `refresh_tokens`. A new internal table is therefore not protected unless it
  says so itself.
- The application's database role cannot bypass row-level security. The migrating role owns the tables.

## 2. Platform administration and users today

- `/platform` and `/api/v1/platform` (78 endpoints) manage **customers of the product**: organisations, plans, features,
  invoices, payments, usage, tickets, announcements, jobs, operators. That is not the internal business system the brief
  asks for, and nothing in it models departments, employees, tasks, approvals, leads, candidates or incidents.
- An operator is a row in `platform_admins` with **one** role, chosen from a list fixed in a CHECK constraint, in
  `Permissions.PLATFORM_ROLES`, in the frontend, and by name inside **36 SQL functions**. No Java outside `Permissions` checks
  a role name, but this is still the hard-coding the brief forbids: adding a role needs a migration and a release.
- The uncommitted Manager and Member levels, HR role and Teams page extend that same fixed list. They do not meet the brief.
- Worth keeping from that work: team invitations, and signing in without owning a customer organisation.

## 3. Authentication and authorisation today

- Reusable as they are: passwords, lockout by address, refresh rotation, optional authenticator, recovery codes, and
  step-up (the password again for serious actions).
- Permissions are read on every request, so a change takes effect on the next one. Endpoints use `@PreAuthorize`, and a test
  fails if a platform endpoint names no area.
- A session needs a tenant (`tid` claim, and `refresh_tokens.tenant_id` is NOT NULL). Invited staff are anchored to one
  reserved tenant with no roles and no subscription. **It is a sign-in anchor only**: no internal record may carry its id.
- **Risk found.** Support sessions take their rights from the tenant `permissions` table: every code ending in `_VIEW`, and
  for a session that may make changes, nearly every code. If internal permissions were added to that table, a support
  session could pick them up. They must live in their own table.
- **Naming.** Tenant codes already include `REPORT_VIEW`, `AUDIT_VIEW` and `AUDIT_LOG_VIEW`. Internal codes get a `CC_` prefix
  (`CC_SUPPORT_TICKET_VIEW`), so the two can never be confused in one set of authorities.

## 4. Audit and notifications today

| Capability | State | Gap against the brief |
|---|---|---|
| Audit log | Append-only (the application may only INSERT and SELECT), with actor, before, after, address, correlation id | No department and no reason column; readable by tenant, so internal rows do not belong in it |
| Notifications | In-app, live stream, email with retry, preferences | Every row has a tenant, so internal ones need their own store |
| Email | Templates, outbox, log | Reusable |
| Jobs | One instance at a time, leases, run history | Reusable for SLA and overdue |
| Files | Local and S3 storage, type detection, hashing | Storage is reusable. `AttachmentService` is tenant-scoped, so internal files need their own table and key prefix |

## 5. Reuse

| Need | Reuse | Build |
|---|---|---|
| Sign-in, 2FA, step-up, invitations | Yes | |
| Control Center shell, menu, breadcrumbs, tables, dialogs, charts, status history | Yes | Table column chooser, org chart, kanban pipeline |
| Organisation, plan and billing figures | `platform_dashboard`, `platform_analytics` | Failed payments and funnel figures |
| Customer tickets | `support_tickets`, and the customer's own screens | Category, priority, severity, assignee, escalation, SLA, knowledge base |
| Controlled access to customer data | Support grants: given by the customer, time-limited, every view recorded | The same process for security investigations |
| Sign-in monitoring | Built in 3d-2: every sign-in with its address and device, four alert rules, signing out everywhere | Location of an address, and rules beyond the four |
| Departments, employees, tasks, approvals, sales, HR, vulnerabilities | None | All of it |
| Promotions and discounts | None: no such concept exists | All of it |
| Product usage by feature | Usage counts only | Event collection, if wanted |

## 6. Database proposal

**A separate PostgreSQL schema, `control_center`**, so that internal and tenant records cannot be mixed by accident: no tenant id
on internal records, except as a plain reference to a customer where that is the subject.

Every table has row-level security, with policies asking one function: `control_center.allowed(permission, department)`. It
resolves the current user's employee, active role assignments and their scope. So the database and the API answer from the
same configurable tables, and no policy names a role.

| Area | Tables |
|---|---|
| Organisation | `departments`, `teams`, `employees`, `employee_departments`, `employee_teams`, `reporting_lines`, `employment_history` |
| Access | `permissions`, `roles`, `role_permissions`, `employee_roles` (with scope and dates) |
| Work | `tasks`, `task_assignments`, `task_comments`, `task_attachments`, `task_activity`, `workflows`, `workflow_states`, `workflow_transitions` |
| Approval and escalation | `approval_rules`, `approval_requests`, `approval_actions`, `escalation_rules`, `escalations` |
| Shared | `notifications`, `notification_preferences`, `files`, `audit_events` |
| Support | `ticket_details`, `ticket_assignments`, `sla_policies`, `ticket_sla`, `articles` (beside the existing tickets and notes) |
| Sales | `leads`, `opportunities`, `sales_activities`, `proposals`, `promotions`, `sales_targets`, `territories` |
| HR | `employee_records`, `employee_documents`, `attendance`, `shifts`, `leave_types`, `leave_requests`, `holidays`, `employee_requests`, `requisitions`, `candidates`, `applications`, `interviews`, `onboarding`, `reviews` |
| Security | `security_events`, `incidents`, `vulnerabilities`, `remediations`, `access_reviews`, `exceptions`, `policies` |
| Analytics | `datasets`, `report_definitions`, `report_runs`, `forecasts`, `segments` |

Constraints: foreign keys throughout, dates instead of overwriting for anything with a history, a `version` column on
everything editable, status CHECKs where the state is fixed and `workflow_states` where it is configurable.

**Access rules the model must hold, in the database as well as the API**

1. A role has a scope per assignment: own records, team, department, or whole organisation.
2. Nobody changes their own roles.
3. Nobody grants a permission they do not hold, and an assignment ceiling keeps privileged roles with Super Admins.
4. Whoever asks for something cannot approve it, where the approval rule says so.
5. Super Admin is a protected role, the last one cannot be removed, and its actions need a reason.
6. HR personal data is readable only with an HR permission. Being someone's manager gives their work, not their file.
7. A dataset is opened to a role explicitly. A Data Scientist starts with none.

## 7. API proposal

New endpoints under `/api/v1/control-center`: `me`, `dashboard`, `departments`, `teams`, `employees`, `roles`, `permissions`, `tasks`,
`approvals`, `escalations`, `notifications`, `audit-logs`, `support`, `sales`, `hr`, `security`, `analytics`. They use the existing response
envelope, `PageResponse`, DTOs, error codes and OpenAPI. `/api/v1/platform` stays for customers and billing, unchanged for its
callers; from Phase 1 its permissions come from the same configurable roles.

## 8. Modules

```
common <- identity <- controlcenter.org <- controlcenter.access
                              ^
                     controlcenter.work   (tasks, approvals, escalations, notifications)
                              ^
   controlcenter.support | .sales | .hr | .security      (no department depends on another)
                              ^
                     controlcenter.analytics, .dashboard (read through each module's published figures)
```

Enforced by `ModuleBoundariesTest`: no department module may use another's classes. Tenant modules may not use
`controlcenter` at all.

## 9. Plan

Each slice is usable, tested and its own PR into `dev`. A page joins the menu only once it works.

| Slice | Content | Done when |
|---|---|---|
| **1a** Access foundation | Schema, employees, permissions, roles, assignments, `allowed()`; existing operators become employees; the 36 functions ask for a permission instead of naming roles | The existing Control Center suite passes; a new role can be made and used with no release |
| **1b** Organisation | Departments, teams, designations, heads, leads, reporting lines, transfers, history, invitations | An employee's whole history can be read back |
| **1c** Roles and dashboard | The 16 default roles, role editor, navigation by permission, dashboard foundation with real figures only | Section 14's security tests that apply to it pass against the API directly |
| **2a** Work | My Workspace, tasks, comments, files, history, workflows | Two people changing one task: one is told, nothing is lost |
| **2b** Decisions | Approvals with maker-checker, escalation | Self-approval is refused by the database |
| **2c** Notifications | In-app, email, preferences | Every type in section 8 that has a source |
| **3a** Support | Extends the existing tickets: triage, assignment, service levels | A ticket's clocks count only support's working time, and customers' screens do not change |
| **3b** Sales | Leads to proposal, promotions, discount approval | A discount above its limit cannot reach a customer without its approvals, whoever writes to the database |
| **3c** HR | Employees, leave and attendance first, then recruitment | Nobody decides their own leave, whoever writes to the database, and a manager never reads a report's personal file |
| **3d** Security | Incidents, vulnerabilities, sign-in monitoring, access review | Nobody accepts their own risk or reviews their own access, whoever writes to the database |
| **3e** Analytics | Datasets, reports, exports | A dataset is read only through a role its owners opened it to, never by the one who asked, whoever writes to the database |
| **4** Enterprise | SLA automation (4a), forecasts and segments (4b), configurable workflows, report builder, department performance | A missed target always reaches someone who did not miss it; a forecast or segment never shows a figure or a member to someone its dataset is not open to |

After each slice: backend, frontend, migration, isolation and browser tests, deliberate breakage of its access rules, an upgrade
rehearsal on a copy of real data, and the API documentation.

**Default roles (16).** Support Engineer, Senior Support Engineer, Support Manager; Sales Executive, Senior Sales Executive,
Sales Manager; HR Manager, Senior HR, Recruiting Manager, Recruiter; Security Engineer, Senior Security Engineer, Security
Manager; Data Scientist, Senior Data Scientist, Business Administrator. They are data, and can be copied and changed. Super Admin
is separate and protected.

## 10. Risks

| Risk | Answer |
|---|---|
| Converting the 36 functions opens or closes something by mistake | Keep `PlatformTeamsIT`'s team-by-endpoint matrix as the before and after, then retire it |
| A support session gains internal permissions | Separate table and prefix, and a test that enumerates every support session's authorities |
| An operator is locked out by the upgrade | Rehearse on a copy; one Super Admin must exist or the migration stops |
| HR data (personal, pay-related, candidates) leaks | Own policies, no export by default, retention periods for candidates, files outside the tenant prefix |
| Old and new backend cannot run together across 1a | Deploy with a stop, as V16 already requires |
| Tenant behaviour changes | No change to tenant roles, permissions or tables, and the full existing suite on every slice |
| 38 older browser tests already fail | They cannot show a regression past the step they stop at. Fixing them first is worth considering |
| The brief is large | One slice at a time. Stopping after any slice leaves a working product |

## Assumptions, unless the owner says otherwise

1. **Tenant tickets stay the source.** Support extends them; customers' screens do not change.
2. **Payroll is out.** "Payroll-related data preparation" means an approved attendance and leave export.
3. **Data science** means datasets, reports, segments and simple forecasts inside the app, not a place to run code.
4. **API security monitoring** starts from what is recorded: sign-ins, refusals and rate limits. Session monitoring adds
   address and device to sessions.
5. **Security work on a customer** uses the customer's own time-limited grant. There is no way round it.
6. **Employee productivity** is measured from tasks and tickets. No monitoring of people's devices or screens.
7. **Every brief item shown on a dashboard has real data behind it**, or is left off until it does.
8. **Job titles are not access.** A designation is a label; a role grants permissions.
9. **The HR Manager configures HR roles** only with HR permissions they hold themselves, and never their own.

## As built in 1a

- The application role has no rights on `control_center` tables at all and reaches them through functions, as it does support
  tickets. Row-level security is on with no policies, as a second lock. This is simpler than section 6 and no weaker.
- The existing `PLATFORM_` codes were kept, so that endpoints and screens did not change. New permissions start with `CC_`.
- An assignment has no scope yet: scopes mean something only once there are departments, in 1b.
- Super Admin is a flag on one role rather than a list of permissions, so a permission added later is included.

## As built in 1b

- An employee has one department, one team in it and one manager at a time, as columns on `employees`. Section 6 proposed
  separate membership tables. `employee_history` instead keeps the whole position after every change, so where someone was
  on a day is read rather than worked out. The database stops a team outside its department and a circle of managers.
- An employee needs no account. Inviting or adding someone by the same address joins the account to the record they have.
- A role is given over the **whole organisation, the holder's department or their team**. Only permissions marked `scopable`
  (`CC_EMPLOYEE_VIEW`, `CC_EMPLOYEE_MANAGE`) count when it is less than the whole. Any other permission in such a role gives
  nothing, so it cannot open a page by accident. What is held that way cannot be passed on.
- Being moved ends roles limited to the old department or team, and withdraws such an invitation.
- "Own records" is left to My Workspace in 2a, which is where someone would read them.
- Being a head, a lead or a manager gives no access. That is the holder's roles alone, so no business rule names a position.
- Nobody changes their own record. Leaving needs access to be taken away first, by someone who may, so that managing
  employees is not a way to remove an operator. A department head, team lead or manager is replaced before they go.
- Changes take effect on the day given, today or earlier, and never before the last one. Future-dated changes are not built.
- Personal data (address, salary, documents) is not here. It comes with HR in 3c, under its own permission.
- The five departments are seeded and nobody is placed in one. Existing operators become employees with no position.
- The Read-only Auditor role gets the two reading permissions. No other existing role changed.

## As built in 1c

- The 16 default roles are rows like any other: they can be copied, changed or switched off, and none can change roles or who
  holds them. Each holds only permissions that exist today; departments' own permissions join them with their slices.
- Four old roles were renamed in place rather than replaced (owner's decision of 2 December 2026): Support to Support Manager,
  Sales to Sales Manager, Security to Security Manager, Data analytics to Senior Data Scientist. Their holders keep exactly
  the access they had. Finance and Audit stay, as decided below.
- The role editor is the Roles page. It offers only what the reader holds, and never Super Admin or a role the reader holds;
  the database refuses those anyway. A copy is made in the browser and saved as a new role.
- The menu already showed a page only to someone whose roles open it. Overview is the one page every operator has, and the first.
- The first page counts records at the moment of reading, and shows a part only to someone holding what it counts over the
  whole organisation. Nothing on it is estimated or sample data.
- Section 14 of the brief is not in the repository. Its tests were taken from section 6's rules that apply here, against the
  API itself: no change to one's own roles, nothing given beyond what one holds, Super Admin protected, a scoped role opens
  nothing organisation-wide, every endpoint names a permission, and every read refuses an operator with none and a customer.
  `ControlCenterRolesIT`.
- Not built: the assignment ceiling of rule 3 beyond "only what you hold", which came in 1c-2. HR configuring HR roles
  (assumption 9) came in 3c.

## As built in 1c-2

- **Privileged roles** (owner's decision of 3 December 2026): a role is privileged when it is Super Admin, when a Super
  Admin marks it so, or when it holds a permission that controls access itself: `CC_ROLE_MANAGE`,
  `PLATFORM_OPERATOR_MANAGE`, `CC_HR_ROLE_ASSIGN`, `CC_DECISION_RULE_MANAGE`, `CC_ACCESS_REVIEW_MANAGE`,
  `CC_ACCOUNT_SIGN_OUT`, `CC_SECURITY_POLICY_MANAGE` and `PLATFORM_BILLING_MANAGE`. Of the default roles, Billing Admin,
  Security Manager and HR Manager are.
- **The ceiling** (owner's decision): only a Super Admin gives a privileged role, takes one away, invites someone into one,
  or deactivates or changes the roles of someone who holds one, directly, through HR or by invitation. It lives in
  `may_grant`, which every one of those paths already asks. An access review still takes a privileged role away on what
  the reviewer holds, so that a Security Manager reviews other Security Managers.
- **Changing roles** (owner's decision): only a Super Admin changes a privileged role, or gives a role a permission that
  would make it privileged. Others with `CC_ROLE_MANAGE` change ordinary roles as before.
- **Those who held one already** (owner's decision): nobody lost access. Anyone holding a privileged role given by someone
  other than a Super Admin is listed on the Roles page for a Super Admin to keep or remove, with a reason; a role made
  privileged later lists its holders the same way. Roles given by the system, such as the first operators, count as a
  Super Admin's.
- Not built: privileged roles needing a second Super Admin's approval, and a time limit on holding one.

## As built in 2a

- Everyone works on the tasks they started or were given, with no permission: `task_access()` answers WORK for them. Starting a
  task needs `CC_TASK_CREATE`, which every default role and Finance hold (owner's decision of 2 December 2026). Others' tasks open
  with `CC_TASK_VIEW` (read) or `CC_TASK_MANAGE` (work on and reassign), both scopable; a scoped holder reaches only tasks placed in
  their department or team. A task they cannot reach answers 404, not 403. Audit holds `CC_TASK_VIEW`. A new default role,
  Department Lead, holds the task permissions and `CC_EMPLOYEE_VIEW`, to be given scoped to a department.
- Who has a task is changed only by whoever started it or manages it. Ended assignments are kept.
- **Two people changing one task.** Every change, move and reassignment carries the version it was read at. The second to save is
  refused with 409 and told, in words, that someone else changed it and nothing was saved over; the form stays open with what they
  typed. Comments and files do not change a task's version, so notes written at the same moment are all kept.
  `ControlCenterWorkIT` sends two changes against one version at once and checks exactly one is saved.
- Workflows are data (owner's decision of 2 December 2026): states in four kinds (not started, in progress, done, cancelled), one
  to start in, and the moves allowed. A workflow may be limited to one department. Removing a state with tasks in it, switching off
  the default, or a workflow with no way to finish are refused by the database. Changing one needs `CC_WORKFLOW_MANAGE`, the password
  again and a reason, and is in the audit log. The default workflow, Standard, is To do, In progress, Blocked, Done, Cancelled.
- Task files are stored under `control-center/`, apart from every customer's, checked by content (the same types as customers'
  documents), and only for those on or managing the task. A removed file is hidden and kept. Every change, move, assignment, comment
  and file is in the task's history.
- Not built here: due-date reminders, which came in 4a. Approvals and escalation came in 2b, notifications in 2c.

## As built in 2b

- **Approvals are generic, and their rules are data** (owner's decision of 2 December 2026). A rule names the permission that
  decides it, how many different people must approve (1 to 5), whether whoever asked may be one of them, and optionally one
  department. Each request copies its rule, so a rule changed later never changes a request already made. The seeded rule,
  General approval, needs one approval by `CC_APPROVE` and refuses self-approval. Phase 3 modules add their own rules and types.
- **Self-approval is refused by the database.** A trigger on `approval_actions` refuses an approval or rejection by whoever
  asked, unless the request's rule allows it, from any caller including a superuser. It also refuses a second decision by
  the same person, any decision on a request already decided, and any change or removal of a decision. A decided request
  cannot be changed. `ControlCenterDecisionsIT` writes to the table directly to prove it.
- The first rejection decides, and needs a reason; enough different approvals decide. Two people approving at once are taken
  one after the other, so both count. Only whoever asked may withdraw, while it waits.
- `CC_APPROVAL_REQUEST` to ask (every default role, Finance and Department Lead); `CC_APPROVE` to decide, scopable (the four
  department managers and Department Lead); `CC_APPROVAL_VIEW` to read others' requests, scopable (Audit);
  `CC_DECISION_RULE_MANAGE` for rules, which needs the password again and a reason and is audited.
- **Escalation covers approvals and tasks** (owner's decision of 2 December 2026). An escalation rule gives the hours an approval
  may wait, or a task may be late after its due day ends in India, for every department or one; a department's own rule wins,
  even switched off. A job every 15 minutes escalates each once per rule: to the manager of whoever asked or has the task (its
  first assignee, else whoever started it), otherwise to the department's head, never to the person themselves. With neither,
  it is still recorded, to nobody. Whoever it goes to may read the request or task, and marks it seen. Seeded: approvals after
  48 hours, tasks 24 hours late.
- Not built here: escalating again to the next level, which came in 4a, and approvals that gate existing actions,
  which came in 5d.

## As built in 2c

- **Their own store.** `control_center.notifications` belongs to an employee, not a tenant, and is reached only through
  functions that show a person their own. Customers' notifications are unchanged.
- **Raised by the database, in the same transaction.** Triggers on the records raise them, so no path that changes a task, a
  request, an escalation or someone's roles can leave one out, and none exists for something rolled back. Nobody is told about
  their own action, anyone who has left or has no account is left out, and each person is told once per event.
- **The seven types with a source:** a task given to me; a comment on a task I started or have; my task moved; a request my
  roles decide (holders of its approver permission through a role other than Super Admin's, as far as it reaches, never
  whoever asked unless the rule allows it); my request decided, with the reason; something escalated to me; my roles
  changed (one notice per change, sent at commit, listing the roles as they end up). Types for support, sales, HR and security
  come with their Phase 3 modules.
- **Inbox and email.** Everything is in the inbox, reached from the Control Center's own bell (polled every 30 seconds) at
  `/platform/inbox`. Each person turns email off type by type; it is on by default. A job every minute sends what is due, holds
  each batch for ten minutes so two instances never send one twice, tries again after 5, 30 and 120 minutes, and skips anyone who
  has since lost access. Emails go from the staff organisation and are logged with the other emails.
- Not built: a live stream for the Control Center bell, and daily digests. Due-date reminders came in 4a.

## As built in 3a-2

- **Who reads** (owner's decision of 3 December 2026): each article is for support only or for customers, in one of the
  ticket categories. Everyone in support reads all of them in the Control Center. Any member of an organisation reads the
  published customer articles in the app, searched from their Support page before they ask, and nothing else of the
  knowledge base.
- **Publishing** (owner's decision): whoever works on tickets (`PLATFORM_SUPPORT_WORK`) writes a draft and asks for it to
  be published. `CC_KB_PUBLISH` (Senior Support Engineer, Support Manager) publishes it or returns it with a note, never
  one they started or last changed, which a database check holds too. Changing a published article makes a new draft;
  the published version stays until the change is published. Every version is kept. A draft never published goes
  entirely when thrown away; a publisher retires an article with a reason, and customers no longer see it.
- **Tickets** (owner's decision): a ticket shows the articles linked to it, then the published ones of its category.
  Support links and unlinks them, and sends a customer article to the customer in a reply, which links it. Each article
  counts the tickets it helped with.
- **Keeping them right** (owner's decision): publishing names an owner (whoever started it, unless a publisher names
  someone else) and sets the next review 6 months on, changed per article from 1 to 24 by a publisher. A daily job tells
  the owner once when it falls due; the owner or a publisher marks it still right, which counts the next review from
  that day. Articles due show under Due for review.
- Not built: images and formatting in articles, which are plain text, and articles in more than one language.

## As built in 3a

- **Scope** (owner's decision of 3 December 2026): triage, assignment and service levels now; the knowledge base is its own
  slice next. Customers' tickets stay the source and customers' screens are unchanged; what support keeps sits beside each
  ticket in `control_center`, reached only through functions.
- **Every ticket** gets a number (`TK-000001`), a category, a priority and a severity, from the moment it is opened, by a
  trigger on the ticket itself, whoever opens it. Tickets that existed before are numbered in the order they were opened.
- **Who has it.** Anyone with `PLATFORM_SUPPORT_WORK` takes a ticket nobody has, or gives up their own. Giving one to someone
  else, or taking it from them, needs `CC_TICKET_ASSIGN` (Senior Support Engineer, Support Manager). It can only go to
  someone who works on tickets. Every change is kept in the ticket's history.
- **Business-hours clocks** (owner's decision of 3 December 2026): working hours in India time (seeded Monday to Friday,
  9:00 to 18:00) less the desk's holidays (seeded with the fixed national ones for 2026 and 2027). Each priority has a first
  response and a resolution target in working minutes (seeded: urgent 1 hour and 1 day, high 4 hours and 2 days, medium 1
  day and 5 days, low 2 days and 10 days). The first response clock runs until support's first reply the customer sees; a
  ticket support opens has none. The resolution clock stops while the ticket waits for the customer, is resolved or closed,
  and the time it stood still moves its due time on. A ticket keeps the targets it was given; a new priority takes today's
  policy, timed from when it was opened. Existing tickets were timed from the upgrade, so none was late at once.
- **Missed targets.** A job every five minutes records each miss once and tells whoever has the ticket and everyone with
  `CC_TICKET_ASSIGN`. Three notification types join: a ticket given to me, a customer's reply on my ticket, a missed target.
- `CC_SLA_MANAGE` (Support Manager) changes service levels, hours and holidays, with the password again and a reason; each
  change is audited. Changes apply to clocks from then on: due times already set do not move.
- Not built: categories edited in the app. Escalating a missed target into Escalations came in 4a, the knowledge base
  in 3a-2.

## As built in 3b

- **Scope** (owner's decision of 3 December 2026): the pipeline and discounts now; promotion codes are their own slice
  later. Leads (`L-000001`), deals (`O-000001`), their activities, and proposals (`P-000001`) that price a plan with a
  discount. A won proposal is recorded against the deal and the organisation it names; no plan or invoice changes by itself.
- **Who sees what** (owner's decision): `CC_SALES_WORK` (every sales role) works on one's own leads and deals;
  `CC_SALES_VIEW_ALL` (Senior Sales Executive, Sales Manager, Audit) reads everyone's; `CC_SALES_MANAGE` (Sales Manager)
  works on anyone's and gives them to others, who must work in sales. Someone else's lead answers 404 to an executive.
- **Tiered discounts** (owner's decision): up to 10% needs nobody; above 10% a Sales Manager (`CC_DISCOUNT_APPROVE`);
  above 25% Finance (`PLATFORM_BILLING_MANAGE`) as well. Each limit is an approval rule of slice 2b with its own limit, so
  nobody approves their own discount and the approver is told as for any request. These rules can only be asked for by a
  proposal, never from **Ask for approval**. Whoever may manage decision rules moves the limits, with the password again
  and a reason; a proposal already waiting keeps what it asked for.
- **The lock**, in the database for every caller: once submitted a proposal's plan, price, discount and validity cannot
  change; it cannot be approved, sent or accepted without every approval of its latest submission; it is never deleted.
  One refusal sends it back to be changed and withdraws the other requests; withdrawing it withdraws them too.
- **Closing.** A deal is won only by accepting a proposal (its value becomes that proposal's price for a year) and lost
  only with a reason; neither reopens. Converting a lead carries its activity to the deal.
- Two notification types join: a lead or deal given to me, and my proposal's discount decided.
- Not built: targets and territories, sending proposals by email. Promotion codes came in 3b-2; a pipeline forecast by
  stage weights in 4b.

## As built in 3b-2

- **Who makes a code** (owner's decision of 3 December 2026): the Sales Manager (`CC_PROMOTION_MANAGE`) writes a code
  and asks for it to go live; billing (`PLATFORM_BILLING_MANAGE`, the Billing Admin) makes it live or returns it with a
  note, never one they wrote or changed, which a database check holds too. Billing, the Sales Manager and whoever reads
  all of sales see every code and where it was used. A live code no longer changes; either side pauses, resumes or ends
  it, ending with a reason. A code never made live is withdrawn the same way.
- **What it gives** (owner's decision): a percentage off, more than 0 and at most 50, on the one invoice raised when the
  customer chooses a plan with it. Renewals are at the list price. The code comes off the list price first; credit for
  time already paid on another plan comes off what is left. The invoice keeps the code, its percentage and the amount,
  shown on the invoice, its PDF and the billing page, and the database refuses an invoice whose discount is not exactly
  that percentage of its list price.
- **Limits** (owner's decision): the first and optionally last day it can be used (India days), a limit on uses in all,
  and optionally which plans and billing periods. Each organisation uses a code once: once an invoice raised with it is
  paid. Choosing a plan again replaces the open invoice and gives its use back, and an invoice replaced because its
  credit changed carries the code on. Uses are counted and checked again under a lock as the invoice is raised, so two
  organisations cannot take the last use together.
- The customer enters the code on the billing page before choosing a plan, sees what it gives and on which plans, or why
  it cannot be used: unknown, paused, not started, expired, used up, already used, or not for that plan or period.
- Two notification types join: a code waiting to go live, and my code made live or returned.
- Not built: fixed-amount codes, codes for more than the first invoice, codes limited to new customers, and Razorpay
  offers.

## As built in 3c

- **Scope** (owner's decision of 3 December 2026): personal records, pay, documents, leave and attendance now; recruitment
  (requisitions, candidates, interviews) is its own slice next.
- **Personal file.** Date of birth, personal email and phone, address and emergency contact, and documents (offer letter,
  contract, proofs, education), read by the person themselves and by `CC_HR_RECORD_VIEW`, changed by `CC_HR_RECORD_MANAGE`
  (Senior HR, HR Manager) with a reason. Pay grade and annual CTC are read by the person and by `CC_HR_PAY_MANAGE` (HR
  Manager), who never changes their own, with the password again. The audit names the fields that changed, never their
  values. Audit has none of this: rule 6 holds, and a manager reads a report's leave and attendance, never their file.
- **Leave** (owner's decision): each type has days a year (seeded casual 12, sick 12, earned 15, unpaid with no limit),
  which HR adjusts per person and year with a reason. A request counts working days, Monday to Friday less HR's own
  holidays (seeded with the fixed national ones), or half a day; it stays within one year, may not overlap another, and may
  not take more than is left. The reporting manager decides it; with no manager able to, HR (`CC_LEAVE_MANAGE`). A
  database constraint refuses anyone deciding their own. The person cancels before it starts; HR cancels any, saying why.
  Two notification types: leave waiting for my decision, my leave decided.
- **Attendance** (owner's decision): each person checks in and out once a day, India time. A month reads each day as
  present, on leave, a holiday, a weekend or absent. `CC_ATTENDANCE_MANAGE` (Senior HR, HR Manager) corrects someone
  else's day with a reason, audited with the times before and after.
- **HR roles** (assumption 9, owner's decision): `CC_HR_ROLE_ASSIGN` (HR Manager) gives and takes Senior HR, Recruiter and
  Recruiting Manager, never to themselves, only roles whose permissions they hold, never someone's last role, and each
  change audited with a reason. The HR Manager role stays with Super Admins.
- Not built: shifts, payroll, leave carried over between years, and employees editing their own details. Recruitment came in 3c-2.

## As built in 3c-2

- **Openings** (owner's decision of 3 December 2026): `CC_RECRUIT_MANAGE` (Recruiting Manager, HR Manager) raises an
  opening (role, department, hiring manager, how many, the yearly budget each). It is an approval of slice 2b, rule
  `OPENING`, decided by `CC_HIRING_APPROVE` (HR Manager) and never by whoever raised it; nobody is added until it is
  approved. Cancelling it withdraws everyone still in it; it fills when its last hire accepts.
- **Candidates** (owner's decision): `CC_RECRUIT_WORK` (Recruiter and above) adds them to an open opening, once per email,
  with a resume (downloaded, never shown in the page), and moves them through applied, screening and interview, or out with
  a reason. An offer, and hiring, come only from an offer. Recruiting reads every candidate; an opening's hiring manager
  reads its candidates; anyone else reads only those they interview.
- **Interviews and scorecards** (owner's decision): recruiting schedules a round with 1 to 10 employees, who are told.
  Each gives one scorecard (1 to 5, a recommendation, notes) once the interview has started, and sees the others' only
  after giving their own; recruiting sees them all. **My interviews** is in every operator's menu.
- **Offers and hiring** (owner's decision): `CC_RECRUIT_MANAGE` makes an offer (pay a year, joining day). Within the
  opening's budget it is approved at once; above it, rule `OFFER_ABOVE_BUDGET` waits for `CC_HIRING_APPROVE`. An approved
  offer is accepted, declined or withdrawn; accepted hires them, and the hiring manager and whoever may add employees are
  told. From the joining day, `CC_EMPLOYEE_MANAGE` makes the hire an employee (on probation, in the opening's department,
  reporting to its hiring manager) with their personal email and phone in their personal file and, for whoever may set
  pay, the accepted pay, with the password again. Control Center access is still given separately.
- **Erasing those not hired** (owner's decision): a daily job erases candidates turned down or withdrawn longer ago than
  HR keeps them (12 months, changed by `CC_RECRUIT_SETTINGS`, the HR Manager, with the password again): name, contact
  details, resume, notes, scorecard notes and history. Their number, stage and dates remain for counts.
- Not built: a careers page for applicants, sending offer letters, and interview calendars.

## As built in 4d-1

- **Rules on a move** (owner's decision of 4 December 2026): each move of a workflow may need a permission, reaching the
  task's department or team; a note; or an approval under an approval rule asked for directly. A move needing approval
  raises an approval request and waits: the task stays where it is and makes no other move until the request is
  decided. Approved, it moves if it is still where it was and the move still allowed, otherwise the move lapses and
  whoever asked is told; refused or withdrawn, it stays. Whoever may decide the request reads the task. A move with a
  request waiting cannot be taken out of its workflow, and a switched-off rule stops the move rather than being skipped.
- **Arrival notices:** a state may name a permission whose holders, reaching the task's department or team, are told
  when a task arrives in it. The starter and assignees are already told of every move.
- **Board:** the Tasks page shows one workflow as a board, a column for each state. A card moves by dragging or with its
  menu, through the same checks, and a move needing a note or an approval asks for it first. Finished tasks stay for a
  fortnight; at most 300 cards, the list carrying the rest.

## As built in 6e

- **Customers rate a resolved request** (owner's decisions of 7 December 2026). Once Support resolves a request, the
  notice and email to whoever raised it ask for a rating, and the request's page offers 1 (Very poor) to 5 (Very good)
  with an optional comment. Whoever may follow the request rates it; the rating may be changed for 14 days after it
  was resolved and is then kept as given. Audited in the organisation's log as `SUPPORT_TICKET_RATED`.
- **A poor rating** (1 or 2) tells whoever had the ticket and everyone who gives tickets out (`CC_TICKET_ASSIGN`), in
  their inbox (`TICKET_POOR_RATING`), once each time a rating falls to poor. The ticket stays resolved; a lead decides
  whether to reopen it.
- **Shown** on the ticket in the Control Center (`PLATFORM_SUPPORT_VIEW`); in the Support dataset as **Rating** and
  **Rating comment**; and as Support's measure **Satisfied customers**, the share of the month's ratings that are 4 or
  5, on Department performance, where it can have a target.
- Not built: ratings of tickets Support opened itself, a survey by email link without signing in, and NPS.

## As built in 6d

- **Health from named reasons** (owner's decisions of 7 December 2026). Each day the job `customer-health` works out
  every paying, open organisation's level. Serious reasons: nobody has used it for 14 days (no session renewed in its
  name); an invoice is overdue; it is cancelled and access ends within 30 days. Minor reasons: activity (entries in its
  audit log) in the last 30 days under half of the 30 before, when there were at least 20 before; a support ticket open
  past its first response or resolution target; under a quarter of its seats used, on a plan of four seats or more. One
  serious reason or two minor ones make it **At risk**; one minor one, **Watch**; none, **Healthy**. The thresholds are
  fixed in V49 and written here. Trials, suspended and closed organisations are not assessed.
- **Customer health** under Customers (`PLATFORM_CUSTOMER_VIEW`): worst first, with counts at each level, the reasons in
  words, since when, and who follows each one up; narrowed by level, organisation and "followed up by me / nobody yet".
  The organisation's page shows the same.
- **Follow-up**: customer managers (`PLATFORM_CUSTOMER_MANAGE`) are told in their inbox (`CUSTOMER_AT_RISK`) when an
  organisation becomes At risk, once. One of them names who follows it up, anyone who may see customers, themselves
  included, with a note; that person is told (`CUSTOMER_FOLLOW_UP`). It is audited as `CUSTOMER_FOLLOW_UP_SET`, and ends
  by itself when the organisation is healthy again.
- **Analytics**: the Usage dataset gains **Health** and **Health reasons**, as they stood at each month's last
  assessment, under the dataset's existing opening rules, so reports and segments can use them. Empty before December
  2026.
- Not built: thresholds that can be changed, a score, and health for trials.

## As built in 6c

- **Operators, quick again.** Each operator's last action was found by reading the whole audit log once for every
  operator: with about 1,300 operators and 38,000 entries the page took over five seconds, and end-to-end tests timed
  out. An index on who acted and when (`ix_audit_logs_user_time`) takes that query from 5.7 seconds to 7 ms.
- **Searched and paged on the server.** The page asks for 25 at a time, active first and then by email, narrowed by a
  name or email and by active or deactivated, and says which of how many it shows. Whether the reader is a Super Admin,
  which decides whose authenticator they may reset, comes with the page instead of being found in the whole list.

## As built in 6b

- **GSTR-1 export** (owner's decisions of 7 December 2026). Finance chooses a month on **Invoices** and downloads a
  ZIP: `b2b`, `b2cl`, `b2cs`, `cdnr`, `cdnur`, `hsn(b2b)`, `hsn(b2c)` and `docs`, in the CSV layout of the GSTR-1
  offline tool, a `register` of every invoice and credit note with the table it went to, a `review` list of what was
  left out or would be refused, and a README. B2C Large is an inter-state invoice above Rs 1,00,000 to a buyer without a
  GSTIN; B2C Small is one line for each place of supply and rate, less the month's credit notes on such invoices.
  Needs `PLATFORM_BILLING_VIEW`; audited as `GST_RETURN_EXPORTED`. Finance checks the files against the tool's current
  version and an accountant confirms the return.
- **Place of supply without a GSTIN.** An organisation gives its state in Settings. A buyer's GSTIN decides the place of
  supply; without one, the state given; with neither, the seller's own state, as the law has it when no address is on
  record. Invoices issued before keep what they had; those the return cannot take are listed in `review`.
- **One number series.** GST asks one seller to number its invoices uniquely within a financial year. Invoices were
  numbered by each organisation, so many shared a number. From V47 invoices and credit notes take the next number in
  one platform series a financial year (April to March, in India's time): `BILL-2627-000001`, `CN-2627-000001`, at
  most 16 characters. Numbers issued before stay; the return lists those that repeat.
- Not covered: exemptions, SEZ supplies, exports, reverse charge, amendments and advances; filing itself.

## As built in 6a

- **Closing an organisation** (owner's decisions of 7 December 2026). A Super Admin closes it with a reason and the
  password again; it waits until a different Super Admin approves (rule `ORGANISATION_CLOSURE`, decided only by Super
  Admins, using the 5d hold). Once approved it is closed at once: every member is locked out as with a suspension, the
  subscription is cancelled and support access ends. A Super Admin can reopen it until its data is erased.
- **Erasure 90 days after closing.** The job `organisation-erasure` (every 6 hours) erases everything the
  organisation holds, its attached files and report exports included, except its billing records: subscription,
  invoices, credit notes, payments, refunds and gateway orders, with its name, GSTIN and address, which tax law keeps
  for about six years. Its support tickets go too, with Support's own records about them. Members who belong to no other
  organisation and are not the company's own people are anonymised and signed out everywhere. The erasure is recorded
  as `ORGANISATION_ERASED` with what it removed.
- **Export.** Whoever manages an organisation (`TENANT_MANAGE`) downloads all its data from Settings, at any time while
  it is open; a Super Admin exports it from the Control Center with a reason and the password again, including while
  it is closed and not yet erased. A ZIP of the organisation and its members, a JSON file for each kind of record and
  the attached files; password and key hashes, tokens and sealed values are left out. Audited in the organisation's log
  (`ORGANIZATION_EXPORTED`) or the Control Center's (`ORGANISATION_EXPORTED`).
- **How erasure reaches everything.** Every organisation table has a policy that lets the database owner reach one
  organisation's rows while a function has that organisation in scope, and nobody else. History that refuses deletion
  lets erasure through, references between records that point at each other are checked at the end, and the tables are
  emptied children first. Tests fail if a later migration adds a guard, a loop of references or an outside reference
  that erasure would not handle. Before release it was run, and rolled back, on all 2,375 organisations of a local
  database: all erased, none left with a row, their billing kept.
- Not built: the owner closing their own organisation, and an owner's export once it is closed (a Super Admin exports it
  for them).

## As built in 5d

- **Refunds above a limit wait** (owner's decision of 4 December 2026). A credit note, or a refund of a payment that
  matched no invoice, above ₹25,000 waits for a second Billing Admin or a Super Admin; never whoever asked. A Super
  Admin changes the limit, with a reason (`REFUND_LIMIT_SET`). Within it, nothing changes.
- **Changes to a plan organisations are on wait** the same way. New plans, and plans nobody is on, save at once.
- **How:** the request is checked as it would be done, then kept with an approval request (rules `REFUND_ABOVE_LIMIT`
  and `PLAN_CHANGE`) and answered `202` with it. One may wait for each invoice, payment or plan at a time. Approving it
  asks the approver for their password again and carries it out at once, as the approver. If it can no longer be done,
  for instance because the plan changed meanwhile, it is marked as failed and whoever asked is told
  (`HELD_ACTION_FAILED`). Refused or withdrawn, nothing happens.
- **Where:** an organisation's page lists its held refunds and credit notes, with the limit; the Plans page lists
  held plan changes. Both say what became of each.
- Not built: a second approver for role grants other than privileged ones (owner's decision: 5b is enough).

## As built in 5c

- **A page for the Control Center's own audit log** (owner's decision of 4 December 2026), **Control Center audit**,
  for `PLATFORM_AUDIT_VIEW`: roles, people, approvals, handovers, targets and settings. Until now it had an endpoint but
  no page. The platform's audit log of what operators did to organisations stays as it was.
- **Filters:** who acted (part of an email or name, or `system` for what a job did), the action (by its start, so
  `PRIVILEGED_ROLE` finds every step), the record type and id, the department, and days from and to, in India time.
- **Export to CSV:** what the filters find, up to 50,000 entries, with a reason and the password again. It is audited
  (`AUDIT_EXPORTED`), and its file is kept for seven days for whoever made it, then erased by the daily export-retention
  job; the record of the export stays. A Super Admin sees everyone's exports, not their files. Cells that a spreadsheet
  would read as a formula are prefixed with an apostrophe.
- Not built: a reason for exporting the platform's audit log, which downloads at once and is logged, as before.

## As built in 5b

- **A second Super Admin** (owner's decision of 4 December 2026): a privileged role given by anyone, by any path (an
  operator's roles, HR, an invitation), is not held at once. It waits as an approval request (rule `PRIVILEGED_ROLE`,
  permission `CC_PRIVILEGED_ROLE_APPROVE`, which no role holds, so only Super Admins decide) for a Super Admin other than
  whoever gave it and whoever it is for. The Super Admins are told. Roles given by the database itself, such as the
  first operators, are held at once. With one Super Admin, a privileged role waits until there is a second.
- **Meanwhile:** the rest of the change is made, so someone moved from an ordinary role into a privileged one, or invited
  into one, holds no role until it is approved. Narrowing a held role's scope needs no approval and keeps its end date.
- **90 days** (owner's decision): every privileged role but Super Admin, so that nobody is ever locked out, is held for 90
  days, including those held before (from the upgrade). The holder and the Super Admins are told 14 and 3 days before;
  at the end it is taken away (`ROLE_EXPIRING`, `ROLE_EXPIRED`), audited with the all-zero actor, meaning the system.
  The job `privileged-roles` runs every 15 minutes, so a role can outlast its end by up to that long.
- **Renewing:** a Super Admin asks, on the Roles page, for another 90 days from approval; another Super Admin approves.
- Every step is audited: `PRIVILEGED_ROLE_REQUESTED`, `_GIVEN`, `_RENEWED`, `_REFUSED`, `_WITHDRAWN`, `_LAPSED`
  (approved, but already held or nobody to give it to) and `_EXPIRED`.

## As built in 5a

- **Open work** (owner's decision of 4 December 2026, from the gap analysis): an employee's page shows, to whoever
  manages them, the work still theirs: tasks they have, tickets assigned to them, leads and deals they own,
  vulnerabilities and incidents they own, openings they hire for, interviews they are to give, and escalations waiting
  on them.
- **Handing over:** each kind goes to one person at a time, with a reason and the password again: tickets only to
  someone working on support, leads and deals to someone in sales, vulnerabilities and incidents to someone in security,
  the rest to anyone still here who can sign in. Each item's own history says so, the new holder is told
  (`WORK_HANDED_OVER`), and the handover is audited. It can be used for someone away, too.
- **Leaving:** an employee is not marked as left while any open work is theirs (as before, also not while they can sign
  in, have reports, or head a department or lead a team).
- Not handed over: approvals someone asked for (they are decided as usual), and records they made, which stay theirs.

## As built in 4e-1

- **Department performance** (owner's decision of 4 December 2026): a fixed set of measures for each department, month by
  month, under Organization, **Performance**. Every department and team: tasks finished, the share finished by their due
  date, tasks overdue at month end, approvals decided, the median hours to decide one, and escalations. Each department's
  own, chosen by its code: Support (tickets resolved, first responses and resolutions within their targets), Sales (deals
  won and their value, win rate, median days to win, open pipeline at month end), HR (hires, median days to hire,
  openings filled, leave decided within two working days), Security (vulnerabilities fixed by their due date and overdue
  at month end, incidents closed, access reviews closed on time) and Business analytics (dataset requests decided and
  the median days to decide). A new department has the measures every department has. A share or a median says how many
  records it is of; with none, it reads as nothing to measure.
- **As recorded:** a job records each complete month once, early in the next month (and, the first time, the twelve
  months before), from the records as they were then; a record changed later does not change it. The current month is
  worked out when read, and shown as so far. Months are India time. The scorecard shows 6 or 12 months.
- **Who reads it:** figures are for departments and teams, never a person. `CC_PERFORMANCE_VIEW` reaches as a role is
  given: everywhere, a department (and its teams) or a team alone (Department Lead, Audit). `CC_PERFORMANCE_OWN` reads
  one's own department (the Support, Sales, HR and Security Managers). `CC_PERFORMANCE_MANAGE` reads every department
  (Business Administrator), and will set targets in 4e-2. A Super Admin reads all.

## As built in 4e-2

- **Targets** (owner's decision of 4 December 2026): a department's target for one of its measures is at least or at most
  a figure (a share at most 100), from this month or a later one, with a reason, the password again, and audited. Only
  `CC_PERFORMANCE_MANAGE` sets one, and the database refuses anyone in that department. "No target" from a month takes
  it away. A month already recorded keeps the target it had.
- **Met or missed:** the scorecard shows each department figure against its target, in words beside the figure, as
  recorded for a complete month and as it stands so far for the current one. Teams have no targets.
- **A missed target reaches someone who did not miss it** (slice 4's test): when last month is recorded, each department
  that missed any target is told in one notice (`PERFORMANCE_TARGET_MISSED`), to its head and to everyone who sets
  targets and is not in it; if nobody who sets targets is outside it, the Super Admins are told instead, outside it if
  any are. Months recorded the first time are history and send nothing.
- **Dataset:** Department performance, owned by `CC_PERFORMANCE_MANAGE`: one row for each department or team, measure
  and complete month as recorded, with the target and whether it was met. Reports, charts, exports and schedules work
  on it as on the others.
- Not built: figures for a person, measures of one's own making, weeks, comparison with other organisations, and an
  automatic task or escalation on a miss.

## As built in 4d-2

- **Steps within a stage** (owner's decision of 4 December 2026): the statuses of a deal (Prospecting, Demo, Proposal,
  Negotiation, Won, Lost) and of a candidate (Applied to Hired, Turned down, Withdrew) stay fixed, as discounts, offers,
  hiring, forecasts and reports depend on them. Within each open status, up to ten named steps of one's own may be added,
  such as Legal review within Negotiation. Sales steps are kept by whoever holds `CC_SALES_MANAGE`, hiring steps by
  `CC_RECRUIT_SETTINGS`, both with the password again and a reason, and audited.
- A record entering a status starts at its first step; one closed leaves its step. A step added to a status takes the
  records already there with no step. A step switched off moves its records to the status's next step; a step is
  removed only when nothing is at it.
- A record's page shows its step, and whoever works on it chooses another of its status. Moving a record to another
  status by step follows that record's own rules: a deal is won only by an accepted proposal, and a candidate reaches an
  offer only by being made one. Each change of step is noted in its history.
- **Boards:** the sales Pipeline and each opening show their open records as a board, a column for each step, or for a
  status without steps. Cards move by dragging or with their menu; at most 300.
- The Sales dataset gains the column **Step**.
- Not built: automations on arrival, versions of a pipeline, required fields at a step, and support ticket stages.

## As built in 4c

- **A second grouping column** (owner's decision of 4 December 2026): a report grouped by one column may be split by
  another. The table has every pair, across (a column for each split value) when there are at most eight, otherwise a
  row for each; the export lists every pair. A chart draws at most eight series, in the fixed order of the validated
  categorical palette: the seven largest by their figure over the period, and the rest together as "All others", whose
  figure is worked out from their rows, so an average of them is a true average. Bars sit side by side; a line over time
  draws one line for each. A split report has no forecast.
- **Scheduled reports** (owner's decision): each person subscribes themselves, to a report they see and may export,
  weekly (Mondays, the last complete month) or monthly (the 1st, the last 1 to 12 complete months), at 09:00 India time,
  with a reason. A job runs each as its subscriber: their access is checked again, and the run is an ordinary export
  of theirs, audited, with their reason, kept for seven days. They are told by notification and email, with a link and
  never the figures. When it cannot run for them (the report deleted or no longer shared, its dataset closed to them, or
  their export permission gone) it pauses, says why, and tells them; changing it resumes it. Only the subscriber changes
  or stops their schedule; a Super Admin sees everyone's.
- **Figures as they stood** (owner's decision): a trigger on `subscriptions` keeps `subscription_history`, whoever makes
  the change. Customers and Usage show each organisation's plan, billing cycle and status at each month's end, and Usage
  its plan's limits as the plan stood then. Before the history began they are rebuilt from the latest invoice paid by
  then; with none, the organisation was on trial, on the first plan known. A `planAsOf` column says which:
  Recorded, From invoices or Current.
- Not built: Support and Sales as they stood (each ticket's and deal's status is as it is now; each would need its own
  history), schedules sent to other people, and files attached to emails.

## As built in 4b

- **Scope** (owner's decision of 4 December 2026): forecasts on reports, segments of organisations, and stage weights for
  a pipeline forecast. One migration, V36.
- **Forecasts** (owner's decision): an option on a report grouped by the dataset's month and drawn as a line, for the next
  1 to 12 months. Worked out on each run from the report's own figures, so nothing is stored and a forecast never reads
  more than its reader may: the `forecasts` table proposed in section 6 is not needed. The method is a straight line by
  least squares through the period's complete months (the current month is shown but not used), with the 80% prediction
  interval. A month without rows is 0 for a count or a total, and left out for an average, lowest or highest; counts and
  totals never go below 0. Fewer than six complete months give a note and no figures.
- **Honesty** (owner's decision): each forecast says how far off it would have been: the line fitted without the last
  three complete months, its misses on them as a share of their total. Nothing is saved to compare later.
- **Display and export**: a dashed line on from the actual one, inside a shaded range, with a legend; forecast rows are
  marked in the table. An export leaves the forecast out unless asked, then marks each row Actual or Forecast with its
  range.
- **Pipeline forecast** (owner's decision): the Sales dataset gains `weightedValue`, a deal's value times its stage's
  weight (Prospecting 10%, Demo 25%, Proposal 50%, Negotiation 75%; in full once won, nothing once lost), and
  `organisation`, the customer a deal is for. `CC_SALES_MANAGE` changes a weight with the password again and a reason,
  audited, and never weights a later stage below an earlier one. The weights are on Sales settings, which every sales
  reader now sees beside the discount limits. A pipeline forecast is then an ordinary report: weighted value added up by
  expected close month, over deals created in the period.
- **Segments** (owner's decision): `SG-000001`, a named group of organisations by one to twenty conditions on one dataset.
  An organisation is in it in a month when one of its rows that month meets every condition. Its page shows how many
  were in it each month and who they were in a chosen month. Anyone who makes reports makes them, under the same rules:
  private, or shared with everyone its dataset is open to; only the maker changes or deletes one; each step is audited.
- **Segments in reports**: on any dataset, *Organisation is (not) in segment*, matched by month. Organisation names are
  not unique, so every dataset row carries its organisation's key, which is not a column and is never shown, filtered
  on, grouped by or exported. Members are read only through `dataset_rows`: a report using a segment over a dataset not
  open to its reader is refused without naming the segment. A shared report uses only shared segments, and a segment
  under a shared report stays shared. A segment cannot name another segment.
- Not built: seasonal forecasts (they need two years of history), forecasts grouped by anything but the dataset's month,
  saving forecasts to measure them later, and acting on a segment (an announcement or promotion to its members). Scheduled
  reports, a second grouping column and figures as they stood in a past month came in 4c.

## As built in 4a

- **Scope** (owner's decision of 3 December 2026): warnings before a ticket misses a target, escalating missed tickets,
  escalating again a level up, and task due-date reminders. The existing jobs do the work, so nothing new is scheduled.
- **Warnings** (owner's decision): once a ticket has used a share of a target's working time (75% by default, per
  priority), whoever has it is told once, or, when nobody has it, everyone with `CC_TICKET_ASSIGN`. Nobody is given a
  ticket automatically. A new priority sets new targets, and their warnings are owed again. Tickets open at the upgrade
  were marked warned, so none warned at once.
- **Missed tickets** join Escalations, a set number of working minutes after the first miss (at once by default; empty
  is never), while the ticket is open: to the manager of whoever has it, else their department's head; with nobody
  holding it, it is recorded to nobody, as the assigners were told of the miss.
- **A level up**: an escalation not marked seen within its hours goes to the manager of whoever it went to, or their
  department's head, never back to whoever it waits on, at most to the third level, and only while the approval, task
  or ticket still waits. For tickets the hours are the priority's (24 by default); for approvals and tasks, each
  escalation rule's, empty (as before) by default.
- **Settings** (owner's decision): `CC_SLA_MANAGE` sets each priority's warning share, escalation delay and level-up
  hours beside its targets, with the password again and a reason, audited. `CC_DECISION_RULE_MANAGE` sets a rule's
  level-up hours.
- **Task reminders**: from 9:00 India time, the day before a task is due and on the day, whoever has it (or whoever
  started it, when nobody does) is told once for each; a new due day is reminded again.
- Not built: assigning tickets automatically, warning before an approval or task is late, and anyone without
  `PLATFORM_SUPPORT_VIEW` opening a ticket escalated to them (they see its number and subject).

## As built in 3e

- **Datasets** (owner's decision of 3 December 2026): four, each a fixed, documented set of columns over Control Center
  data. Customers and revenue (one row per organisation and month: plan, invoices raised and their total, promotion
  discount and codes, payments received and failed); Usage (per organisation and month: users, facilities, storage,
  inspections and attachments at the month's last count, against the plan's limits); Support (per ticket: category,
  priority, severity, status, minutes to first response and to resolution, targets missed, articles linked); Sales (per
  opportunity: stage, source, value, months created, expected and closed, days to close, lost reason, proposals and the
  highest discount). Organisations and prospects appear by company name; no dataset has a person's name, email or phone.
  Plans, billing cycles and statuses are as they are now, not as they were in the month.
- **Opening one** (owner's decision, access rule 7): each dataset is owned by a permission: billing
  (`PLATFORM_BILLING_MANAGE`) for revenue, customer management (`PLATFORM_CUSTOMER_MANAGE`) for usage, SLA management
  (`CC_SLA_MANAGE`) for support, sales management (`CC_SALES_MANAGE`) for sales. `CC_DATASET_REQUEST` (Senior Data
  Scientist, Business Administrator) asks for one to be opened to a role, with a reason; a holder of the owning
  permission opens or refuses it, never whoever asked. Either side closes it. Reading also needs
  `PLATFORM_ANALYTICS_VIEW`; a Super Admin reads all. Every step is audited and notified.
- **Reports** (owner's decision): saved views of one dataset: conditions on columns, then either chosen columns of each
  row or one figure (count, total, average, lowest, highest) for each value of a column, drawn as bars, or as a line when
  grouped by month. Private, or shared with everyone the dataset is open to; only the maker changes one. Run over whole
  months, up to 24, with the first 1,000 rows shown.
- **Exports** (owner's decision): CSV of every row of a report, for `PLATFORM_ANALYTICS_EXPORT` holders the dataset is
  open to, with a reason. Each is kept on record with its row count and audited; its file is downloadable by its maker
  for seven days, then a daily job erases it.
- Not built here: a second grouping column, scheduled reports, and figures as they stood in a past month (history of
  plans and statuses), which came in 4c. Forecasts and segments came in 4b.

## As built in 3d-2

- **What is recorded** (owner's decision of 3 December 2026): every attempt to sign in to any account, customers' as well
  as operators': who (or the email tried, for no such account), the outcome (signed in, wrong password, wrong code,
  refused as locked or disabled), whether an authenticator was used, whether it locked the account, the address, and the
  device as a browser and system ("Chrome on Windows"). Confirming a password while signed in is not a sign-in. The
  application can only add to `sign_ins`; security reads it. Of a customer account, security sees its email, status,
  sessions and how many organisations it belongs to, and nothing of their data.
- **Alerts** (owner's decision): the database raises them as sign-ins are added, and tells everyone who works on
  security. An operator signing in from an address or device they have not signed in from before (their first sign-in on
  record is where they start); an operator signing in without an authenticator; any account locked; and one address
  failing against 10 or more accounts within 15 minutes. Each rule keeps one open alert per account or address.
  `CC_SECURITY_POLICY_MANAGE` (Security Manager) changes the counts, with the password again.
- **Dealing with them** (owner's decision): `CC_SECURITY_WORK` acknowledges an alert, dismisses it with a reason, or
  makes an incident of it (unauthorised access, at the severity chosen). `CC_ACCOUNT_SIGN_OUT` (Security Manager) signs
  any account out everywhere with a reason and the password again: its refresh tokens are revoked and access tokens issued
  before then are refused at once, audited.
- **Keeping them** (owner's decision): a daily job erases sign-ins older than 90 days, changed with the counts. Alerts stay.
- Not built: where an address is in the world, blocking addresses, and alerts by email outside the Control Center's own.

## As built in 3d

- **Scope** (owner's decision of 3 December 2026): incidents, vulnerabilities with deadlines and risk exceptions, and
  access reviews. Sign-in monitoring needs every sign-in recorded with its address and device first, and is its own
  slice (3d-2).
- **Incidents.** Anyone in the Control Center reports one (kind, severity Sev 1 to 4, details, the customer affected)
  and follows only their own, adding notes. `CC_SECURITY_WORK` (Security Engineer and above) reads all, moves them through
  investigating, contained and resolved, and takes one nobody has; `CC_SECURITY_MANAGE` (Senior Security Engineer,
  Security Manager) gives them to anyone in security and closes them, which a database check refuses without a root cause.
  `CC_SECURITY_VIEW` reads them, and Audit has it. Everyone who works on security is told of each new one.
- **Vulnerabilities** (owner's decision): each is due by its severity, counted from when it was found: critical 7 days,
  high 30, medium 90, low 180. `CC_SECURITY_POLICY_MANAGE` (Security Manager) changes those with the password again, never
  giving a graver severity longer; a change applies to vulnerabilities found or re-graded from then. Re-grading one moves
  its deadline. Fixing one, or calling it no vulnerability, needs a note. An hourly job tells the owner and the Security
  Manager of each missed deadline once.
- **Risk exceptions** (owner's decision): accepting a risk instead of fixing it is an approval of slice 2b, rule
  `RISK_EXCEPTION`, decided by `CC_RISK_ACCEPT` (Security Manager) and never by whoever asks, until a date at most a year
  away. Approved, the vulnerability reads "risk accepted"; on its date the job reopens it and the deadline counts again.
  It cannot be asked for directly from the approvals page, only from the vulnerability.
- **Access reviews** (owner's decision): `CC_ACCESS_REVIEW_MANAGE` (Security Manager) starts one at a time, listing every
  role every operator holds. `CC_ACCESS_REVIEW` (Senior Security Engineer, Security Manager) keeps or revokes each line,
  never their own (a database check), revoking only a role whose permissions they hold, with a reason and the password
  again. Revoking ends the role at once, audited. The review closes when every line is decided.
- Not built: security policies as documents, scanning, and work on a customer's data, which
  still goes through the customer's own grant (assumption 5).

## Decisions taken

1. **Finance and Audit.** The brief has neither, but today Finance manages plans, invoices and payments, and Audit reads everything.
   Proposed: keep both as default roles outside the five departments, so that billing work is not left to Super Admins alone.
2. **The uncommitted Manager, Member and HR work.** Proposed: keep invitations and the sign-in anchor, and drop the levels, the HR role and
   the Teams page. V18 has been applied only to one local database.
3. **Order of department modules in Phase 3.** Proposed: Support first, because it already has customers' tickets in it.
