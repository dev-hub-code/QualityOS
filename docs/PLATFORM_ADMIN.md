# Platform administration

The Control Center is where the people who run ProductionOS manage plans and customers. It lives in the main app at
`/platform`, with its own navigation. It was built in five phases, all now built, and this page describes what works today.

| Phase | Scope | Status |
|---|---|---|
| 1 | Dashboard, plans, organisation search and detail | Built |
| 2 | Subscriptions, trials, invoices, payments | Built |
| 3 | Feature catalogue, usage limits, analytics | Built |
| 4 | Operators and roles, audit log, email log, jobs | Built |
| 5 | Support console, announcements, settings | Built |

A page joins the navigation only once it works.

Not built yet:

- Partial payments and automatic debits. Each invoice is paid in full by the customer; there are no saved cards or
  mandates.

## Plan changes and renewal

A customer who changes to another plan while a paid period runs is charged the new plan's price less what is left of
what they paid, before GST, less anything credited back since. The new period starts when the invoice is paid. A credit
larger than the new price settles the invoice at once and the rest becomes extra days at the new plan's rate. Renewing
the same plan is not prorated: paying early adds to the time left. A credit is worked out when the invoice is raised, so
an invoice paid days later still carries the credit for those days.

A week before a paid period ends, a renewal invoice is raised on its own for the same plan and cycle, due on the day the
period ends, and the organisation's billing users are told. It is not raised for a trial, a cancelled subscription, an
organisation with an invoice already open, or a period renewed this way before. The price is the plan's price now, or
for a plan no longer offered or agreed with our team, the price last paid for it. Custom invoices raised here are not
prorated: enter the amount agreed.

## Online payment

Razorpay checkout appears on a customer's billing page once `RAZORPAY_KEY_ID` and `RAZORPAY_KEY_SECRET` are set. Without
them customers see no pay button, and invoices are recorded by hand as before. A `rzp_test_` key is test mode, where no
real money moves; a `rzp_live_` key takes real payments. Checkout opens over the billing page and offers UPI, cards,
netbanking and wallets; card and UPI details go to Razorpay only.

In Razorpay's dashboard:

- Turn on automatic capture (Payment Capture settings). ProductionOS also captures a payment left authorised, but only
  for the order's own amount in rupees.
- Add a webhook to `<APP_URL>/api/webhooks/razorpay` for `payment.captured`, `payment.failed`, `order.paid`,
  `refund.processed` and `refund.failed`, and set its secret as `RAZORPAY_WEBHOOK_SECRET`. Without the secret every
  webhook is refused; payments are then confirmed when the customer closes checkout, and refunds by the refunds job.

The amount comes from the invoice, and a payment counts only after ProductionOS has asked Razorpay about it. Neither the
browser's callback nor a webhook's contents settle anything alone. Our order reference is the Razorpay order's receipt.
Payments appear under Payments with provider `RAZORPAY`. Cashfree, used before, is gone; payments recorded through it
stay in the history with provider `CASHFREE`.

A payment that was taken but could not be applied, usually because the invoice was replaced or already paid, is listed
under Payments as waiting for review, with the reason and the amount Razorpay says came in. Refund sends exactly that
amount back through Razorpay, or records a bank transfer already made. If the amount is not known, Razorpay is asked
first, and nothing is refunded if it does not say. While such money waits on an unpaid invoice, no payment can be
recorded by hand for that organisation: refund it first, so the same money is never both applied and refunded. If a
payment was already recorded by hand, the list warns of it. A gateway refund stays listed, as
waiting for Razorpay to confirm, until Razorpay says the refund went through; then the order is `REFUNDED`. A refund
Razorpay refuses or fails puts it back to review, with the reason, to refund again. It is never revenue, so it gets no
credit note.

If a webhook never comes, the `payments` job (every 15 minutes) asks Razorpay about each order it may have taken money
for: unpaid ones for 5 days, and paid ones for a day, in case a second payment came in. A payment that succeeds after an
earlier attempt failed is applied. A second payment on an order is kept for refund. While money waits for review, the
customer cannot start another checkout.

Every gateway refund is saved, with its own reference, before Razorpay is asked, and Razorpay is never asked inside a
database transaction. The reference goes to Razorpay as the refund's receipt and its `X-Refund-Idempotency` key. If
Razorpay's answer is lost, the `refunds` job (every 15 minutes) looks the refund up: if Razorpay has it, its answer is
applied; if Razorpay never received it, it is sent again under the same reference, which Razorpay accepts only once. A payment webhook replayed for an order being or already refunded changes nothing.

## Credit notes and refunds

On an organisation, a paid invoice has a Credit note action (billing operators, with a recent sign-in). It takes an
amount before GST, up to what is left of the invoice; its GST is worked out at the invoice's rate and split as the
invoice was, and crediting all that is left takes exactly the GST left. Each credit note carries one refund:

- Back to the card or UPI, when the invoice was paid through Razorpay. The refund stays in progress until Razorpay
  reports it through its webhook, or an operator presses Check refund.
- By bank transfer, made outside ProductionOS and recorded with its reference and date. A bank reference is used once.

A credit note's refund that failed can be made again with Refund again, through Razorpay or by bank transfer. The failed
refund is kept, and the credit note shows the latest.

