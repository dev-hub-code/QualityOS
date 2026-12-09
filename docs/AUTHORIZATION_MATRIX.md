# Authorization matrix

Who may do what in the Control Center, as the application does it. `AuthorizationMatrixIT` works this
out from the running application and fails when it differs from this file, so a change to anyone's
access is made here on purpose, beside the code. It writes what it found to
`backend/target/AUTHORIZATION_MATRIX.md`.

It looks at each built-in role, held by one operator alone, and at three others: **a former operator**
(left: switched off, employee record closed), **a customer's member** (an organisation's owner, not an
operator) and **no user**, as a background job runs.

* **Endpoints**: the check Spring makes before the request reaches the service, on the permissions the
  application gives that person when they sign in. Most endpoints name one permission. Those that only
  ask for an operator (`PLATFORM_ADMIN`) leave the real check to the database function they call.
* **Database functions**: each function the application's database role may call, called as that role
  on the person's behalf with empty arguments, and rolled back. *Refused* means the function said
  `insufficient_privilege`. A function that let someone in may still narrow what they see to their own
  records, team or department; those rules are tested with each module, and a refusal may come
  back as an answer such as `NOT_SUPER` or `NOT_FOUND` rather than an error. Functions that let in
  **anyone** are of three kinds: background jobs, which run with no user (`*_due`, `*_sweep`,
  `customer_health_assess`, `notification_emails_due`, `platform_tenant_ids`); those that answer an
  outsider with nothing or with a refusal; and the few meant for everyone (published help articles,
  checking a promotion code, the platform's state). No customer reaches the database except through
  an endpoint above.

"Every operator" means all the roles below, and nobody else.

## Roles and their permissions

| Role | Permissions |
|---|---|
| SUPER_ADMIN | every permission |
| READ_ONLY_AUDITOR | CC_APPROVAL_VIEW, CC_EMPLOYEE_VIEW, CC_ORG_VIEW, CC_PERFORMANCE_VIEW, CC_ROLE_VIEW, CC_SALES_VIEW_ALL, CC_SECURITY_VIEW, CC_TASK_VIEW, PLATFORM_ANALYTICS_EXPORT, PLATFORM_ANALYTICS_VIEW, PLATFORM_AUDIT_VIEW, PLATFORM_BILLING_VIEW, PLATFORM_CUSTOMER_VIEW, PLATFORM_PLAN_VIEW, PLATFORM_SUPPORT_VIEW, PLATFORM_SYSTEM_VIEW, PLATFORM_USAGE_VIEW |
| BILLING_ADMIN | CC_APPROVAL_REQUEST, CC_TASK_CREATE, PLATFORM_BILLING_MANAGE, PLATFORM_BILLING_VIEW, PLATFORM_CUSTOMER_VIEW, PLATFORM_INVOICE_MANAGE, PLATFORM_PLAN_VIEW |
| SUPPORT_MANAGER | CC_APPROVAL_REQUEST, CC_APPROVE, CC_KB_PUBLISH, CC_PERFORMANCE_OWN, CC_SLA_MANAGE, CC_TASK_CREATE, CC_TICKET_ASSIGN, PLATFORM_CUSTOMER_MANAGE, PLATFORM_CUSTOMER_VIEW, PLATFORM_SUPPORT_VIEW, PLATFORM_SUPPORT_WORK, PLATFORM_USAGE_VIEW |
| SENIOR_SUPPORT_ENGINEER | CC_APPROVAL_REQUEST, CC_KB_PUBLISH, CC_TASK_CREATE, CC_TICKET_ASSIGN, PLATFORM_CUSTOMER_VIEW, PLATFORM_SUPPORT_VIEW, PLATFORM_SUPPORT_WORK, PLATFORM_USAGE_VIEW |
| SUPPORT_ENGINEER | CC_APPROVAL_REQUEST, CC_TASK_CREATE, PLATFORM_CUSTOMER_VIEW, PLATFORM_SUPPORT_VIEW, PLATFORM_SUPPORT_WORK, PLATFORM_USAGE_VIEW |
| SALES_MANAGER | CC_APPROVAL_REQUEST, CC_APPROVE, CC_DISCOUNT_APPROVE, CC_PERFORMANCE_OWN, CC_PROMOTION_MANAGE, CC_SALES_MANAGE, CC_SALES_VIEW_ALL, CC_SALES_WORK, CC_TASK_CREATE, PLATFORM_CUSTOMER_VIEW, PLATFORM_PLAN_VIEW, PLATFORM_USAGE_VIEW |
| SENIOR_SALES_EXECUTIVE | CC_APPROVAL_REQUEST, CC_SALES_VIEW_ALL, CC_SALES_WORK, CC_TASK_CREATE, PLATFORM_CUSTOMER_VIEW, PLATFORM_PLAN_VIEW, PLATFORM_USAGE_VIEW |
| SALES_EXECUTIVE | CC_APPROVAL_REQUEST, CC_SALES_WORK, CC_TASK_CREATE, PLATFORM_CUSTOMER_VIEW, PLATFORM_PLAN_VIEW |
| HR_MANAGER | CC_APPROVAL_REQUEST, CC_APPROVE, CC_ATTENDANCE_MANAGE, CC_EMPLOYEE_MANAGE, CC_EMPLOYEE_VIEW, CC_HIRING_APPROVE, CC_HR_PAY_MANAGE, CC_HR_RECORD_MANAGE, CC_HR_RECORD_VIEW, CC_HR_ROLE_ASSIGN, CC_LEAVE_MANAGE, CC_ORG_MANAGE, CC_ORG_VIEW, CC_PERFORMANCE_OWN, CC_RECRUIT_MANAGE, CC_RECRUIT_SETTINGS, CC_RECRUIT_WORK, CC_TASK_CREATE |
| SENIOR_HR | CC_APPROVAL_REQUEST, CC_ATTENDANCE_MANAGE, CC_EMPLOYEE_MANAGE, CC_EMPLOYEE_VIEW, CC_HR_RECORD_MANAGE, CC_HR_RECORD_VIEW, CC_LEAVE_MANAGE, CC_ORG_VIEW, CC_TASK_CREATE |
| RECRUITING_MANAGER | CC_APPROVAL_REQUEST, CC_EMPLOYEE_VIEW, CC_ORG_VIEW, CC_RECRUIT_MANAGE, CC_RECRUIT_WORK, CC_TASK_CREATE |
| RECRUITER | CC_APPROVAL_REQUEST, CC_ORG_VIEW, CC_RECRUIT_WORK, CC_TASK_CREATE |
| SECURITY_MANAGER | CC_ACCESS_REVIEW, CC_ACCESS_REVIEW_MANAGE, CC_ACCOUNT_SIGN_OUT, CC_APPROVAL_REQUEST, CC_APPROVE, CC_PERFORMANCE_OWN, CC_RISK_ACCEPT, CC_ROLE_VIEW, CC_SECURITY_MANAGE, CC_SECURITY_POLICY_MANAGE, CC_SECURITY_VIEW, CC_SECURITY_WORK, CC_TASK_CREATE, PLATFORM_AUDIT_VIEW, PLATFORM_SECOND_FACTOR_RESET |
| SENIOR_SECURITY_ENGINEER | CC_ACCESS_REVIEW, CC_APPROVAL_REQUEST, CC_ROLE_VIEW, CC_SECURITY_MANAGE, CC_SECURITY_VIEW, CC_SECURITY_WORK, CC_TASK_CREATE, PLATFORM_AUDIT_VIEW |
| SECURITY_ENGINEER | CC_APPROVAL_REQUEST, CC_SECURITY_VIEW, CC_SECURITY_WORK, CC_TASK_CREATE, PLATFORM_AUDIT_VIEW |
| BUSINESS_ADMINISTRATOR | CC_APPROVAL_REQUEST, CC_DATASET_REQUEST, CC_ORG_VIEW, CC_PERFORMANCE_MANAGE, CC_PERFORMANCE_VIEW, CC_TASK_CREATE, PLATFORM_ANALYTICS_VIEW, PLATFORM_BILLING_VIEW, PLATFORM_CUSTOMER_VIEW, PLATFORM_PLAN_VIEW, PLATFORM_SYSTEM_VIEW, PLATFORM_USAGE_VIEW |
| SENIOR_DATA_SCIENTIST | CC_APPROVAL_REQUEST, CC_DATASET_REQUEST, CC_TASK_CREATE, PLATFORM_ANALYTICS_EXPORT, PLATFORM_ANALYTICS_VIEW |
| DATA_SCIENTIST | CC_APPROVAL_REQUEST, CC_TASK_CREATE, PLATFORM_ANALYTICS_VIEW |
| DEPARTMENT_LEAD | CC_APPROVAL_REQUEST, CC_APPROVE, CC_EMPLOYEE_VIEW, CC_PERFORMANCE_VIEW, CC_TASK_CREATE, CC_TASK_MANAGE, CC_TASK_VIEW |

## Endpoints

| Endpoint | Check | Who gets past it |
|---|---|---|
| GET `/api/v1/control-center/analytics/datasets` | `hasAnyAuthority('PLATFORM_ANALYTICS_VIEW', 'CC_DATASET_REQUEST', 'PLATFORM_BILLING_MANAGE', 'PLATFORM_CUSTOMER_MANAGE', 'CC_SLA_MANAGE', 'CC_SALES_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SUPPORT_MANAGER, SALES_MANAGER, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| GET `/api/v1/control-center/analytics/datasets/access` | `hasAnyAuthority('PLATFORM_ANALYTICS_VIEW', 'CC_DATASET_REQUEST', 'PLATFORM_BILLING_MANAGE', 'PLATFORM_CUSTOMER_MANAGE', 'CC_SLA_MANAGE', 'CC_SALES_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SUPPORT_MANAGER, SALES_MANAGER, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| POST `/api/v1/control-center/analytics/datasets/access/{id}/close` | `hasAnyAuthority('CC_DATASET_REQUEST', 'PLATFORM_BILLING_MANAGE', 'PLATFORM_CUSTOMER_MANAGE', 'CC_SLA_MANAGE', 'CC_SALES_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN, SUPPORT_MANAGER, SALES_MANAGER, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST |
| POST `/api/v1/control-center/analytics/datasets/access/{id}/decision` | `hasAnyAuthority('PLATFORM_BILLING_MANAGE', 'PLATFORM_CUSTOMER_MANAGE', 'CC_SLA_MANAGE', 'CC_SALES_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN, SUPPORT_MANAGER, SALES_MANAGER |
| POST `/api/v1/control-center/analytics/datasets/{code}/access` | `hasAuthority('CC_DATASET_REQUEST')` | SUPER_ADMIN, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST |
| GET `/api/v1/control-center/analytics/exports` | `hasAuthority('PLATFORM_ANALYTICS_EXPORT')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SENIOR_DATA_SCIENTIST |
| GET `/api/v1/control-center/analytics/exports/{id}/file` | `hasAuthority('PLATFORM_ANALYTICS_EXPORT')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SENIOR_DATA_SCIENTIST |
| POST `/api/v1/control-center/analytics/preview` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| GET `/api/v1/control-center/analytics/report-schedules` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| DELETE `/api/v1/control-center/analytics/report-schedules/{id}` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| GET `/api/v1/control-center/analytics/reports` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| POST `/api/v1/control-center/analytics/reports` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| DELETE `/api/v1/control-center/analytics/reports/{id}` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| GET `/api/v1/control-center/analytics/reports/{id}` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| PUT `/api/v1/control-center/analytics/reports/{id}` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| POST `/api/v1/control-center/analytics/reports/{id}/exports` | `hasAuthority('PLATFORM_ANALYTICS_EXPORT')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SENIOR_DATA_SCIENTIST |
| GET `/api/v1/control-center/analytics/reports/{id}/result` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| PUT `/api/v1/control-center/analytics/reports/{id}/schedule` | `hasAuthority('PLATFORM_ANALYTICS_EXPORT')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SENIOR_DATA_SCIENTIST |
| GET `/api/v1/control-center/analytics/roles` | `hasAuthority('CC_DATASET_REQUEST')` | SUPER_ADMIN, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST |
| GET `/api/v1/control-center/analytics/segments` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| POST `/api/v1/control-center/analytics/segments` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| POST `/api/v1/control-center/analytics/segments/preview` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| DELETE `/api/v1/control-center/analytics/segments/{id}` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| GET `/api/v1/control-center/analytics/segments/{id}` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| PUT `/api/v1/control-center/analytics/segments/{id}` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| GET `/api/v1/control-center/analytics/segments/{id}/result` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| GET `/api/v1/control-center/approval-rules` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/approval-rules` | `hasAuthority('CC_DECISION_RULE_MANAGE')` | SUPER_ADMIN |
| GET `/api/v1/control-center/approval-rules/permissions` | `hasAuthority('CC_DECISION_RULE_MANAGE')` | SUPER_ADMIN |
| PUT `/api/v1/control-center/approval-rules/{id}` | `hasAuthority('CC_DECISION_RULE_MANAGE')` | SUPER_ADMIN |
| GET `/api/v1/control-center/approvals` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/approvals` | `hasAuthority('CC_APPROVAL_REQUEST')` | SUPER_ADMIN, BILLING_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, RECRUITER, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST, DEPARTMENT_LEAD |
| GET `/api/v1/control-center/approvals/{id}` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/approvals/{id}/decision` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/approvals/{id}/withdraw` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/audit-logs` | `hasAuthority('PLATFORM_AUDIT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| GET `/api/v1/control-center/audit-logs/exports` | `hasAuthority('PLATFORM_AUDIT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| POST `/api/v1/control-center/audit-logs/exports` | `hasAuthority('PLATFORM_AUDIT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| GET `/api/v1/control-center/audit-logs/exports/{id}/file` | `hasAuthority('PLATFORM_AUDIT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| GET `/api/v1/control-center/dashboard` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/departments` | `hasAnyAuthority('CC_ORG_VIEW', 'CC_ORG_MANAGE', 'CC_EMPLOYEE_VIEW', 'CC_EMPLOYEE_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, RECRUITER, BUSINESS_ADMINISTRATOR, DEPARTMENT_LEAD |
| POST `/api/v1/control-center/departments` | `hasAuthority('CC_ORG_MANAGE')` | SUPER_ADMIN, HR_MANAGER |
| PUT `/api/v1/control-center/departments/{id}` | `hasAuthority('CC_ORG_MANAGE')` | SUPER_ADMIN, HR_MANAGER |
| GET `/api/v1/control-center/employees` | `hasAnyAuthority('CC_EMPLOYEE_VIEW', 'CC_EMPLOYEE_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, DEPARTMENT_LEAD |
| POST `/api/v1/control-center/employees` | `hasAuthority('CC_EMPLOYEE_MANAGE')` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| GET `/api/v1/control-center/employees/{id}` | `hasAnyAuthority('CC_EMPLOYEE_VIEW', 'CC_EMPLOYEE_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, DEPARTMENT_LEAD |
| PUT `/api/v1/control-center/employees/{id}` | `hasAuthority('CC_EMPLOYEE_MANAGE')` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| POST `/api/v1/control-center/employees/{id}/hand-over` | `hasAuthority('CC_EMPLOYEE_MANAGE')` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| GET `/api/v1/control-center/employees/{id}/history` | `hasAnyAuthority('CC_EMPLOYEE_VIEW', 'CC_EMPLOYEE_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, DEPARTMENT_LEAD |
| GET `/api/v1/control-center/employees/{id}/open-work` | `hasAuthority('CC_EMPLOYEE_MANAGE')` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| GET `/api/v1/control-center/escalation-rules` | `hasAuthority('CC_DECISION_RULE_MANAGE')` | SUPER_ADMIN |
| POST `/api/v1/control-center/escalation-rules` | `hasAuthority('CC_DECISION_RULE_MANAGE')` | SUPER_ADMIN |
| PUT `/api/v1/control-center/escalation-rules/{id}` | `hasAuthority('CC_DECISION_RULE_MANAGE')` | SUPER_ADMIN |
| GET `/api/v1/control-center/escalations` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/escalations/{id}/acknowledge` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/hierarchy` | `hasAnyAuthority('CC_EMPLOYEE_VIEW', 'CC_EMPLOYEE_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, DEPARTMENT_LEAD |
| GET `/api/v1/control-center/hr/attendance` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/hr/attendance/check-in` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/hr/attendance/check-out` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| PUT `/api/v1/control-center/hr/attendance/{employeeId}/{day}` | `hasAuthority('CC_ATTENDANCE_MANAGE')` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| DELETE `/api/v1/control-center/hr/documents/{documentId}` | `hasAuthority('CC_HR_RECORD_MANAGE')` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| GET `/api/v1/control-center/hr/documents/{documentId}` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/hr/holidays` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/hr/holidays` | `hasAuthority('CC_LEAVE_MANAGE')` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| DELETE `/api/v1/control-center/hr/holidays/{date}` | `hasAuthority('CC_LEAVE_MANAGE')` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| GET `/api/v1/control-center/hr/leave` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/hr/leave` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/hr/leave-types` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/hr/leave-types` | `hasAuthority('CC_LEAVE_MANAGE')` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| PUT `/api/v1/control-center/hr/leave-types/{code}` | `hasAuthority('CC_LEAVE_MANAGE')` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| POST `/api/v1/control-center/hr/leave/adjustments` | `hasAuthority('CC_LEAVE_MANAGE')` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| GET `/api/v1/control-center/hr/leave/balances` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/hr/leave/{id}/cancel` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/hr/leave/{id}/decision` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/hr/me` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/hr/records/{employeeId}` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| PUT `/api/v1/control-center/hr/records/{employeeId}` | `hasAuthority('CC_HR_RECORD_MANAGE')` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| GET `/api/v1/control-center/hr/records/{employeeId}/documents` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/hr/records/{employeeId}/documents` | `hasAuthority('CC_HR_RECORD_MANAGE')` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| PUT `/api/v1/control-center/hr/records/{employeeId}/pay` | `hasAuthority('CC_HR_PAY_MANAGE')` | SUPER_ADMIN, HR_MANAGER |
| GET `/api/v1/control-center/hr/roles/{employeeId}` | `hasAuthority('CC_HR_ROLE_ASSIGN')` | SUPER_ADMIN, HR_MANAGER |
| PUT `/api/v1/control-center/hr/roles/{employeeId}/{role}` | `hasAuthority('CC_HR_ROLE_ASSIGN')` | SUPER_ADMIN, HR_MANAGER |
| GET `/api/v1/control-center/knowledge-base` | `hasAnyAuthority('PLATFORM_SUPPORT_VIEW', 'PLATFORM_SUPPORT_WORK', 'CC_KB_PUBLISH')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| POST `/api/v1/control-center/knowledge-base` | `hasAuthority('PLATFORM_SUPPORT_WORK')` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| GET `/api/v1/control-center/knowledge-base/tickets/{ticketId}` | `hasAnyAuthority('PLATFORM_SUPPORT_VIEW', 'PLATFORM_SUPPORT_WORK', 'CC_KB_PUBLISH')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| PUT `/api/v1/control-center/knowledge-base/tickets/{ticketId}/articles/{articleId}` | `hasAuthority('PLATFORM_SUPPORT_WORK')` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| GET `/api/v1/control-center/knowledge-base/{id}` | `hasAnyAuthority('PLATFORM_SUPPORT_VIEW', 'PLATFORM_SUPPORT_WORK', 'CC_KB_PUBLISH')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| PUT `/api/v1/control-center/knowledge-base/{id}/care` | `hasAuthority('CC_KB_PUBLISH')` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER |
| POST `/api/v1/control-center/knowledge-base/{id}/decision` | `hasAuthority('CC_KB_PUBLISH')` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER |
| POST `/api/v1/control-center/knowledge-base/{id}/discard` | `hasAuthority('PLATFORM_SUPPORT_WORK')` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| PUT `/api/v1/control-center/knowledge-base/{id}/draft` | `hasAuthority('PLATFORM_SUPPORT_WORK')` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| POST `/api/v1/control-center/knowledge-base/{id}/retire` | `hasAuthority('CC_KB_PUBLISH')` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER |
| POST `/api/v1/control-center/knowledge-base/{id}/reviewed` | `hasAnyAuthority('PLATFORM_SUPPORT_VIEW', 'PLATFORM_SUPPORT_WORK', 'CC_KB_PUBLISH')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| POST `/api/v1/control-center/knowledge-base/{id}/submit` | `hasAuthority('PLATFORM_SUPPORT_WORK')` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| GET `/api/v1/control-center/notifications` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/notifications/preferences` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| PUT `/api/v1/control-center/notifications/preferences/{type}` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/notifications/read-all` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/notifications/unread-count` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/notifications/{id}/read` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/performance` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/performance/departments/{departmentId}` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/performance/departments/{departmentId}/targets` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| PUT `/api/v1/control-center/performance/departments/{departmentId}/targets` | `hasAuthority('CC_PERFORMANCE_MANAGE')` | SUPER_ADMIN, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/control-center/permissions` | `hasAnyAuthority('CC_ROLE_VIEW', 'PLATFORM_OPERATOR_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER |
| GET `/api/v1/control-center/pipelines/{pipeline}/board` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/pipelines/{pipeline}/records/{id}` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| PUT `/api/v1/control-center/pipelines/{pipeline}/records/{id}` | `hasAnyAuthority('CC_SALES_WORK', 'CC_RECRUIT_WORK')` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, HR_MANAGER, RECRUITING_MANAGER, RECRUITER |
| GET `/api/v1/control-center/pipelines/{pipeline}/stages` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/pipelines/{pipeline}/stages` | `hasAnyAuthority('CC_SALES_MANAGE', 'CC_RECRUIT_SETTINGS')` | SUPER_ADMIN, SALES_MANAGER, HR_MANAGER |
| DELETE `/api/v1/control-center/pipelines/{pipeline}/stages/{id}` | `hasAnyAuthority('CC_SALES_MANAGE', 'CC_RECRUIT_SETTINGS')` | SUPER_ADMIN, SALES_MANAGER, HR_MANAGER |
| PUT `/api/v1/control-center/pipelines/{pipeline}/stages/{id}` | `hasAnyAuthority('CC_SALES_MANAGE', 'CC_RECRUIT_SETTINGS')` | SUPER_ADMIN, SALES_MANAGER, HR_MANAGER |
| GET `/api/v1/control-center/promotions` | `hasAnyAuthority('CC_PROMOTION_MANAGE', 'PLATFORM_BILLING_VIEW', 'PLATFORM_BILLING_MANAGE', 'CC_SALES_VIEW_ALL')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| POST `/api/v1/control-center/promotions` | `hasAuthority('CC_PROMOTION_MANAGE')` | SUPER_ADMIN, SALES_MANAGER |
| GET `/api/v1/control-center/promotions/{id}` | `hasAnyAuthority('CC_PROMOTION_MANAGE', 'PLATFORM_BILLING_VIEW', 'PLATFORM_BILLING_MANAGE', 'CC_SALES_VIEW_ALL')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| PUT `/api/v1/control-center/promotions/{id}` | `hasAuthority('CC_PROMOTION_MANAGE')` | SUPER_ADMIN, SALES_MANAGER |
| POST `/api/v1/control-center/promotions/{id}/decision` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| POST `/api/v1/control-center/promotions/{id}/state` | `hasAnyAuthority('CC_PROMOTION_MANAGE', 'PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN, SALES_MANAGER |
| POST `/api/v1/control-center/promotions/{id}/submit` | `hasAuthority('CC_PROMOTION_MANAGE')` | SUPER_ADMIN, SALES_MANAGER |
| GET `/api/v1/control-center/recruitment/candidates` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/recruitment/candidates/{id}` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| PUT `/api/v1/control-center/recruitment/candidates/{id}` | `hasAuthority('CC_RECRUIT_WORK')` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER, RECRUITER |
| POST `/api/v1/control-center/recruitment/candidates/{id}/employee` | `hasAuthority('CC_EMPLOYEE_MANAGE')` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| POST `/api/v1/control-center/recruitment/candidates/{id}/interviews` | `hasAuthority('CC_RECRUIT_WORK')` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER, RECRUITER |
| POST `/api/v1/control-center/recruitment/candidates/{id}/offers` | `hasAuthority('CC_RECRUIT_MANAGE')` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER |
| GET `/api/v1/control-center/recruitment/candidates/{id}/resume` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/recruitment/candidates/{id}/resume` | `hasAuthority('CC_RECRUIT_WORK')` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER, RECRUITER |
| POST `/api/v1/control-center/recruitment/candidates/{id}/stage` | `hasAuthority('CC_RECRUIT_WORK')` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER, RECRUITER |
| GET `/api/v1/control-center/recruitment/interviews/mine` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/recruitment/interviews/{id}/cancel` | `hasAuthority('CC_RECRUIT_WORK')` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER, RECRUITER |
| POST `/api/v1/control-center/recruitment/interviews/{id}/scorecard` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/recruitment/offers/{id}/settle` | `hasAuthority('CC_RECRUIT_MANAGE')` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER |
| GET `/api/v1/control-center/recruitment/openings` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/recruitment/openings` | `hasAuthority('CC_RECRUIT_MANAGE')` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER |
| GET `/api/v1/control-center/recruitment/openings/{id}` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/recruitment/openings/{id}/cancel` | `hasAuthority('CC_RECRUIT_MANAGE')` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER |
| POST `/api/v1/control-center/recruitment/openings/{id}/candidates` | `hasAuthority('CC_RECRUIT_WORK')` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER, RECRUITER |
| GET `/api/v1/control-center/recruitment/people` | `hasAnyAuthority('CC_RECRUIT_WORK', 'CC_RECRUIT_MANAGE', 'CC_HIRING_APPROVE')` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER, RECRUITER |
| GET `/api/v1/control-center/recruitment/settings` | `hasAnyAuthority('CC_RECRUIT_WORK', 'CC_RECRUIT_MANAGE', 'CC_HIRING_APPROVE')` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER, RECRUITER |
| PUT `/api/v1/control-center/recruitment/settings` | `hasAuthority('CC_RECRUIT_SETTINGS')` | SUPER_ADMIN, HR_MANAGER |
| GET `/api/v1/control-center/roles` | `hasAnyAuthority('CC_ROLE_VIEW', 'PLATFORM_OPERATOR_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER |
| POST `/api/v1/control-center/roles` | `hasAuthority('CC_ROLE_MANAGE')` | SUPER_ADMIN |
| GET `/api/v1/control-center/roles/ceiling-review` | `hasAnyAuthority('CC_ROLE_VIEW', 'PLATFORM_OPERATOR_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER |
| POST `/api/v1/control-center/roles/ceiling-review/{assignmentId}` | `hasAuthority('CC_ROLE_MANAGE')` | SUPER_ADMIN |
| GET `/api/v1/control-center/roles/privileged-holders` | `hasAnyAuthority('CC_ROLE_VIEW', 'PLATFORM_OPERATOR_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER |
| POST `/api/v1/control-center/roles/privileged-holders/{assignmentId}/renew` | `hasAuthority('CC_ROLE_MANAGE')` | SUPER_ADMIN |
| PUT `/api/v1/control-center/roles/{id}` | `hasAuthority('CC_ROLE_MANAGE')` | SUPER_ADMIN |
| PUT `/api/v1/control-center/roles/{id}/privileged` | `hasAuthority('CC_ROLE_MANAGE')` | SUPER_ADMIN |
| GET `/api/v1/control-center/sales/discount-limits` | `hasAnyAuthority('CC_SALES_WORK', 'CC_SALES_VIEW_ALL', 'CC_DECISION_RULE_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| PUT `/api/v1/control-center/sales/discount-limits/{ruleId}` | `hasAuthority('CC_DECISION_RULE_MANAGE')` | SUPER_ADMIN |
| GET `/api/v1/control-center/sales/leads` | `hasAnyAuthority('CC_SALES_WORK', 'CC_SALES_VIEW_ALL')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| POST `/api/v1/control-center/sales/leads` | `hasAuthority('CC_SALES_WORK')` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| GET `/api/v1/control-center/sales/leads/{id}` | `hasAnyAuthority('CC_SALES_WORK', 'CC_SALES_VIEW_ALL')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| PUT `/api/v1/control-center/sales/leads/{id}` | `hasAuthority('CC_SALES_WORK')` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| GET `/api/v1/control-center/sales/leads/{id}/activities` | `hasAnyAuthority('CC_SALES_WORK', 'CC_SALES_VIEW_ALL')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| POST `/api/v1/control-center/sales/leads/{id}/activities` | `hasAuthority('CC_SALES_WORK')` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| POST `/api/v1/control-center/sales/leads/{id}/convert` | `hasAuthority('CC_SALES_WORK')` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| PUT `/api/v1/control-center/sales/leads/{id}/owner` | `hasAuthority('CC_SALES_MANAGE')` | SUPER_ADMIN, SALES_MANAGER |
| GET `/api/v1/control-center/sales/opportunities` | `hasAnyAuthority('CC_SALES_WORK', 'CC_SALES_VIEW_ALL')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| POST `/api/v1/control-center/sales/opportunities` | `hasAuthority('CC_SALES_WORK')` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| GET `/api/v1/control-center/sales/opportunities/{id}` | `hasAnyAuthority('CC_SALES_WORK', 'CC_SALES_VIEW_ALL')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| PUT `/api/v1/control-center/sales/opportunities/{id}` | `hasAuthority('CC_SALES_WORK')` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| GET `/api/v1/control-center/sales/opportunities/{id}/activities` | `hasAnyAuthority('CC_SALES_WORK', 'CC_SALES_VIEW_ALL')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| POST `/api/v1/control-center/sales/opportunities/{id}/activities` | `hasAuthority('CC_SALES_WORK')` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| PUT `/api/v1/control-center/sales/opportunities/{id}/owner` | `hasAuthority('CC_SALES_MANAGE')` | SUPER_ADMIN, SALES_MANAGER |
| GET `/api/v1/control-center/sales/opportunities/{id}/proposals` | `hasAnyAuthority('CC_SALES_WORK', 'CC_SALES_VIEW_ALL')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| POST `/api/v1/control-center/sales/opportunities/{id}/proposals` | `hasAuthority('CC_SALES_WORK')` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| GET `/api/v1/control-center/sales/people` | `hasAnyAuthority('CC_SALES_WORK', 'CC_SALES_VIEW_ALL')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| GET `/api/v1/control-center/sales/pipeline` | `hasAnyAuthority('CC_SALES_WORK', 'CC_SALES_VIEW_ALL')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| GET `/api/v1/control-center/sales/plans` | `hasAuthority('CC_SALES_WORK')` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| GET `/api/v1/control-center/sales/proposals/{id}` | `hasAnyAuthority('CC_SALES_WORK', 'CC_SALES_VIEW_ALL')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| PUT `/api/v1/control-center/sales/proposals/{id}` | `hasAuthority('CC_SALES_WORK')` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| POST `/api/v1/control-center/sales/proposals/{id}/status` | `hasAuthority('CC_SALES_WORK')` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| POST `/api/v1/control-center/sales/proposals/{id}/submit` | `hasAuthority('CC_SALES_WORK')` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| GET `/api/v1/control-center/sales/stage-weights` | `hasAnyAuthority('CC_SALES_WORK', 'CC_SALES_VIEW_ALL')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| PUT `/api/v1/control-center/sales/stage-weights/{stage}` | `hasAuthority('CC_SALES_MANAGE')` | SUPER_ADMIN, SALES_MANAGER |
| GET `/api/v1/control-center/security/access-reviews` | `hasAnyAuthority('CC_ACCESS_REVIEW', 'CC_ACCESS_REVIEW_MANAGE')` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER |
| POST `/api/v1/control-center/security/access-reviews` | `hasAuthority('CC_ACCESS_REVIEW_MANAGE')` | SUPER_ADMIN, SECURITY_MANAGER |
| POST `/api/v1/control-center/security/access-reviews/items/{itemId}/decision` | `hasAuthority('CC_ACCESS_REVIEW')` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER |
| GET `/api/v1/control-center/security/access-reviews/{id}` | `hasAnyAuthority('CC_ACCESS_REVIEW', 'CC_ACCESS_REVIEW_MANAGE')` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER |
| POST `/api/v1/control-center/security/access-reviews/{id}/close` | `hasAuthority('CC_ACCESS_REVIEW_MANAGE')` | SUPER_ADMIN, SECURITY_MANAGER |
| POST `/api/v1/control-center/security/accounts/{userId}/sign-out` | `hasAuthority('CC_ACCOUNT_SIGN_OUT')` | SUPER_ADMIN, SECURITY_MANAGER |
| GET `/api/v1/control-center/security/incidents` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/security/incidents` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/security/incidents/{id}` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| PUT `/api/v1/control-center/security/incidents/{id}` | `hasAuthority('CC_SECURITY_WORK')` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| POST `/api/v1/control-center/security/incidents/{id}/notes` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| PUT `/api/v1/control-center/security/incidents/{id}/owner` | `hasAuthority('CC_SECURITY_WORK')` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| GET `/api/v1/control-center/security/people` | `hasAuthority('CC_SECURITY_WORK')` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| GET `/api/v1/control-center/security/policies` | `hasAnyAuthority('CC_SECURITY_VIEW', 'CC_SECURITY_WORK', 'CC_SECURITY_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| PUT `/api/v1/control-center/security/policies/{severity}` | `hasAuthority('CC_SECURITY_POLICY_MANAGE')` | SUPER_ADMIN, SECURITY_MANAGER |
| GET `/api/v1/control-center/security/sign-in-alerts` | `hasAnyAuthority('CC_SECURITY_VIEW', 'CC_SECURITY_WORK', 'CC_SECURITY_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| GET `/api/v1/control-center/security/sign-in-alerts/{id}` | `hasAnyAuthority('CC_SECURITY_VIEW', 'CC_SECURITY_WORK', 'CC_SECURITY_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| POST `/api/v1/control-center/security/sign-in-alerts/{id}/decision` | `hasAuthority('CC_SECURITY_WORK')` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| POST `/api/v1/control-center/security/sign-in-alerts/{id}/incident` | `hasAuthority('CC_SECURITY_WORK')` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| GET `/api/v1/control-center/security/sign-in-settings` | `hasAnyAuthority('CC_SECURITY_VIEW', 'CC_SECURITY_WORK', 'CC_SECURITY_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| PUT `/api/v1/control-center/security/sign-in-settings` | `hasAuthority('CC_SECURITY_POLICY_MANAGE')` | SUPER_ADMIN, SECURITY_MANAGER |
| GET `/api/v1/control-center/security/sign-ins` | `hasAnyAuthority('CC_SECURITY_VIEW', 'CC_SECURITY_WORK', 'CC_SECURITY_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| GET `/api/v1/control-center/security/vulnerabilities` | `hasAnyAuthority('CC_SECURITY_VIEW', 'CC_SECURITY_WORK', 'CC_SECURITY_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| POST `/api/v1/control-center/security/vulnerabilities` | `hasAuthority('CC_SECURITY_WORK')` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| GET `/api/v1/control-center/security/vulnerabilities/{id}` | `hasAnyAuthority('CC_SECURITY_VIEW', 'CC_SECURITY_WORK', 'CC_SECURITY_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| PUT `/api/v1/control-center/security/vulnerabilities/{id}` | `hasAuthority('CC_SECURITY_WORK')` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| PUT `/api/v1/control-center/security/vulnerabilities/{id}/owner` | `hasAuthority('CC_SECURITY_WORK')` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| POST `/api/v1/control-center/security/vulnerabilities/{id}/risk-exception` | `hasAuthority('CC_SECURITY_WORK')` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| GET `/api/v1/control-center/support/assignees` | `hasAuthority('PLATFORM_SUPPORT_WORK')` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| GET `/api/v1/control-center/support/categories` | `hasAuthority('PLATFORM_SUPPORT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| GET `/api/v1/control-center/support/holidays` | `hasAuthority('PLATFORM_SUPPORT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| POST `/api/v1/control-center/support/holidays` | `hasAuthority('CC_SLA_MANAGE')` | SUPER_ADMIN, SUPPORT_MANAGER |
| DELETE `/api/v1/control-center/support/holidays/{date}` | `hasAuthority('CC_SLA_MANAGE')` | SUPER_ADMIN, SUPPORT_MANAGER |
| GET `/api/v1/control-center/support/hours` | `hasAuthority('PLATFORM_SUPPORT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| PUT `/api/v1/control-center/support/hours` | `hasAuthority('CC_SLA_MANAGE')` | SUPER_ADMIN, SUPPORT_MANAGER |
| GET `/api/v1/control-center/support/sla-policies` | `hasAuthority('PLATFORM_SUPPORT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| PUT `/api/v1/control-center/support/sla-policies/{priority}` | `hasAuthority('CC_SLA_MANAGE')` | SUPER_ADMIN, SUPPORT_MANAGER |
| GET `/api/v1/control-center/support/tickets` | `hasAuthority('PLATFORM_SUPPORT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| GET `/api/v1/control-center/support/tickets/{id}` | `hasAuthority('PLATFORM_SUPPORT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| GET `/api/v1/control-center/support/tickets/{id}/activity` | `hasAuthority('PLATFORM_SUPPORT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| PUT `/api/v1/control-center/support/tickets/{id}/assignee` | `hasAuthority('PLATFORM_SUPPORT_WORK')` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| GET `/api/v1/control-center/support/tickets/{id}/rating` | `hasAuthority('PLATFORM_SUPPORT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| PUT `/api/v1/control-center/support/tickets/{id}/triage` | `hasAuthority('PLATFORM_SUPPORT_WORK')` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| DELETE `/api/v1/control-center/task-files/{fileId}` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/task-files/{fileId}` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/task-people` | `hasAnyAuthority('CC_TASK_CREATE', 'CC_TASK_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, RECRUITER, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST, DEPARTMENT_LEAD |
| GET `/api/v1/control-center/task-places` | `hasAnyAuthority('CC_TASK_CREATE', 'CC_TASK_MANAGE', 'CC_WORKFLOW_MANAGE', 'CC_APPROVAL_REQUEST', 'CC_DECISION_RULE_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, RECRUITER, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST, DEPARTMENT_LEAD |
| GET `/api/v1/control-center/tasks` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/tasks` | `hasAuthority('CC_TASK_CREATE')` | SUPER_ADMIN, BILLING_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, RECRUITER, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST, DEPARTMENT_LEAD |
| GET `/api/v1/control-center/tasks/board` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/tasks/{id}` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| PUT `/api/v1/control-center/tasks/{id}` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/tasks/{id}/activity` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| PUT `/api/v1/control-center/tasks/{id}/assignees` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/tasks/{id}/comments` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/tasks/{id}/comments` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/tasks/{id}/escalations` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/tasks/{id}/files` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/tasks/{id}/files` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/tasks/{id}/move` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/control-center/teams` | `hasAnyAuthority('CC_ORG_VIEW', 'CC_ORG_MANAGE', 'CC_EMPLOYEE_VIEW', 'CC_EMPLOYEE_MANAGE')` | SUPER_ADMIN, READ_ONLY_AUDITOR, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, RECRUITER, BUSINESS_ADMINISTRATOR, DEPARTMENT_LEAD |
| POST `/api/v1/control-center/teams` | `hasAuthority('CC_ORG_MANAGE')` | SUPER_ADMIN, HR_MANAGER |
| PUT `/api/v1/control-center/teams/{id}` | `hasAuthority('CC_ORG_MANAGE')` | SUPER_ADMIN, HR_MANAGER |
| GET `/api/v1/control-center/workflows` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| POST `/api/v1/control-center/workflows` | `hasAuthority('CC_WORKFLOW_MANAGE')` | SUPER_ADMIN |
| GET `/api/v1/control-center/workflows/permissions` | `hasAuthority('CC_WORKFLOW_MANAGE')` | SUPER_ADMIN |
| PUT `/api/v1/control-center/workflows/{id}` | `hasAuthority('CC_WORKFLOW_MANAGE')` | SUPER_ADMIN |
| GET `/api/v1/platform-notices` | none | anyone |
| POST `/api/v1/platform/accounts/second-factor/reset` | `hasAuthority('PLATFORM_SECOND_FACTOR_RESET')` | SUPER_ADMIN, SECURITY_MANAGER |
| GET `/api/v1/platform/analytics` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| GET `/api/v1/platform/analytics/export` | `hasAuthority('PLATFORM_ANALYTICS_EXPORT')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SENIOR_DATA_SCIENTIST |
| GET `/api/v1/platform/announcements` | `hasAuthority('PLATFORM_SUPPORT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| POST `/api/v1/platform/announcements` | `hasAuthority('PLATFORM_CUSTOMER_MANAGE')` | SUPER_ADMIN, SUPPORT_MANAGER |
| PUT `/api/v1/platform/announcements/{id}` | `hasAuthority('PLATFORM_CUSTOMER_MANAGE')` | SUPER_ADMIN, SUPPORT_MANAGER |
| GET `/api/v1/platform/audit-logs` | `hasAuthority('PLATFORM_AUDIT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| GET `/api/v1/platform/audit-logs/export` | `hasAuthority('PLATFORM_AUDIT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| GET `/api/v1/platform/customer-health` | `hasAuthority('PLATFORM_CUSTOMER_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/customer-health/follow-up-choices` | `hasAuthority('PLATFORM_CUSTOMER_MANAGE')` | SUPER_ADMIN, SUPPORT_MANAGER |
| GET `/api/v1/platform/customer-health/{tenantId}` | `hasAuthority('PLATFORM_CUSTOMER_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| PUT `/api/v1/platform/customer-health/{tenantId}/follow-up` | `hasAuthority('PLATFORM_CUSTOMER_MANAGE')` | SUPER_ADMIN, SUPPORT_MANAGER |
| GET `/api/v1/platform/dashboard` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| GET `/api/v1/platform/email-logs` | `hasAuthority('PLATFORM_SUPPORT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| GET `/api/v1/platform/features` | `hasAuthority('PLATFORM_PLAN_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| POST `/api/v1/platform/features` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| PUT `/api/v1/platform/features/{code}` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| POST `/api/v1/platform/features/{code}/active` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| GET `/api/v1/platform/features/{code}/organisations` | `hasAuthority('PLATFORM_PLAN_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| POST `/api/v1/platform/features/{code}/plans` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| GET `/api/v1/platform/held-actions` | `hasAuthority('PLATFORM_BILLING_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/invitations` | `hasAuthority('PLATFORM_AUDIT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| POST `/api/v1/platform/invitations` | `hasAuthority('PLATFORM_OPERATOR_MANAGE')` | SUPER_ADMIN |
| POST `/api/v1/platform/invitations/{id}/resend` | `hasAuthority('PLATFORM_OPERATOR_MANAGE')` | SUPER_ADMIN |
| POST `/api/v1/platform/invitations/{id}/revoke` | `hasAuthority('PLATFORM_OPERATOR_MANAGE')` | SUPER_ADMIN |
| GET `/api/v1/platform/invoices` | `hasAuthority('PLATFORM_BILLING_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/invoices/export` | `hasAuthority('PLATFORM_BILLING_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/invoices/gst-return` | `hasAuthority('PLATFORM_BILLING_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/jobs` | `hasAuthority('PLATFORM_SYSTEM_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/jobs/{job}/runs` | `hasAuthority('PLATFORM_SYSTEM_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/notifications` | `hasAuthority('PLATFORM_BILLING_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/operators` | `hasAuthority('PLATFORM_AUDIT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| POST `/api/v1/platform/operators` | `hasAuthority('PLATFORM_OPERATOR_MANAGE')` | SUPER_ADMIN |
| PUT `/api/v1/platform/operators/{userId}` | `hasAuthority('PLATFORM_OPERATOR_MANAGE')` | SUPER_ADMIN |
| POST `/api/v1/platform/operators/{userId}/second-factor/reset` | `hasAuthority('PLATFORM_SECOND_FACTOR_RESET')` | SUPER_ADMIN, SECURITY_MANAGER |
| GET `/api/v1/platform/organisations` | `hasAuthority('PLATFORM_CUSTOMER_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/organisations/export` | `hasAuthority('PLATFORM_CUSTOMER_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/organisations/{tenantId}` | `hasAuthority('PLATFORM_CUSTOMER_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| POST `/api/v1/platform/organisations/{tenantId}/cancel` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| POST `/api/v1/platform/organisations/{tenantId}/close` | `hasAuthority('PLATFORM_CUSTOMER_MANAGE')` | SUPER_ADMIN, SUPPORT_MANAGER |
| GET `/api/v1/platform/organisations/{tenantId}/credit-notes` | `hasAuthority('PLATFORM_BILLING_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/organisations/{tenantId}/credit-notes/{id}/pdf` | `hasAuthority('PLATFORM_BILLING_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| POST `/api/v1/platform/organisations/{tenantId}/export` | `hasAuthority('PLATFORM_CUSTOMER_MANAGE')` | SUPER_ADMIN, SUPPORT_MANAGER |
| POST `/api/v1/platform/organisations/{tenantId}/extend` | `hasAnyAuthority('PLATFORM_BILLING_MANAGE', 'PLATFORM_CUSTOMER_MANAGE', 'PLATFORM_TRIAL_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN, SUPPORT_MANAGER |
| POST `/api/v1/platform/organisations/{tenantId}/gateway-orders/{orderId}/refund` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| GET `/api/v1/platform/organisations/{tenantId}/invoice-preview` | `hasAuthority('PLATFORM_INVOICE_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| POST `/api/v1/platform/organisations/{tenantId}/invoices` | `hasAuthority('PLATFORM_INVOICE_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| GET `/api/v1/platform/organisations/{tenantId}/invoices/{invoiceId}` | `hasAuthority('PLATFORM_BILLING_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| POST `/api/v1/platform/organisations/{tenantId}/invoices/{invoiceId}/credit-notes` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| GET `/api/v1/platform/organisations/{tenantId}/invoices/{invoiceId}/creditable` | `hasAuthority('PLATFORM_BILLING_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| POST `/api/v1/platform/organisations/{tenantId}/invoices/{invoiceId}/payments` | `hasAuthority('PLATFORM_INVOICE_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| GET `/api/v1/platform/organisations/{tenantId}/invoices/{invoiceId}/pdf` | `hasAuthority('PLATFORM_BILLING_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| POST `/api/v1/platform/organisations/{tenantId}/notifications/{notificationId}/retry-email` | `hasAuthority('PLATFORM_SUPPORT_WORK')` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| POST `/api/v1/platform/organisations/{tenantId}/reactivate` | `hasAuthority('PLATFORM_CUSTOMER_MANAGE')` | SUPER_ADMIN, SUPPORT_MANAGER |
| POST `/api/v1/platform/organisations/{tenantId}/refunds/{refundId}/refresh` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| POST `/api/v1/platform/organisations/{tenantId}/refunds/{refundId}/retry` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| POST `/api/v1/platform/organisations/{tenantId}/reopen` | `hasAuthority('PLATFORM_CUSTOMER_MANAGE')` | SUPER_ADMIN, SUPPORT_MANAGER |
| POST `/api/v1/platform/organisations/{tenantId}/resume` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| GET `/api/v1/platform/organisations/{tenantId}/support-access` | `hasAuthority('PLATFORM_SUPPORT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| POST `/api/v1/platform/organisations/{tenantId}/support-session` | `hasAuthority('PLATFORM_CUSTOMER_MANAGE')` | SUPER_ADMIN, SUPPORT_MANAGER |
| POST `/api/v1/platform/organisations/{tenantId}/suspend` | `hasAuthority('PLATFORM_CUSTOMER_MANAGE')` | SUPER_ADMIN, SUPPORT_MANAGER |
| POST `/api/v1/platform/organisations/{tenantId}/trial/end` | `hasAnyAuthority('PLATFORM_BILLING_MANAGE', 'PLATFORM_CUSTOMER_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN, SUPPORT_MANAGER |
| GET `/api/v1/platform/organisations/{tenantId}/usage/history` | `hasAuthority('PLATFORM_USAGE_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/payments` | `hasAuthority('PLATFORM_BILLING_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/plans` | `hasAuthority('PLATFORM_PLAN_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| POST `/api/v1/platform/plans` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| PUT `/api/v1/platform/plans/{id}` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| POST `/api/v1/platform/plans/{id}/active` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| POST `/api/v1/platform/plans/{id}/archive` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| POST `/api/v1/platform/plans/{id}/duplicate` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| GET `/api/v1/platform/plans/{id}/impact` | `hasAuthority('PLATFORM_PLAN_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/plans/{id}/versions` | `hasAuthority('PLATFORM_PLAN_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| POST `/api/v1/platform/reauthenticate` | `hasAuthority('PLATFORM_ADMIN')` | every operator |
| GET `/api/v1/platform/refund-limit` | `hasAuthority('PLATFORM_BILLING_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| PUT `/api/v1/platform/refund-limit` | `hasAuthority('PLATFORM_BILLING_MANAGE')` | SUPER_ADMIN, BILLING_ADMIN |
| GET `/api/v1/platform/settings` | `hasAuthority('PLATFORM_SYSTEM_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR |
| PUT `/api/v1/platform/settings` | `hasAuthority('PLATFORM_SETTINGS_MANAGE')` | SUPER_ADMIN |
| GET `/api/v1/platform/support/organisations/{tenantId}/errors` | `hasAuthority('PLATFORM_SUPPORT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| GET `/api/v1/platform/support/tickets` | `hasAuthority('PLATFORM_SUPPORT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| POST `/api/v1/platform/support/tickets` | `hasAuthority('PLATFORM_SUPPORT_WORK')` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| GET `/api/v1/platform/support/tickets/{id}/notes` | `hasAuthority('PLATFORM_SUPPORT_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| POST `/api/v1/platform/support/tickets/{id}/notes` | `hasAuthority('PLATFORM_SUPPORT_WORK')` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| PUT `/api/v1/platform/support/tickets/{id}/status` | `hasAuthority('PLATFORM_SUPPORT_WORK')` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| GET `/api/v1/platform/trials/summary` | `hasAuthority('PLATFORM_CUSTOMER_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/unapplied-payments` | `hasAuthority('PLATFORM_BILLING_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/usage` | `hasAuthority('PLATFORM_USAGE_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/usage/export` | `hasAuthority('PLATFORM_USAGE_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| GET `/api/v1/platform/usage/totals` | `hasAuthority('PLATFORM_ANALYTICS_VIEW')` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |

## Database functions

| Function | Who it lets in |
|---|---|
| `control_center.access_review_close(uuid)` | SUPER_ADMIN, SECURITY_MANAGER |
| `control_center.access_review_decide(uuid,text,text,text,text)` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER |
| `control_center.access_review_items_of(uuid)` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER |
| `control_center.access_review_list()` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER |
| `control_center.access_review_start(text,date)` | SUPER_ADMIN, SECURITY_MANAGER |
| `control_center.account_sign_out(uuid,text,text,text)` | SUPER_ADMIN, SECURITY_MANAGER |
| `control_center.analytics_export_erase_due()` | **anyone** |
| `control_center.analytics_export_file(uuid)` | every operator |
| `control_center.analytics_export_list()` | every operator |
| `control_center.analytics_export_record(uuid,text,date,date,text,integer,text,bytea)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SENIOR_DATA_SCIENTIST |
| `control_center.approval_create(uuid,text,text,uuid,uuid)` | SUPER_ADMIN, BILLING_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, RECRUITER, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST, DEPARTMENT_LEAD |
| `control_center.approval_decide(uuid,text,text)` | every operator |
| `control_center.approval_get(uuid)` | every operator |
| `control_center.approval_page(text,text,text,integer,integer)` | every operator |
| `control_center.approval_rule_list()` | every operator |
| `control_center.approval_rule_save(uuid,bigint,text,text,text,uuid,text,integer,boolean,boolean,text,text,text)` | SUPER_ADMIN |
| `control_center.approval_withdraw(uuid,text)` | every operator |
| `control_center.approver_permissions()` | SUPER_ADMIN |
| `control_center.attendance_check(text)` | every operator |
| `control_center.attendance_correct(uuid,date,timestamp with time zone,timestamp with time zone,text,text,text)` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| `control_center.attendance_month(uuid,date)` | every operator |
| `control_center.audit_export_erase_due()` | **anyone** |
| `control_center.audit_export_file(uuid)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `control_center.audit_export_list()` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `control_center.audit_export_record(jsonb,text,integer,text,bytea,text,text)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `control_center.audit_search(text,text,text,text,uuid,date,date,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `control_center.candidate_activity_of(uuid)` | **anyone** |
| `control_center.candidate_add(uuid,text,text,text,text,uuid,text)` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER, RECRUITER |
| `control_center.candidate_change(uuid,bigint,text,text,text,text)` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER, RECRUITER |
| `control_center.candidate_erase_due()` | **anyone** |
| `control_center.candidate_get(uuid)` | every operator |
| `control_center.candidate_make_employee(uuid,text,text,text,text)` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| `control_center.candidate_move(uuid,bigint,text,text)` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER, RECRUITER |
| `control_center.candidate_page(uuid,text,text,integer,integer)` | every operator |
| `control_center.candidate_resume_get(uuid)` | every operator |
| `control_center.candidate_resume_set(uuid,text,text,bigint,text,text)` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER, RECRUITER |
| `control_center.ceiling_review_decide(uuid,text,text,text,text)` | **anyone** |
| `control_center.ceiling_review_list()` | **anyone** |
| `control_center.customer_follow_up(uuid,uuid,text,bigint,text,text)` | SUPER_ADMIN, SUPPORT_MANAGER |
| `control_center.customer_follow_up_choices()` | SUPER_ADMIN, SUPPORT_MANAGER |
| `control_center.customer_health_assess()` | **anyone** |
| `control_center.customer_health_page(uuid,text,text,text,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| `control_center.dataset_access_close(uuid,bigint,text)` | every operator |
| `control_center.dataset_access_decide(uuid,bigint,text,text)` | every operator |
| `control_center.dataset_access_list()` | every operator |
| `control_center.dataset_access_request(text,uuid,text)` | SUPER_ADMIN, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST |
| `control_center.dataset_list()` | every operator |
| `control_center.dataset_readable(text)` | **anyone** |
| `control_center.dataset_roles()` | every operator |
| `control_center.dataset_rows(text,date,date)` | every operator |
| `control_center.department_list()` | SUPER_ADMIN, READ_ONLY_AUDITOR, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, RECRUITER, BUSINESS_ADMINISTRATOR, DEPARTMENT_LEAD |
| `control_center.department_save(uuid,bigint,text,text,text,uuid,boolean,text,text,text)` | SUPER_ADMIN, HR_MANAGER (empty arguments stop it first, so not decided here) |
| `control_center.discount_limit_list()` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| `control_center.discount_limit_save(uuid,bigint,numeric,text,text,text)` | SUPER_ADMIN |
| `control_center.employee_change(uuid,bigint,text,text,text,uuid,uuid,uuid,text,date,text,text,text)` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| `control_center.employee_create(text,text,text,uuid,uuid,uuid,text,date,text,text,text)` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR (empty arguments stop it first, so not decided here) |
| `control_center.employee_get(uuid)` | SUPER_ADMIN, READ_ONLY_AUDITOR, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, DEPARTMENT_LEAD |
| `control_center.employee_hand_over(uuid,text,uuid,text,text,text)` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| `control_center.employee_history_of(uuid)` | SUPER_ADMIN, READ_ONLY_AUDITOR, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, DEPARTMENT_LEAD |
| `control_center.employee_page(text,uuid,uuid,text,uuid,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, DEPARTMENT_LEAD |
| `control_center.employee_work_of(uuid)` | **anyone** |
| `control_center.escalate_due()` | **anyone** |
| `control_center.escalation_acknowledge(uuid)` | every operator |
| `control_center.escalation_page(text,boolean,integer,integer)` | every operator |
| `control_center.escalation_rule_list()` | SUPER_ADMIN |
| `control_center.escalation_rule_save(uuid,bigint,text,uuid,integer,integer,boolean,text,text,text)` | SUPER_ADMIN |
| `control_center.health_reason_label(text)` | **anyone** |
| `control_center.held_action_ask(text,uuid,uuid,numeric,jsonb,text,text,text,text)` | SUPER_ADMIN, BILLING_ADMIN (empty arguments stop it first, so not decided here) |
| `control_center.held_action_begin(uuid)` | SUPER_ADMIN, BILLING_ADMIN (empty arguments stop it first, so not decided here) |
| `control_center.held_action_claim(uuid)` | **anyone** |
| `control_center.held_action_finish(uuid,boolean,text)` | SUPER_ADMIN, BILLING_ADMIN |
| `control_center.held_action_list(uuid)` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| `control_center.held_action_made(uuid,text)` | SUPER_ADMIN, BILLING_ADMIN |
| `control_center.held_action_waiting(uuid)` | **anyone** |
| `control_center.held_actions_due(integer)` | **anyone** |
| `control_center.hierarchy()` | SUPER_ADMIN, READ_ONLY_AUDITOR, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, DEPARTMENT_LEAD |
| `control_center.hr_document_add(uuid,uuid,text,text,text,bigint,text,text)` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| `control_center.hr_document_get(uuid)` | every operator |
| `control_center.hr_document_remove(uuid,text,text,text)` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| `control_center.hr_documents_of(uuid)` | every operator |
| `control_center.hr_holiday_add(date,text,text,text,text)` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| `control_center.hr_holiday_list(integer)` | every operator |
| `control_center.hr_holiday_remove(date,text,text,text)` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| `control_center.hr_pay_save(uuid,bigint,text,numeric,text,text,text)` | SUPER_ADMIN, HR_MANAGER |
| `control_center.hr_record_get(uuid)` | every operator |
| `control_center.hr_record_save(uuid,bigint,date,text,text,text,text,text,text,text,text)` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| `control_center.hr_role_set(uuid,text,boolean,text,text,text)` | SUPER_ADMIN, HR_MANAGER |
| `control_center.hr_roles_of(uuid)` | SUPER_ADMIN, HR_MANAGER |
| `control_center.incident_activity_of(uuid)` | every operator |
| `control_center.incident_change(uuid,bigint,text,text,text,text)` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `control_center.incident_get(uuid)` | every operator |
| `control_center.incident_note(uuid,text)` | every operator |
| `control_center.incident_page(text,text,text,text,integer,integer)` | every operator |
| `control_center.incident_report(text,text,text,text,uuid,timestamp with time zone)` | every operator |
| `control_center.interview_cancel(uuid,bigint)` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER, RECRUITER |
| `control_center.interview_schedule(uuid,text,text,timestamp with time zone,integer,uuid[])` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER, RECRUITER |
| `control_center.interviews_of(uuid)` | **anyone** |
| `control_center.kb_care_set(uuid,bigint,uuid,integer)` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER |
| `control_center.kb_create(text,text,text,text,text)` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.kb_decide(uuid,bigint,text,text)` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER |
| `control_center.kb_discard(uuid,bigint)` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.kb_draft_save(uuid,bigint,text,text,text,text,text)` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.kb_for_ticket(uuid)` | **anyone** |
| `control_center.kb_get(uuid)` | **anyone** |
| `control_center.kb_help_get(uuid)` | **anyone** |
| `control_center.kb_help_page(text,text,integer,integer)` | **anyone** |
| `control_center.kb_link(uuid,uuid,boolean)` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.kb_page(text,text,text,text,integer,integer)` | **anyone** |
| `control_center.kb_retire(uuid,bigint,text)` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER |
| `control_center.kb_review_sweep()` | **anyone** |
| `control_center.kb_reviewed(uuid,bigint)` | every operator |
| `control_center.kb_submit(uuid,bigint)` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.kb_versions_of(uuid)` | **anyone** |
| `control_center.lead_change(uuid,bigint,text,text,text,text,text,text,text,uuid)` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| `control_center.lead_convert(uuid,bigint,text,numeric,date)` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| `control_center.lead_create(text,text,text,text,text,text,uuid,uuid)` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| `control_center.lead_get(uuid)` | **anyone** |
| `control_center.lead_page(text,text,text,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| `control_center.leave_adjust(uuid,text,integer,numeric,text,text,text)` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| `control_center.leave_balances(uuid,integer)` | every operator |
| `control_center.leave_cancel(uuid,bigint,text)` | every operator |
| `control_center.leave_create(text,date,date,boolean,text)` | every operator |
| `control_center.leave_decide(uuid,bigint,text,text)` | every operator |
| `control_center.leave_page(text,text,uuid,integer,integer)` | every operator |
| `control_center.leave_type_list()` | every operator |
| `control_center.leave_type_save(text,bigint,text,numeric,boolean,boolean,text,text,text)` | SUPER_ADMIN, HR_MANAGER, SENIOR_HR |
| `control_center.my_interviews(boolean)` | every operator |
| `control_center.my_permissions()` | **anyone** |
| `control_center.notification_email_result(uuid,text)` | **anyone** (empty arguments stop it first, so not decided here) |
| `control_center.notification_emails_due(integer)` | **anyone** |
| `control_center.notification_page(boolean,integer,integer)` | every operator |
| `control_center.notification_preference_set(text,boolean)` | every operator |
| `control_center.notification_preferences()` | every operator |
| `control_center.notification_read(uuid)` | every operator |
| `control_center.notification_unread()` | every operator |
| `control_center.offer_make(uuid,numeric,date)` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER |
| `control_center.offer_settle(uuid,bigint,text,text)` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER |
| `control_center.offers_of(uuid)` | **anyone** |
| `control_center.opening_cancel(uuid,bigint,text)` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER |
| `control_center.opening_get(uuid)` | every operator |
| `control_center.opening_page(text,text,integer,integer)` | every operator |
| `control_center.opening_raise(text,text,uuid,uuid,integer,numeric,numeric)` | SUPER_ADMIN, HR_MANAGER, RECRUITING_MANAGER |
| `control_center.opportunity_change(uuid,bigint,text,numeric,date,uuid,text,text)` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| `control_center.opportunity_create(text,text,uuid,numeric,date,uuid)` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| `control_center.opportunity_get(uuid)` | **anyone** |
| `control_center.opportunity_page(text,text,text,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| `control_center.organisation_close(uuid,text,text,text)` | **anyone** |
| `control_center.organisation_erase(uuid)` | **anyone** |
| `control_center.organisation_erase_due()` | **anyone** |
| `control_center.organisation_export_profile(uuid)` | SUPER_ADMIN (empty arguments stop it first, so not decided here) |
| `control_center.organisation_export_record(uuid,text,text,text)` | **anyone** |
| `control_center.organisation_export_rows(uuid,text)` | SUPER_ADMIN (empty arguments stop it first, so not decided here) |
| `control_center.organisation_export_tables()` | **anyone** |
| `control_center.organisation_files(uuid)` | SUPER_ADMIN (empty arguments stop it first, so not decided here) |
| `control_center.organisation_reopen(uuid,text,text,text)` | **anyone** |
| `control_center.overview()` | every operator |
| `control_center.performance_measure_list()` | **anyone** |
| `control_center.performance_record_due()` | **anyone** |
| `control_center.performance_scorecard(uuid,uuid,integer)` | **anyone** |
| `control_center.performance_target_save(uuid,text,text,numeric,date,text,text,text)` | SUPER_ADMIN, BUSINESS_ADMINISTRATOR |
| `control_center.performance_targets_of(uuid)` | **anyone** |
| `control_center.performance_units()` | **anyone** |
| `control_center.permission_list()` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER |
| `control_center.pipeline_board(text,text,uuid,integer)` | every operator |
| `control_center.pipeline_place(text,uuid,bigint,text,uuid)` | **anyone** |
| `control_center.pipeline_record(text,uuid)` | every operator |
| `control_center.pipeline_stage_delete(uuid,bigint,text,text,text)` | **anyone** |
| `control_center.pipeline_stage_list(text)` | every operator |
| `control_center.pipeline_stage_save(uuid,bigint,text,text,text,integer,boolean,text,text,text)` | **anyone** (empty arguments stop it first, so not decided here) |
| `control_center.privileged_role_list()` | **anyone** |
| `control_center.privileged_roles_due()` | **anyone** |
| `control_center.promotion_check(text,uuid,text)` | **anyone** |
| `control_center.promotion_create(text,text,numeric,date,date,integer,uuid[],text[])` | SUPER_ADMIN, SALES_MANAGER |
| `control_center.promotion_decide(uuid,bigint,text,text)` | SUPER_ADMIN, BILLING_ADMIN |
| `control_center.promotion_get(uuid)` | **anyone** |
| `control_center.promotion_page(text,text,integer,integer)` | **anyone** |
| `control_center.promotion_redeem(text,uuid,uuid)` | **anyone** |
| `control_center.promotion_redemptions_of(uuid)` | **anyone** |
| `control_center.promotion_save(uuid,bigint,text,text,numeric,date,date,integer,uuid[],text[])` | SUPER_ADMIN, SALES_MANAGER |
| `control_center.promotion_state(uuid,bigint,text,text)` | every operator |
| `control_center.promotion_submit(uuid,bigint)` | SUPER_ADMIN, SALES_MANAGER |
| `control_center.proposal_approvals_of(uuid)` | **anyone** |
| `control_center.proposal_save(uuid,bigint,uuid,text,text,numeric,numeric,date,text)` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| `control_center.proposal_status(uuid,bigint,text)` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| `control_center.proposal_submit(uuid,bigint)` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| `control_center.proposals_of(uuid)` | **anyone** |
| `control_center.recruitment_people()` | **anyone** |
| `control_center.recruitment_settings_get()` | **anyone** |
| `control_center.recruitment_settings_save(bigint,integer,text,text,text)` | SUPER_ADMIN, HR_MANAGER |
| `control_center.refund_limit()` | **anyone** |
| `control_center.refund_limit_get()` | **anyone** |
| `control_center.refund_limit_set(bigint,numeric,text,text,text)` | **anyone** |
| `control_center.report_create(text,text,text,jsonb,boolean)` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| `control_center.report_delete(uuid,bigint)` | every operator |
| `control_center.report_list()` | every operator |
| `control_center.report_save(uuid,bigint,text,text,jsonb,boolean)` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| `control_center.report_schedule_delete(uuid,bigint)` | every operator |
| `control_center.report_schedule_list()` | every operator |
| `control_center.report_schedule_pause(uuid,bigint,text)` | **anyone** |
| `control_center.report_schedule_ran(uuid,bigint,uuid)` | every operator |
| `control_center.report_schedule_save(uuid,bigint,text,integer,text)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SENIOR_DATA_SCIENTIST |
| `control_center.report_schedules_due(integer)` | **anyone** |
| `control_center.risk_exception_ask(uuid,date,text)` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `control_center.role_change(uuid,bigint,text,text,boolean,text[],text,text,text)` | SUPER_ADMIN |
| `control_center.role_create(text,text,text,text[],text,text,text)` | SUPER_ADMIN (empty arguments stop it first, so not decided here) |
| `control_center.role_list()` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER |
| `control_center.role_privilege_set(uuid,bigint,boolean,text,text,text)` | **anyone** |
| `control_center.role_renew(uuid,text,text,text)` | **anyone** |
| `control_center.roles_of(uuid)` | SUPER_ADMIN |
| `control_center.sales_activities_of(text,uuid)` | **anyone** |
| `control_center.sales_activity_add(text,uuid,text,text,timestamp with time zone)` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| `control_center.sales_people()` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| `control_center.sales_pipeline(text)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| `control_center.sales_plans()` | SUPER_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE |
| `control_center.sales_reassign(text,uuid,uuid)` | SUPER_ADMIN, SALES_MANAGER |
| `control_center.sales_stage_weight_list()` | every operator |
| `control_center.sales_stage_weight_save(text,bigint,numeric,text,text,text)` | SUPER_ADMIN, SALES_MANAGER |
| `control_center.scorecard_submit(uuid,integer,text,text)` | every operator |
| `control_center.security_assign(text,uuid,uuid)` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `control_center.security_people()` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `control_center.segment_create(text,text,text,jsonb,boolean)` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| `control_center.segment_delete(uuid,bigint)` | every operator |
| `control_center.segment_list()` | every operator |
| `control_center.segment_save(uuid,bigint,text,text,jsonb,boolean)` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| `control_center.sign_in_account(uuid)` | **anyone** |
| `control_center.sign_in_alert_decide(uuid,bigint,text,text)` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `control_center.sign_in_alert_escalate(uuid,bigint,text,text)` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `control_center.sign_in_alert_get(uuid)` | **anyone** |
| `control_center.sign_in_alert_page(text,integer,integer)` | **anyone** |
| `control_center.sign_in_erase_due()` | **anyone** |
| `control_center.sign_in_page(uuid,text,text,text,integer,integer)` | **anyone** |
| `control_center.sign_in_settings_get()` | **anyone** |
| `control_center.sign_in_settings_save(bigint,integer,integer,integer,text,text,text)` | SUPER_ADMIN, SECURITY_MANAGER |
| `control_center.sla_breaches_due()` | **anyone** |
| `control_center.sla_policy_list()` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.sla_policy_save(text,bigint,integer,integer,integer,integer,integer,text,text,text)` | SUPER_ADMIN, SUPPORT_MANAGER |
| `control_center.support_assignees()` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.support_categories()` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.support_holiday_add(date,text,text,text,text)` | SUPER_ADMIN, SUPPORT_MANAGER (empty arguments stop it first, so not decided here) |
| `control_center.support_holiday_list()` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.support_holiday_remove(date,text,text,text)` | SUPER_ADMIN, SUPPORT_MANAGER |
| `control_center.support_hours_list()` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.support_hours_save(jsonb,text,text,text)` | SUPER_ADMIN, SUPPORT_MANAGER (empty arguments stop it first, so not decided here) |
| `control_center.support_ticket_activity(uuid)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.support_ticket_assign(uuid,uuid)` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.support_ticket_get(uuid)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.support_ticket_page(text,text,text,text,text,boolean,uuid,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.support_ticket_rating(uuid)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.support_ticket_triage(uuid,bigint,text,text,text)` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `control_center.task_activity_of(uuid)` | **anyone** |
| `control_center.task_assign(uuid,bigint,uuid[])` | **anyone** |
| `control_center.task_board(uuid,text,uuid,text,integer)` | every operator |
| `control_center.task_change(uuid,bigint,text,text,text,uuid,uuid,date)` | **anyone** |
| `control_center.task_comment(uuid,text)` | **anyone** |
| `control_center.task_comments_of(uuid)` | **anyone** |
| `control_center.task_create(text,text,uuid,text,uuid,uuid,date,uuid[])` | SUPER_ADMIN, BILLING_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, RECRUITER, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST, DEPARTMENT_LEAD (empty arguments stop it first, so not decided here) |
| `control_center.task_escalations_of(uuid)` | **anyone** |
| `control_center.task_file_add(uuid,uuid,text,text,bigint,text,text)` | **anyone** |
| `control_center.task_file_get(uuid)` | **anyone** |
| `control_center.task_file_remove(uuid)` | **anyone** |
| `control_center.task_files_of(uuid)` | **anyone** |
| `control_center.task_get(uuid)` | **anyone** |
| `control_center.task_move(uuid,bigint,uuid,text)` | **anyone** |
| `control_center.task_page(text,text,text,uuid,uuid,integer,integer)` | every operator |
| `control_center.task_people(text)` | every operator |
| `control_center.task_places()` | every operator |
| `control_center.team_list()` | SUPER_ADMIN, READ_ONLY_AUDITOR, HR_MANAGER, SENIOR_HR, RECRUITING_MANAGER, RECRUITER, BUSINESS_ADMINISTRATOR, DEPARTMENT_LEAD |
| `control_center.team_save(uuid,bigint,uuid,text,text,uuid,boolean,text,text,text)` | SUPER_ADMIN, HR_MANAGER |
| `control_center.vulnerability_activity_of(uuid)` | **anyone** |
| `control_center.vulnerability_change(uuid,bigint,text,numeric,text,text)` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `control_center.vulnerability_get(uuid)` | **anyone** |
| `control_center.vulnerability_page(text,text,text,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `control_center.vulnerability_policy_list()` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `control_center.vulnerability_policy_save(text,bigint,integer,text,text,text)` | SUPER_ADMIN, SECURITY_MANAGER |
| `control_center.vulnerability_record(text,text,text,numeric,text,text,date)` | SUPER_ADMIN, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `control_center.vulnerability_sweep()` | **anyone** |
| `control_center.workflow_list()` | every operator |
| `control_center.workflow_permissions()` | SUPER_ADMIN |
| `control_center.workflow_save(uuid,bigint,text,text,text,uuid,boolean,jsonb,text,text,text)` | SUPER_ADMIN |
| `platform_account_second_factor_reset(text)` | SUPER_ADMIN, SECURITY_MANAGER |
| `platform_analytics(timestamp with time zone,timestamp with time zone,text)` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| `platform_announcement_list()` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `platform_announcement_save(uuid,text,text,text,text,date,date,boolean,boolean,bigint)` | SUPER_ADMIN, SUPPORT_MANAGER (empty arguments stop it first, so not decided here) |
| `platform_audit_page(text,text,text,timestamp with time zone,timestamp with time zone,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `platform_dashboard(timestamp with time zone,timestamp with time zone,text)` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
| `platform_email_page(text,text,boolean,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `platform_feature_counts()` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| `platform_feature_organisations(text,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| `platform_gst_credit_notes(date,date)` | every operator |
| `platform_gst_invoices(date,date)` | every operator |
| `platform_invitation_accept(text)` | **anyone** |
| `platform_invitation_by_hash(text)` | **anyone** |
| `platform_invitation_renew(uuid,text)` | SUPER_ADMIN |
| `platform_invitation_revoke(uuid)` | SUPER_ADMIN |
| `platform_invite(uuid,text,text,text,text)` | SUPER_ADMIN |
| `platform_invoice_page(text,text,boolean,date,date,numeric,numeric,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| `platform_mark_reauthenticated(integer)` | every operator |
| `platform_notification_page(text,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| `platform_open_invitations()` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `platform_operator_add(text,text,text)` | SUPER_ADMIN |
| `platform_operator_change(uuid,text[],text[],boolean)` | SUPER_ADMIN |
| `platform_operator_page(text,text,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SECURITY_MANAGER, SENIOR_SECURITY_ENGINEER, SECURITY_ENGINEER |
| `platform_organisation_page(text,text,text,boolean,timestamp with time zone,timestamp with time zone,text,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| `platform_payment_page(text,text,date,date,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| `platform_recently_reauthenticated()` | **anyone** |
| `platform_reference_used_elsewhere(text,uuid)` | SUPER_ADMIN, BILLING_ADMIN |
| `platform_second_factor_reset(uuid)` | SUPER_ADMIN, SECURITY_MANAGER |
| `platform_settings_save(integer,integer,boolean,boolean,text,bigint)` | SUPER_ADMIN |
| `platform_staff_tenant()` | **anyone** |
| `platform_state(text,timestamp with time zone,integer,timestamp with time zone)` | **anyone** |
| `platform_subscriber_count(uuid)` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| `platform_support_errors(uuid)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `platform_support_note(uuid,text,boolean)` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `platform_support_notes(uuid)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `platform_support_open(uuid,text,text)` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `platform_support_status(uuid,text,bigint)` | SUPER_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `platform_support_ticket_contact(uuid)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `platform_support_tickets(uuid,text,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER |
| `platform_tenant_ids()` | **anyone** |
| `platform_trial_summary(text)` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| `platform_unapplied_payments()` | SUPER_ADMIN, READ_ONLY_AUDITOR, BILLING_ADMIN, BUSINESS_ADMINISTRATOR |
| `platform_usage_history(uuid,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| `platform_usage_page(text,text,integer,integer)` | SUPER_ADMIN, READ_ONLY_AUDITOR, SUPPORT_MANAGER, SENIOR_SUPPORT_ENGINEER, SUPPORT_ENGINEER, SALES_MANAGER, SENIOR_SALES_EXECUTIVE, BUSINESS_ADMINISTRATOR |
| `platform_usage_totals()` | SUPER_ADMIN, READ_ONLY_AUDITOR, BUSINESS_ADMINISTRATOR, SENIOR_DATA_SCIENTIST, DATA_SCIENTIST |