Ending the period this invoice paid for is optional, and allowed only for the current period. Credit notes cannot be
changed. The organisation sees them, with PDFs, on its billing page, and its billing users are notified.

## Signing in

Any user, operator or not, can set up an authenticator app on their phone, under Two-factor authentication in My account: they
scan a code (or type a key) and enter the code the app shows. It is optional, and recommended. Once it is set up, every sign-in asks
for a six-digit code after the password. A wrong code counts towards the same lockout as a wrong password, and a code
works once. Anyone without the app signs in with their password alone. Accepting an invitation with an existing account
asks for the code too. Setting it up takes the password, and gives ten recovery codes that each work once. Turning it off,
or replacing the codes, takes the password and a code.

The secret behind the codes is sealed in the database with `SECOND_FACTOR_KEY`, 32 random bytes in base64
(`openssl rand -base64 32`). The local profile has a fixed key so that enrolments survive a restart; production
does not start without one. Losing the key ends every enrolment: each user sets up their app again.

For a lost phone without recovery codes, an organisation's administrator can reset a member in Users, with their own
password. They can reset only someone who belongs to their organisation alone, and has no more access than they do. The
database refuses anyone who also belongs to another organisation or is an operator. For everyone else, a Super Admin or Security opens
Operators and resets an operator's authenticator, or a customer's by email address, with a reason. The person is told by email, and signs in with their password alone until they set up a new app. Setting up and resetting are both in the
audit log, and the operator is emailed each time, so an app set up by somebody else does not go unnoticed.

Every sign-in goes through `/start`. An operator lands on the Control Center and anyone else on their organisation's
dashboard. This only picks the page; the backend refuses platform requests on its own. **Back to workspace** still takes
an operator of a customer organisation into it.

## Bootstrap

The first operator cannot be created by the application, on purpose. Register the account normally, then run this as a
database superuser. Everyone later is invited or added under Operators, which lists 25 at a time, active first; search
by name or email, or show only the active or the deactivated.

```sql
SELECT control_center.bootstrap_operator(id, 'SUPER_ADMIN') FROM users WHERE email = 'someone@example.com';
```

An account must belong to an organisation to sign in. Invited people belong to a reserved one, `Platform
team`, which V18 makes. They have no role in it, it has no subscription, and so it is no customer and has no records.

The first operator registers an organisation of their own. Delete that
organisation's subscription so that it stops being a customer: it then has no plan or state, and no Control Center list
or count includes it except the audit, email and notification logs. Its members see only their account settings and
documentation, and its records are read-only.

```sql
DELETE FROM subscriptions WHERE tenant_id = (
    SELECT m.tenant_id FROM tenant_memberships m JOIN users u ON u.id = m.user_id WHERE u.email = 'someone@example.com');
```

The same statement is the recovery process if no Super Admin can sign in. The application refuses to remove or demote
the last active Super Admin, so this only arises when that account is lost. The same call
brings back a deactivated operator, and replaces whatever roles they had. The application cannot make it. If the last
Super Admin has lost their phone, `DELETE FROM user_second_factors WHERE user_id = ...` lets them sign in
with their password alone.

## Operator roles

Roles are data, in the `control_center` schema (V19). A role is a list of permissions, an operator can hold several, and what
they may do is the sum. No code and no database function names a role: endpoints and functions each ask for a permission.
Adding or changing a role needs no release, and takes effect on the next request. Roles are made, copied and changed under
**Security > Roles**, by whoever holds `CC_ROLE_MANAGE` (by default, only Super Admin).

These come with it (V21). They are starting points: copy one and change the copy, or change it in place. Departments' own
permissions arrive with their slices, so some senior and junior roles allow the same for now.

| Role | Code | Can read | Can change |
|---|---|---|---|
| Super Admin | `SUPER_ADMIN` | Everything | Everything, including permissions added later. It cannot be edited |
| Support Engineer, Senior Support Engineer | `SUPPORT_ENGINEER`, `SENIOR_SUPPORT_ENGINEER` | Customers, usage, tickets, announcements, email log | Tickets, retry an email |
| Support Manager | `SUPPORT_MANAGER` | As a Support Engineer | Also suspend, reactivate, extend, end a trial, announcements, support sessions |
| Sales Executive | `SALES_EXECUTIVE` | Customers, plans, features | Nothing |
| Senior Sales Executive, Sales Manager | `SENIOR_SALES_EXECUTIVE`, `SALES_MANAGER` | Customers, plans, features, usage | Nothing |
| HR Manager | `HR_MANAGER` | Departments, teams, employees | Departments, teams, employees |
| Senior HR | `SENIOR_HR` | Departments, teams, employees | Employees |
| Recruiting Manager | `RECRUITING_MANAGER` | Departments, teams, employees | Nothing |
| Recruiter | `RECRUITER` | Departments, teams | Nothing |
| Security Engineer | `SECURITY_ENGINEER` | Operators, audit log | Nothing |
| Senior Security Engineer | `SENIOR_SECURITY_ENGINEER` | Operators, roles, audit log | Nothing |
| Security Manager | `SECURITY_MANAGER` | Operators, roles, audit log | Reset an authenticator, except their own or a Super Admin's |
| Data Scientist | `DATA_SCIENTIST` | Dashboard, analytics, usage totals: no organisation's own figures | Nothing |
| Senior Data Scientist | `SENIOR_DATA_SCIENTIST` | As a Data Scientist | Export analytics; ask for datasets to be opened |
| Business Administrator | `BUSINESS_ADMINISTRATOR` | Customers, plans, billing, usage, dashboard, settings, jobs, departments and teams | Ask for datasets to be opened |
| Finance | `BILLING_ADMIN` | Customers, plans, features, invoices, payments, billing notices | Plans, features, invoices, payments, subscriptions |
| Audit | `READ_ONLY_AUDITOR` | Everything | Nothing |

V21 renamed four of the V19 roles in place, so their holders, invitations and history carry over with exactly the access they
had: Support became Support Manager, Sales became Sales Manager, Security became Security Manager and Data analytics became
Senior Data Scientist. Finance and Audit are unchanged.

Every operator starts on **Overview** (`/platform/overview`), which shows only the parts their roles let them read across the
whole organisation, and links only to pages they can open. The menu shows a page only to someone whose roles open it.

The database holds these rules, whatever the application does:

- Nobody changes their own roles, or a role they hold. Leaving is allowed.
- Nobody gives, takes away or edits a permission they do not hold. Someone who holds more than you is not yours to change,
  deactivate or bring back.
- Only a Super Admin makes a Super Admin, and the last one cannot leave or be demoted.
- Only a Super Admin gives, takes away or changes a **privileged** role, invites someone into one, or deactivates someone
  who holds one. A role is privileged when it holds a permission that controls access (managing roles, operators, HR
  roles, decision rules or access reviews, signing accounts out, security policy, or managing billing), or when a Super
  Admin marks it so on the Roles page. By default Billing Admin, Security Manager and HR Manager are privileged. An access
  review still takes one away, so reviews keep working. Super Admins see, on the Roles page, anyone holding a privileged
  role that someone else gave them, and keep or remove each.
- A privileged role is held only once **a second Super Admin approves** it: not whoever gave it, and not whoever it is
  for. Until then they do not hold it, so someone moved into one, or invited into one, may hold no role for a while. Ask
  another Super Admin to look under **Approvals**.
- A role somebody holds cannot be given an access-control permission, even by a Super Admin: they would have it with
  nobody else approving. Make a new role with it and give that, which waits for a second Super Admin.
- Every privileged role but Super Admin is held for **90 days**. Its holder and the Super Admins are told 14 and 3 days
  before it ends. To keep it, renew it under **Privileged roles** on the Roles page; another Super Admin approves.
- A role given to someone ends rather than disappears, so who could do what on a day can be answered.
- A role change needs the password again and a reason. Its event is written in the same step, in `control_center.audit_events`,
  which no customer can read and the application cannot write to directly.

### Departments, teams and employees

Under **Organization**. These are ProductionOS's own people and have nothing to do with a customer's. Someone can be recorded
before they have access, and keeps the same record when invited. Changing their position adds to their history and removes
nothing. A role that reads or manages employees can be limited to the holder's own department or team, under Operators, and ends
when they are moved. To record that an operator has left, deactivate them first. See
[what was built and assumed](CONTROL_CENTER_PLAN.md#as-built-in-1b).

A role with few permissions may be listed in a menu whose pages also call for others. The page then says so.

**When someone leaves**, their page shows **Open work** to whoever manages them: tasks, tickets, leads, deals,
vulnerabilities, incidents, openings they hire for, interviews, escalations, help articles they look after and customers
they follow up, still theirs. Hand each kind to someone
else (tickets to support, leads and deals to sales, vulnerabilities and incidents to security) with a reason; they are
told. Deactivate their Control Center access, give their reports another manager, hand over their work, then mark them
as left. Marking them as left cancels their leave still waiting and any approved leave after their last day, and
ends their roles. Leave waits on whoever manages the person now: when the manager changes, it moves to the new one, and
HR decides any request whose approver has lost access or left. `ControlCenterEmployeeLifecycleIT` takes one person from
probation to leaving and checks each of these. See [what was built](CONTROL_CENTER_PLAN.md#as-built-in-5a).

### Work

**My work** lists each operator's unfinished tasks: those with them and those they started. **Tasks** lists every task the reader can
see. Anyone can work on a task they started or were given; others' tasks open to roles that read or manage tasks, as far as those
roles reach. If two people change a task at once, the second is told and nothing is saved over the first: reload and make the
change again. Comments and files never collide. **Workflows**, for whoever may manage them, sets the states tasks move through,
what each move needs (a permission, a note or an approval) and who is told when a task arrives in a state. A move needing
approval waits for it, and the task makes no other move meanwhile. **Tasks** can also be shown as a board of one workflow.
See [what was built](CONTROL_CENTER_PLAN.md#as-built-in-2a).

### Approvals and escalations

**Approvals** lists what is waiting for your decision, what you asked for, and everything your roles let you read. Whoever
asks never decides their own request unless its rule says so, and the database enforces that. A rejection says why.
**Escalations** lists what has come to you because an approval waited, a task was late, or a ticket missed its target: you
can open it and mark it seen. One not seen in time can go a level up, to your manager, at most to the third level. A task
also reminds whoever has it the day before it is due and on the day. **Decision rules**, for whoever may manage them, says who decides each kind of request and how long things
may wait. See [what was built](CONTROL_CENTER_PLAN.md#as-built-in-2b).

### The support desk

**Support** opens on **My tickets**; **Nobody has** shows what is waiting to be taken, and **All tickets** everything, with
the most urgent first. Open a ticket to take it, triage it (category, priority, severity), reply and change its status. Its
first response and resolution clocks count only support's working hours in India, and the resolution clock stops while the
ticket waits for the customer. Senior engineers and the Support Manager give tickets to others. The Support Manager keeps
**Support settings**: targets for each priority, the working week and holidays, and for each priority when to warn and
escalate. Whoever has a ticket is warned once it has used 75% of a target (by default), or everyone who gives tickets out
when nobody has it; a missed target is escalated to the holder's manager. Customers see none of this. See
[what was built](CONTROL_CENTER_PLAN.md#as-built-in-3a) and [SLA automation](CONTROL_CENTER_PLAN.md#as-built-in-4a).

### Sales

**Pipeline** shows open deals by stage and their value; **Leads** the companies that may buy. Executives see their own,
senior executives and the Sales Manager everyone's. Record calls, emails and meetings on a lead, and convert it to a deal
when it qualifies. On a deal, draft a proposal: choose the plan and the discount, and it tells you who must approve. Up to
10% nobody does; above it a Sales Manager, and above 25% Finance too, never the person who asked. Once approved, mark it
sent, then accepted or declined; accepting wins the deal. Changing the organisation's plan stays with Finance. The limits
are under **Discount limits**. The Sales Manager may add steps of your own within each open stage under **Sales
settings**, and the Pipeline can be shown as a board. See [what was built](CONTROL_CENTER_PLAN.md#as-built-in-3b) and
[steps within a stage](CONTROL_CENTER_PLAN.md#as-built-in-4d-2).

### Department performance

**Performance**, under Organization, shows a department's or team's figures month by month: work and decisions for
every department, and each department's own (tickets, deals, hires, vulnerabilities, dataset requests). Last month and
those before are as recorded early the next month; this month is so far. The Support, Sales, HR and Security Managers
read their own department, a Department Lead what their role is given over, and the Business Administrator every
department. The Business Administrator sets **Targets** for a department they are not in, from this month on; each
figure then says whether it met its target. When a month misses one, the department's head and whoever sets targets
are told. The figures are also a dataset for reports. See [what was built](CONTROL_CENTER_PLAN.md#as-built-in-4e-1) and
[targets](CONTROL_CENTER_PLAN.md#as-built-in-4e-2).

### Leave, attendance and HR

Everyone in the Control Center has **My leave** and **Attendance**. Ask for leave there; your manager decides it, or HR if
you have none, and you are told either way. Check in when you start and out when you finish; leave and holidays fill
themselves in. **My personal file** shows what HR keeps about you. Managers decide their reports' leave under **To
decide** and read their attendance, never their personal file. Senior HR and the HR Manager keep personal files and
documents on each employee's page, correct attendance, adjust leave, and keep **HR settings** (leave types and holidays).
Only the HR Manager sees and changes pay, and gives the HR roles. See [what was built](CONTROL_CENTER_PLAN.md#as-built-in-3c).

### Recruitment

The Recruiting Manager raises an **opening** under Organization; HR approves it among the approvals before anyone is
added. Recruiters add **candidates** with their resume, move them along, and schedule interviews. Anyone can be asked to
interview: **My interviews** lists yours; give your scorecard before you see the others'. An offer within the opening's
budget can be given at once; above it, HR approves it first. When a hire's joining day comes, HR makes them an employee
from their candidate page; Control Center access is still given separately. Candidates not hired are erased after the
months HR sets (12 to begin with). The HR Manager may add **Hiring steps** within each stage on the Openings page, such
as a phone call within Screening; each opening's candidates can be shown as a board. See [what was
built](CONTROL_CENTER_PLAN.md#as-built-in-3c-2).

### Promotion codes

The Sales Manager writes a code under Sales, **Promotion codes**: a percentage off (up to 50), the days it can be used,
how many uses in all, and optionally which plans and billing periods. Someone in billing makes it live, never one they
wrote. Customers enter it on their billing page before choosing a plan; it comes off that first invoice only, and each
organisation uses a code once. Pause, resume or end a live code there, and see every invoice it was used on. See
[what was built](CONTROL_CENTER_PLAN.md#as-built-in-3b-2).

### Datasets and reports

Under **Data**. A dataset is a fixed set of figures: customers and revenue, usage, support tickets, or sales
opportunities, by month or by record, with no person's name, email or phone. Nobody reads one until it is opened to a
role they hold. A Senior Data Scientist or Business Administrator asks on **Datasets**, for a role and with a reason;
someone in the team that owns the data opens or refuses it, never the one who asked; either side can close it again.
On **Reports**, anyone reading analytics builds a report over a dataset open to them: the columns of each row, or a figure
for each value of a column as bars or a line over months, with conditions, previewed over any months up to two years.
A report is private until shared, and shared ones show only to those the dataset is open to. Exporting a report to CSV
needs `PLATFORM_ANALYTICS_EXPORT` and a reason; each export is recorded, and its file is kept for seven days for whoever
made it. See [what was built](CONTROL_CENTER_PLAN.md#as-built-in-3e).

### Knowledge base

Support writes articles under Support, **Knowledge base**, for the team or for customers, and asks for each to be
published; a Senior Support Engineer or the Support Manager publishes it, never one they wrote. A ticket offers the
articles of its category: link those that helped, or send a customer article in a reply. Customers search published
customer articles on their Support page. Each article's owner is told when it is due for review, every 6 months unless
changed. See [what was built](CONTROL_CENTER_PLAN.md#as-built-in-3a-2).

### Sign-ins

Every attempt to sign in to any account is listed under Security, **Sign-ins**, with its address and device. Security is
alerted when an operator signs in from somewhere new or without an authenticator, when an account is locked, and when one
address fails against many accounts. Acknowledge an alert, dismiss it with a reason, or make an incident of it. The
Security Manager can sign an account out everywhere from an alert, which ends its sessions at once. Sign-ins are kept
90 days. See [what was built](CONTROL_CENTER_PLAN.md#as-built-in-3d-2).

### Security incidents, vulnerabilities and access reviews

Everyone in the Control Center has **Incidents** under Security: report anything that may put us or a customer at risk,
and follow what you reported. Security engineers take incidents on and work them; a senior engineer or the Security
Manager gives them out and closes them, saying what caused them. **Vulnerabilities** are due by severity (the Security
Manager sets how many days each); a missed deadline tells the owner and the manager. To leave one unfixed for a while, ask
to **accept the risk** until a date: the Security Manager decides it among the approvals, and it reopens on that date.
**Access reviews** list every role every operator holds; reviewers keep or revoke each, never their own, and revoking
ends the role at once. See [what was built](CONTROL_CENTER_PLAN.md#as-built-in-3d).

### Your notifications

The bell in the Control Center menu is yours as a member of staff: tasks given to you, comments and moves on your tasks,
requests waiting for your decision, decisions on your requests, things escalated to you, and changes to your roles. Open
**Notifications** from the bell to read them and to choose which also come by email. See
[what was built](CONTROL_CENTER_PLAN.md#as-built-in-2c).

### Invitations

The link works once, for seven days, for the address it was sent to, and only while whoever sent it could still give
that role. Sending it again or withdrawing it stops the old link. An existing account proves itself with its password, and with its
code if it has an authenticator. Deactivating an invited person ends their session and their sign-in.

The organisation list and page are shared by several teams. The server leaves invoices and payments out for a team that
does not see billing, refuses it the unpaid filter and never sorts by what is owed. Usage and recent activity are left out the
same way. The audit log is not filtered by area, so Security sees entries about billing in it. Each database function checks
the permission too. Being an operator opens nothing by itself: an endpoint must name its area (`PlatformTeamsIT`).

Permissions are read on every request. Removing someone takes effect on their next request.

## Re-authentication

Inviting, adding or changing an operator, saving or archiving a plan, raising an invoice, recording a payment, cancelling, and
suspending or reactivating an organisation need the password again, then allow 10 minutes. The time is held in the
database, and wrong passwords count towards the normal sign-in lockout.

## Audit log

Shows operator actions on the platform and on subscriptions, invoices, payments and organisation status. A customer's
own activity stays out of it. Rows cannot be changed or deleted by the application. Values whose names suggest secrets, tax numbers
or bank details are replaced with `[hidden]` when shown or exported, and each export is itself logged.

## Customer health

**Customer health**, under Customers, lists paying organisations worst first. Each day an organisation is put **At
risk** by any of: nobody has used it for 14 days, an overdue invoice, or a cancellation whose access ends within 30
days; or by two of: activity down by half on the 30 days before, a support ticket past its target, under a quarter of
its seats used. One of the latter makes it **Watch**. Customer managers are told in their inbox when one becomes At
risk; **Take it on** names who follows it up, with a note, until it is healthy again. The organisation's page shows its
health too, and the Usage dataset has it for reports and segments.

## Closing an organisation

A Super Admin closes an organisation from its page with **Close organisation**, giving a reason and the password
again. It waits under **Waiting for approval** until a different Super Admin approves it. Once closed, its members
cannot sign in, its subscription is cancelled and support access ends. Ninety days later its data is erased: everything
but its invoices, credit notes, payments and refunds, which are kept for tax. Until then **Reopen** undoes it.

**Export data** downloads everything the organisation holds as a ZIP, with a reason and the password again. An
organisation's own administrators can download the same from **Settings**, under **Your data**, while it is open.

## Refunds and plan changes that wait

A credit note or refund above the refund limit (₹25,000 to start), and a change to a plan organisations are on, waits
for a second person: another Billing Admin or a Super Admin. Whoever asked sees it under **Waiting for approval**, on the
organisation's page or the Plans page, with a link to its approval. Approving it asks for your password and carries it
out at once. If it can no longer be done, for instance because someone changed the plan meanwhile, whoever asked is
told why. A Super Admin changes the limit with **Change the refund limit**, giving a reason.

It is carried out even if the application stops at the wrong moment, and only once. Whoever runs it holds it for ten
minutes, and the step that changes the records notes what it made in the same transaction. If the application stops
after the approval, or part-way through, the `held-actions` job (every five minutes) takes it up again as whoever
approved it. A credit note or refund already made is not made again: its refund is followed up with Razorpay under its
own reference. After three attempts that stop part-way, it is marked as not done, whoever asked is told, and the System
records it in the audit log. `HeldActionRecoveryIT` stops it at each point.

## Control Center audit

**Control Center audit** shows what was done inside the Control Center: roles given and taken away, people's changes,
approvals, handovers, targets and settings. "System" is a job, such as one ending a privileged role after its 90 days.
Narrow it by who, action (the start of it is enough, such as `PRIVILEGED_ROLE`), record, department and dates. **Export
CSV** exports what the filters find, with a reason and the password again; the export is itself logged, and its file is
kept for you for seven days under **Exports**.

## Notifications, email and jobs

- Notifications lists billing notices only. Quality notifications stay private to each organisation.
- The email log shows one row per email. Only a notification that has used all its attempts can be retried.
- An invoice past its due date is chased once. Each expiry stage is sent once.
- Jobs shows every expected job, its latest result, failures in the last 24 hours, and its recent runs.

## Security

- Every `/api/v1/platform` path needs `PLATFORM_ADMIN`, which only a row in `platform_admins` gives.
- Functions that read across organisations check `platform_admins` themselves, so a mistake in the application
  cannot make them answer for an ordinary member.
- Anything about one organisation is read under that organisation's own tenant context. Row-level security stays on.
- The organisation page shows counts and event names, not the content of quality records.
- Support access: only after an organisation's administrator grants it under Settings (24 hours, 3 days or 7 days,
  withdrawable at any time) can an operator with `PLATFORM_CUSTOMER_MANAGE` open a read-only support view, giving a
  reason and their password again. The session's token is held by the web tier, names the grant, and is checked on
  every request, so withdrawing access or losing the role ends it at once. It carries only the `*_VIEW` permissions
  the organisation's plan allows (not production costs), any request other than a read is refused, and it lasts at
  most 30 minutes. The organisation sees each session's reason and every page read, which cannot be changed.
- Support changes: the administrator can instead let support view and make changes, for 24 hours at most. The
  session then holds the plan's permissions except approvals, closures and sign-offs (every `*_APPROVE` and
  `*_CLOSE`, dispositions, template publishing), user and role management, organisation settings, billing and
  production costs, and it can never change access, billing or support access itself. Starting it notifies the
  organisation's administrators. Every change is in the organisation's support log, and its audit entries show
  "Support (name)", never a member.
- Sensitive actions need the password again, and each operator has a role. See Re-authentication and Operator roles.
- An operator who has set up an authenticator signs in with its code as well as their password. Setting one up is
  optional, so an operator without one is protected by their password alone. See Signing in.

## Plans

A plan's limits and features reach its subscribers at once. A new price reaches them on their next invoice, and issued
invoices never change. So a change to a plan with subscribers shows how many it reaches, and must give a reason.

Each saved state is kept in `subscription_plan_versions`, which the application cannot change or delete.

| Action | Rule |
|---|---|
| Create, copy | Starts out of sale and off the website |
| Deactivate | No new customers. Existing subscribers stay on it |
| Archive | Refused while anyone is on the plan, and for the trial plan. Cannot be undone |
| Website visibility | Hides a plan from the public price list. It can still be chosen in the app while offered |

Limits on users, facilities, storage, attachments and monthly inspections are described under Usage limits. API
requests are not limited. All amounts are in INR. The database refuses another currency until conversion exists.

## States

| Shown | Meaning |
|---|---|
| Trial | Trialling, and the period has not ended |
| Active | Paid, and the period has not ended |
| Grace | The period has ended, within the plan's grace days. Everything still works |
| Read-only | Grace has ended. Records can be read and exported, not changed |

A cancelled subscription keeps its state until its period ends. There is no separate stored `EXPIRED` or `CANCELLED`
state. Suspension is separate again: it is set on the organisation, not the subscription, and stops members whatever
the subscription's state (see Subscription lifecycle).

## Dashboard figures

Calculated in the database from real records. Dates use Indian Standard Time. Period figures use the chosen dates, and
state counts are as of now. Charts group by calendar month, so a short period shows one or two bars.

| Figure | Definition |
|---|---|
| Contract at a moment | For each organisation, the latest paid invoice whose period covers that moment, unless the subscription was already cancelled |
| MRR | The sum of contracts now, without GST. An annual invoice counts as one twelfth. The price agreed counts, before any credit for unused time. Trials, unpaid invoices and cancelled subscriptions count for nothing |
| ARR | MRR × 12 |
| Expired | Grace plus read-only |
| Outstanding invoices | The total of issued, unpaid invoices, with GST |
| Gross collected | Successful payments applied to invoices in the period, with GST. This is money received, unlike MRR. Money waiting for review is not counted |
| Refunded | Refunds of credit notes that went through in the period, with GST, whenever the payment was. Money sent back from review is left out, as it was never counted as collected |
| Net collected | Gross collected less refunded. Negative when more went back than came in |
| Collection rate | Of invoices issued in the period and not void, the share by value that is paid |
| Churn rate | Of the organisations paying when the period began, the share whose subscription was cancelled in it. A trial that never paid is not counted |
| Became paying | Organisations registered that month that have ever paid an invoice |

A rate shows "No data" when there is nothing to measure. Churn counts a cancellation made in the period, even if the
paid time has not run out. An undone cancellation is not counted.

## Testing

```bash
cd backend && ./mvnw verify -Dit.test='PlatformControlCenterIT,SubscriptionIT' -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false
cd frontend && npx playwright test e2e/billing.spec.ts
```

**Who may do what** is written down in [AUTHORIZATION_MATRIX.md](AUTHORIZATION_MATRIX.md): each built-in role's
permissions, every Control Center endpoint's check, and every database function the application may call, with who
gets past each. `AuthorizationMatrixIT` works it out from the running application and fails when it differs, so a
change to anyone's access is made in that file on purpose. When it fails, compare `backend/target/AUTHORIZATION_MATRIX.md`
with it and copy it over if the change is meant.

## Billing operations

### Subscription lifecycle

The stored states stay `TRIALING` and `ACTIVE`. Everything else follows from dates, so access stays right even if no job has run. Each operation goes through `SubscriptionService` or `OrganizationService`.

| Operation | How it happens | Effect |
|---|---|---|
| Start | Registration | A trial on the default plan |
| Activate, renew, convert to paid, change plan | Raise an invoice, then record its payment | The plan and period change only when the invoice is paid |
| Extend trial, subscription or grace | Extend, with a reason | Moves the end date. Grace and read-only follow from it |
| End trial | End trial, with a reason | The trial ends now and grace starts |
| Cancel, resume | With a reason | Marks the subscription. Access continues to the end of the period |
| Suspend, restore | With a reason | Members lose access on their next request. No record is changed or deleted |

`Expired` means grace or read-only, and a read-only organisation keeps read and export access. Only an operator's suspension can be reactivated: a sign-up that expired has nobody left to return to it. An operator cannot suspend the organisation they are signed in to.

Every action writes an audit row in that organisation's trail, with its reason.

### Payments

Payments are recorded by hand or arrive through Razorpay (see Online payment). Each pays one invoice, and the amount must equal the invoice total, because partial payments are not part of the financial model. Failed attempts are kept and listed under the Failed filter. These are what needs following up.

A reference pays one invoice across the whole platform, ignoring case and provider. Repeating it on the same invoice returns the first payment, so a gateway callback can safely arrive twice. A unique index in the database enforces this, so two payments with the same reference arriving at the same moment for different organisations cannot both be saved: the second is refused as already used.

Every payment, by hand or through Razorpay, goes through `SubscriptionService.settle`.

### GST on invoices

**This is not reviewed by an accountant, and ProductionOS does not claim GST compliance.**

From this release, an invoice stores its tax treatment when issued, by comparing the state codes opening the seller's and buyer's GSTINs:

| Seller and buyer | Invoice shows |
|---|---|
| Same state | CGST and SGST, half each |
| Different states | IGST |
| Buyer without a GSTIN | The state they gave in Settings decides; with none given, the seller's state |
| Seller's GSTIN not set | One GST line, and the treatment stays undetermined |

It does not handle exemptions, SEZ supplies or exports. Invoices issued earlier keep what they had. Set `BILLING_SELLER_GSTIN` and `BILLING_SAC_CODE` once an accountant has confirmed them.

Invoices and credit notes are numbered in one series for the whole platform each financial year, `BILL-2627-000001` and `CN-2627-000001`, as GST asks of one seller. Numbers issued before this release were counted by each organisation and repeat.

### The monthly GST return

On **Invoices**, choose the month under **GST return for** and **Download GSTR-1 files**. The ZIP holds a CSV for each GSTR-1 table in the offline tool's layout, a register of every invoice and credit note, and `review.csv`: what was left out (no tax split, cancelled) or would be refused (a repeated number, no SAC code). Import the tables into the current offline tool, check the review list, and have an accountant confirm the return before filing.

## Features

A feature is something a plan can include. Keep this apart from roles: a plan decides what an organisation has bought, a role decides what a person may do, and both are checked.

Plans keep their `features` list, and any value sits beside it in `feature_values`. A value is a number, text or structured JSON. A blank number means unlimited.

**A feature only restricts anything once the product enforces it.** Enforcement is code, in `PlanAccess`, and today covers `NCR_CAPA`, `REPORTS`, `ADVANCED` and `MANUFACTURING`. The Features page shows these as "Restricted by the app". Every other feature is "Delivered by your team": it appears on plans and the website, but leaving it out of a plan takes nothing away in the product. Creating one needs the operator to confirm that, so a feature that looks like a paid module but unlocks nothing cannot be added by mistake. `PlatformEntitlementsIT` checks that an organisation without each enforced feature loses every permission it covers.

An inactive feature cannot be added to another plan. Plans that have it keep it, and an enforced feature stays enforced. On a plan with subscribers, a change needs a reason, reaches them at once, and joins the plan's history.

## Usage limits

| Limit | Counted | Checked when |
|---|---|---|
| Users | Active members plus pending invitations | Adding or inviting |
| Facilities | Facilities not archived | Adding |
| Storage | Bytes in attachments not removed | Uploading, before the file is stored |
| Attachments | Attachments not removed | Uploading, before the file is stored |
| Inspections a month | Inspections started since the 1st, in the organisation's time zone | Starting an inspection |

Blank means no limit, and every plan starts blank. Each check holds a lock on the organisation's subscription, so two requests cannot both take the last place. A refused inspection leaves the lot waiting: nothing is released or changed. A removed attachment stops counting, although its file is kept as evidence, so the disk holds more than the figure shows.

Usage is near a limit from 80%, and reaches it at 100%. A suggested plan is the next one offered that would fit what the organisation uses now. Daily history comes from a job that runs every six hours and replaces that day's row, so history starts on the day this is deployed.

API requests are not limited. There is no customer API to meter, so a limit would mean nothing.

## Analytics definitions

All amounts are in Indian rupees, without GST unless stated, and plans can only be priced in rupees. A period runs from the start of its first day to the end of its last, in India time.

| Figure | Definition |
|---|---|
| MRR | The same as the dashboard, at the end of the period: each organisation's latest paid invoice covering that moment, with annual invoices divided by 12. Cancelled subscriptions are left out |
| ARR | MRR times 12 |
| New customers | Organisations whose first paid invoice falls in the period |
| Average revenue per organisation | MRR divided by paying organisations at the end of the period |
| Customer churn | Organisations paying at the start and not at the end, as a share of those paying at the start |
| Revenue churn | Monthly revenue lost from organisations paying at the start, through leaving or moving to less, as a share of MRR at the start. Upgrades and new customers do not offset it |
| Trial conversion | Of organisations registered in the period, the share with a paid invoice by now. A recent period looks low because its trials have not finished |
| Revenue by plan | MRR by the plan name on each invoice |
| Subscription distribution | Organisations by current plan, including trials |
| Outstanding receivables | The total of all issued invoices not yet paid, today, whatever the period |
| Gross collected, refunded and net collected | The same as the dashboard, with GST |
| Payment collection rate | The same as the dashboard: paid value as a share of invoices issued in the period, leaving out void ones |

A suspended organisation's contract still counts towards MRR until it ends or is cancelled.

**The same figure in more than one place.** `AnalyticsReconciliationIT` checks that these agree:

- MRR and ARR on the dashboard, on Analytics, in its by-plan split, and in the latest month of the chart. ARR is
  twelve times the MRR shown.
- Money collected in a month on the dashboard, on Analytics, and in the Customers dataset. Every dataset counts by
  India's months, whatever the server's time zone.
- The dashboard's churn rate and Analytics' customer churn, for a period in which a paying organisation cancels. They
  measure different things: the dashboard counts cancelling, even with paid time left, and Analytics counts no longer
  paying at the end.

Some figures differ on purpose:

- MRR counts the price agreed, so a promotion code taken off a first invoice does not lower it.
- An organisation whose renewal is unpaid leaves MRR, and counts as lost, until it pays, even during grace.
- The Support and Sales datasets put a ticket or deal in the month it was opened. **Performance** counts what happened
  in the month: resolved, answered, won, lost or rated.

The audit also asked for customer acquisition cost and revenue concentration. Neither is calculated: there is no record
of sales and marketing spend, and no figure for revenue by customer beyond the Customers dataset, which a report can
sort.

CSV exports give amounts to the paisa, and negative amounts stay numbers.


## Settings

Only a Super Admin can change settings, with the password and a reason. Every operator can read them, and customers
cannot. Secrets stay in the environment.

| Setting | Effect |
|---|---|
| Trial days | The trial every new organisation gets. A running trial keeps its end date; use Extend to change one |
| Default grace days | Used for plans created afterwards. Existing plans keep their own |
| New sign-ups | When closed, registration is refused. Existing accounts and invitations still work |
| Support email | Shown to customers during maintenance |
| Maintenance mode | Customers keep read access, but lose change permissions, as they do when read-only. Operators keep platform access. Takes effect on the next request |

## Announcements

Super Admins and Support publish banners with a severity, an audience (everyone, on trial, or paying) and dates, in
Indian Standard Time. Critical ones cannot be dismissed. Dismissal is remembered in that browser only.

## Support console

**Ratings.** When a request is resolved, the customer is asked to rate it from 1 to 5, with a comment, on the
request's page; they may change it for 14 days. The rating shows on the ticket. A 1 or 2 tells whoever had the ticket
and those who give tickets out; the ticket stays resolved unless a lead reopens it. Support's **Satisfied customers**
measure is the share of the month's ratings that are 4 or 5, and the Support dataset carries each rating.

Shows contact, subscription, billing, usage counts and failed emails for one organisation. It shows no quality record
content, and gives no way to sign in as a customer.

Tickets move between `OPEN`, `IN_PROGRESS`, `WAITING_FOR_CUSTOMER`, `RESOLVED` and `CLOSED`. A closed ticket cannot
change. Notes can be added but not edited. The application role has no rights on either table, so only database
functions that check for an operator can reach them. Audit rows for tickets stay in the operator's own trail and hold
ids and states only, because an organisation can read its own trail.

Super Admins and Support can change tickets. Audit can read them, and no other team can.

A customer raises a request from Support in the app. Any member may raise one and follows the requests they raised;
someone with `TENANT_MANAGE` follows every request their organisation raised. On such a ticket an operator either adds
an internal note, which stays among operators, or replies to the customer. The customer sees their own messages and
the replies, signed "ProductionOS support", never internal notes. Each reply and status change tells the person who
raised the request, in the app and by email. A reply from the customer puts a ticket that was waiting on them, or
resolved, back to `OPEN`. A ticket that support opened stays private and cannot take a reply to the customer.
