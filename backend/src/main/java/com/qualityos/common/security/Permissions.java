package com.qualityos.common.security;

import java.util.Map;
import java.util.Set;

/** Permission codes seeded by migration, as constants for {@code @PreAuthorize}. */
public final class Permissions {

    public static final String TENANT_MANAGE = "TENANT_MANAGE";
    public static final String USER_MANAGE = "USER_MANAGE";
    public static final String ROLE_MANAGE = "ROLE_MANAGE";
    public static final String AUDIT_LOG_VIEW = "AUDIT_LOG_VIEW";
    public static final String SUPPLIER_VIEW = "SUPPLIER_VIEW";
    public static final String SUPPLIER_UPDATE = "SUPPLIER_UPDATE";
    public static final String PRODUCT_VIEW = "PRODUCT_VIEW";
    public static final String PRODUCT_MANAGE = "PRODUCT_MANAGE";
    public static final String PURCHASE_VIEW = "PURCHASE_VIEW";
    public static final String RECEIPT_MANAGE = "RECEIPT_MANAGE";
    public static final String INSPECTION_VIEW = "INSPECTION_VIEW";
    public static final String INSPECTION_APPROVE = "INSPECTION_APPROVE";
    public static final String DISPOSITION_RECORD = "DISPOSITION_RECORD";
    public static final String NCR_VIEW = "NCR_VIEW";
    public static final String NCR_CREATE = "NCR_CREATE";
    public static final String NCR_ASSIGN = "NCR_ASSIGN";
    public static final String NCR_CLOSE = "NCR_CLOSE";
    public static final String CAPA_VIEW = "CAPA_VIEW";
    public static final String CAPA_MANAGE = "CAPA_MANAGE";
    public static final String CAPA_APPROVE = "CAPA_APPROVE";
    public static final String TRACEABILITY_VIEW = "TRACEABILITY_VIEW";
    public static final String TRACEABILITY_MANAGE = "TRACEABILITY_MANAGE";
    public static final String RECALL_VIEW = "RECALL_VIEW";
    public static final String RECALL_MANAGE = "RECALL_MANAGE";
    public static final String RECALL_CLOSE = "RECALL_CLOSE";
    public static final String REPORT_VIEW = "REPORT_VIEW";
    public static final String SUBSCRIPTION_MANAGE = "SUBSCRIPTION_MANAGE";
    /**
     * Not a role permission: held by those listed in platform_admins, whichever organisation they sign in to. The other
     * PLATFORM_ and CC_ permissions come from the roles in the control_center schema.
     */
    public static final String PLATFORM_ADMIN = "PLATFORM_ADMIN";
    public static final String PLATFORM_BILLING_MANAGE = "PLATFORM_BILLING_MANAGE";
    public static final String PLATFORM_CUSTOMER_MANAGE = "PLATFORM_CUSTOMER_MANAGE";
    public static final String PLATFORM_OPERATOR_MANAGE = "PLATFORM_OPERATOR_MANAGE";
    public static final String PLATFORM_AUDIT_VIEW = "PLATFORM_AUDIT_VIEW";
    public static final String PLATFORM_SETTINGS_MANAGE = "PLATFORM_SETTINGS_MANAGE";
    public static final String PLATFORM_CUSTOMER_VIEW = "PLATFORM_CUSTOMER_VIEW";
    public static final String PLATFORM_PLAN_VIEW = "PLATFORM_PLAN_VIEW";
    public static final String PLATFORM_BILLING_VIEW = "PLATFORM_BILLING_VIEW";
    public static final String PLATFORM_USAGE_VIEW = "PLATFORM_USAGE_VIEW";
    public static final String PLATFORM_ANALYTICS_VIEW = "PLATFORM_ANALYTICS_VIEW";
    public static final String PLATFORM_SUPPORT_VIEW = "PLATFORM_SUPPORT_VIEW";
    public static final String PLATFORM_SYSTEM_VIEW = "PLATFORM_SYSTEM_VIEW";
    public static final String PLATFORM_SECOND_FACTOR_RESET = "PLATFORM_SECOND_FACTOR_RESET";
    /** Tickets and emails: what everyone in Support does. Changing a customer's account is PLATFORM_CUSTOMER_MANAGE. */
    public static final String PLATFORM_SUPPORT_WORK = "PLATFORM_SUPPORT_WORK";
    /** Invoices and payments: what everyone in Finance does. The rest of billing is PLATFORM_BILLING_MANAGE. */
    public static final String PLATFORM_INVOICE_MANAGE = "PLATFORM_INVOICE_MANAGE";
    public static final String PLATFORM_TRIAL_MANAGE = "PLATFORM_TRIAL_MANAGE";
    public static final String PLATFORM_ANALYTICS_EXPORT = "PLATFORM_ANALYTICS_EXPORT";
    public static final String CC_ROLE_VIEW = "CC_ROLE_VIEW";
    public static final String CC_ROLE_MANAGE = "CC_ROLE_MANAGE";
    public static final String CC_ORG_VIEW = "CC_ORG_VIEW";
    public static final String CC_ORG_MANAGE = "CC_ORG_MANAGE";
    public static final String CC_EMPLOYEE_VIEW = "CC_EMPLOYEE_VIEW";
    public static final String CC_EMPLOYEE_MANAGE = "CC_EMPLOYEE_MANAGE";
    public static final String CC_TASK_CREATE = "CC_TASK_CREATE";
    public static final String CC_TASK_VIEW = "CC_TASK_VIEW";
    public static final String CC_TASK_MANAGE = "CC_TASK_MANAGE";
    public static final String CC_WORKFLOW_MANAGE = "CC_WORKFLOW_MANAGE";
    public static final String CC_APPROVAL_REQUEST = "CC_APPROVAL_REQUEST";
    public static final String CC_APPROVE = "CC_APPROVE";
    public static final String CC_APPROVAL_VIEW = "CC_APPROVAL_VIEW";
    public static final String CC_DECISION_RULE_MANAGE = "CC_DECISION_RULE_MANAGE";
    public static final String CC_TICKET_ASSIGN = "CC_TICKET_ASSIGN";
    public static final String CC_SLA_MANAGE = "CC_SLA_MANAGE";
    public static final String CC_KB_PUBLISH = "CC_KB_PUBLISH";
    public static final String CC_PROMOTION_MANAGE = "CC_PROMOTION_MANAGE";
    public static final String CC_HR_RECORD_VIEW = "CC_HR_RECORD_VIEW";
    public static final String CC_HR_RECORD_MANAGE = "CC_HR_RECORD_MANAGE";
    public static final String CC_HR_PAY_MANAGE = "CC_HR_PAY_MANAGE";
    public static final String CC_LEAVE_MANAGE = "CC_LEAVE_MANAGE";
    public static final String CC_ATTENDANCE_MANAGE = "CC_ATTENDANCE_MANAGE";
    public static final String CC_HR_ROLE_ASSIGN = "CC_HR_ROLE_ASSIGN";
    public static final String CC_RECRUIT_WORK = "CC_RECRUIT_WORK";
    public static final String CC_RECRUIT_MANAGE = "CC_RECRUIT_MANAGE";
    public static final String CC_HIRING_APPROVE = "CC_HIRING_APPROVE";
    public static final String CC_RECRUIT_SETTINGS = "CC_RECRUIT_SETTINGS";
    public static final String CC_SECURITY_VIEW = "CC_SECURITY_VIEW";
    public static final String CC_SECURITY_WORK = "CC_SECURITY_WORK";
    public static final String CC_SECURITY_MANAGE = "CC_SECURITY_MANAGE";
    public static final String CC_SECURITY_POLICY_MANAGE = "CC_SECURITY_POLICY_MANAGE";
    public static final String CC_RISK_ACCEPT = "CC_RISK_ACCEPT";
    public static final String CC_ACCESS_REVIEW = "CC_ACCESS_REVIEW";
    public static final String CC_ACCESS_REVIEW_MANAGE = "CC_ACCESS_REVIEW_MANAGE";
    public static final String CC_ACCOUNT_SIGN_OUT = "CC_ACCOUNT_SIGN_OUT";
    public static final String CC_SALES_WORK = "CC_SALES_WORK";
    public static final String CC_SALES_VIEW_ALL = "CC_SALES_VIEW_ALL";
    public static final String CC_SALES_MANAGE = "CC_SALES_MANAGE";
    public static final String CC_DISCOUNT_APPROVE = "CC_DISCOUNT_APPROVE";
    public static final String CC_DATASET_REQUEST = "CC_DATASET_REQUEST";

    /**
     * Never held in a support session, even one the organisation lets make changes: who has access, billing, costs,
     * and every approval, closure and sign-off. Those are the organisation's own people's decisions.
     */
    private static final Set<String> NEVER_BY_SUPPORT = Set.of(TENANT_MANAGE, USER_MANAGE, ROLE_MANAGE,
            SUBSCRIPTION_MANAGE, "PRODUCTION_COST_VIEW", DISPOSITION_RECORD, "TEMPLATE_PUBLISH");

    /** Whether a support session that may make changes holds this permission. A new approval is left out by its name. */
    public static boolean supportMayHold(String code) {
        return !NEVER_BY_SUPPORT.contains(code) && !code.endsWith("_APPROVE") && !code.endsWith("_CLOSE")
                && !code.startsWith("PLATFORM_") && !code.startsWith("CC_");
    }

    public static final String CALIBRATION_MANAGE = "CALIBRATION_MANAGE";
    public static final String CALIBRATION_VIEW = "CALIBRATION_VIEW";
    public static final String AUDIT_VIEW = "AUDIT_VIEW";
    public static final String AUDIT_MANAGE = "AUDIT_MANAGE";
    public static final String AUDIT_CLOSE = "AUDIT_CLOSE";
    public static final String MATERIAL_CORRECTION_REQUEST = "MATERIAL_CORRECTION_REQUEST";
    public static final String MATERIAL_CORRECTION_APPROVE = "MATERIAL_CORRECTION_APPROVE";
    public static final String SUPPLIER_APPROVE = "SUPPLIER_APPROVE";
    public static final String INSPECTION_CREATE = "INSPECTION_CREATE";
    public static final String INSPECTION_EXECUTE = "INSPECTION_EXECUTE";
    public static final String MANUFACTURING_VIEW = "MANUFACTURING_VIEW";
    public static final String MANUFACTURING_MANAGE = "MANUFACTURING_MANAGE";
    public static final String WORK_ORDER_MANAGE = "WORK_ORDER_MANAGE";
    public static final String WORK_ORDER_APPROVE = "WORK_ORDER_APPROVE";
    public static final String WORK_ORDER_VIEW = "WORK_ORDER_VIEW";
    public static final String WORK_ORDER_COMPLETE = "WORK_ORDER_COMPLETE";
    public static final String DOWNTIME_MANAGE = "DOWNTIME_MANAGE";
    public static final String PRODUCTION_COST_VIEW = "PRODUCTION_COST_VIEW";
    public static final String PRODUCTION_ANALYTICS_VIEW = "PRODUCTION_ANALYTICS_VIEW";
    public static final String PRODUCTION_EXECUTE = "PRODUCTION_EXECUTE";
    public static final String PRODUCTION_SUPERVISE = "PRODUCTION_SUPERVISE";
    public static final String QUALITY_CHECKPOINT_MANAGE = "QUALITY_CHECKPOINT_MANAGE";
    public static final String REWORK_MANAGE = "REWORK_MANAGE";
    public static final String REWORK_APPROVE = "REWORK_APPROVE";
    public static final String BOM_APPROVE = "BOM_APPROVE";
    public static final String RECIPE_APPROVE = "RECIPE_APPROVE";
    public static final String ROUTING_APPROVE = "ROUTING_APPROVE";
    public static final String PRODUCTION_PLAN_MANAGE = "PRODUCTION_PLAN_MANAGE";

    private Permissions() {
    }

    /** Expressions for {@code @PreAuthorize}. */
    public static final class Require {

        public static final String FACILITY_VIEW = "hasAuthority('FACILITY_VIEW')";
        public static final String FACILITY_MANAGE = "hasAuthority('FACILITY_MANAGE')";
        public static final String SUPPLIER_VIEW = "hasAuthority('SUPPLIER_VIEW')";
        public static final String SUPPLIER_CREATE = "hasAuthority('SUPPLIER_CREATE')";
        public static final String SUPPLIER_UPDATE = "hasAuthority('SUPPLIER_UPDATE')";
        public static final String SUPPLIER_APPROVE = "hasAuthority('SUPPLIER_APPROVE')";
        public static final String PRODUCT_VIEW = "hasAuthority('PRODUCT_VIEW')";
        public static final String PRODUCT_MANAGE = "hasAuthority('PRODUCT_MANAGE')";
        public static final String PURCHASE_VIEW = "hasAuthority('PURCHASE_VIEW')";
        public static final String PURCHASE_MANAGE = "hasAuthority('PURCHASE_MANAGE')";
        public static final String RECEIPT_MANAGE = "hasAuthority('RECEIPT_MANAGE')";
        public static final String TEMPLATE_VIEW = "hasAuthority('TEMPLATE_VIEW')";
        public static final String TEMPLATE_MANAGE = "hasAuthority('TEMPLATE_MANAGE')";
        public static final String TEMPLATE_PUBLISH = "hasAuthority('TEMPLATE_PUBLISH')";
        public static final String INSPECTION_VIEW = "hasAuthority('INSPECTION_VIEW')";
        public static final String INSPECTION_CREATE = "hasAuthority('INSPECTION_CREATE')";
        public static final String INSPECTION_EXECUTE = "hasAuthority('INSPECTION_EXECUTE')";
        public static final String INSPECTION_APPROVE = "hasAuthority('INSPECTION_APPROVE')";
        public static final String DISPOSITION_RECORD = "hasAuthority('DISPOSITION_RECORD')";
        public static final String NCR_VIEW = "hasAuthority('NCR_VIEW')";
        public static final String NCR_CREATE = "hasAuthority('NCR_CREATE')";
        public static final String NCR_ASSIGN = "hasAuthority('NCR_ASSIGN')";
        public static final String NCR_CLOSE = "hasAuthority('NCR_CLOSE')";
        public static final String CAPA_VIEW = "hasAuthority('CAPA_VIEW')";
        public static final String CAPA_MANAGE = "hasAuthority('CAPA_MANAGE')";
        public static final String CAPA_APPROVE = "hasAuthority('CAPA_APPROVE')";
        public static final String TRACEABILITY_VIEW = "hasAuthority('TRACEABILITY_VIEW')";
        public static final String TRACEABILITY_MANAGE = "hasAuthority('TRACEABILITY_MANAGE')";
        public static final String RECALL_VIEW = "hasAuthority('RECALL_VIEW')";
        public static final String RECALL_MANAGE = "hasAuthority('RECALL_MANAGE')";
        public static final String RECALL_CLOSE = "hasAuthority('RECALL_CLOSE')";
        public static final String REPORT_VIEW = "hasAuthority('REPORT_VIEW')";
        public static final String SUBSCRIPTION_MANAGE = "hasAuthority('SUBSCRIPTION_MANAGE')";
        public static final String PLATFORM_SUPPORT_WORK = "hasAuthority('PLATFORM_SUPPORT_WORK')";
        public static final String PLATFORM_INVOICE_MANAGE = "hasAuthority('PLATFORM_INVOICE_MANAGE')";
        public static final String PLATFORM_ANALYTICS_EXPORT = "hasAuthority('PLATFORM_ANALYTICS_EXPORT')";
        public static final String CC_ROLE_VIEW = "hasAuthority('CC_ROLE_VIEW')";
        public static final String CC_ROLE_LIST = "hasAnyAuthority('CC_ROLE_VIEW', 'PLATFORM_OPERATOR_MANAGE')";
        public static final String CC_ROLE_MANAGE = "hasAuthority('CC_ROLE_MANAGE')";
        public static final String CC_ORG_LIST =
                "hasAnyAuthority('CC_ORG_VIEW', 'CC_ORG_MANAGE', 'CC_EMPLOYEE_VIEW', 'CC_EMPLOYEE_MANAGE')";
        public static final String CC_ORG_MANAGE = "hasAuthority('CC_ORG_MANAGE')";
        public static final String CC_EMPLOYEE_LIST = "hasAnyAuthority('CC_EMPLOYEE_VIEW', 'CC_EMPLOYEE_MANAGE')";
        public static final String CC_EMPLOYEE_MANAGE = "hasAuthority('CC_EMPLOYEE_MANAGE')";
        public static final String CC_TASK_CREATE = "hasAuthority('CC_TASK_CREATE')";
        /** Choosing who has a task: whoever starts tasks or manages them. */
        public static final String CC_TASK_PEOPLE = "hasAnyAuthority('CC_TASK_CREATE', 'CC_TASK_MANAGE')";
        /** Where a task, a workflow, an approval request or a rule can be placed. */
        public static final String CC_TASK_PLACES = "hasAnyAuthority('CC_TASK_CREATE', 'CC_TASK_MANAGE', 'CC_WORKFLOW_MANAGE', "
                + "'CC_APPROVAL_REQUEST', 'CC_DECISION_RULE_MANAGE')";
        public static final String CC_WORKFLOW_MANAGE = "hasAuthority('CC_WORKFLOW_MANAGE')";
        /** Whoever manages the sales or the recruitment pipeline's stages; which one is checked by the pipeline. */
        public static final String CC_PIPELINE_STAGES = "hasAnyAuthority('CC_SALES_MANAGE', 'CC_RECRUIT_SETTINGS')";
        /** Whoever works deals or candidates; which one is checked by the pipeline. */
        public static final String CC_PIPELINE_WORK = "hasAnyAuthority('CC_SALES_WORK', 'CC_RECRUIT_WORK')";
        public static final String CC_PERFORMANCE_MANAGE = "hasAuthority('CC_PERFORMANCE_MANAGE')";
        public static final String CC_APPROVAL_REQUEST = "hasAuthority('CC_APPROVAL_REQUEST')";
        public static final String CC_DECISION_RULE_MANAGE = "hasAuthority('CC_DECISION_RULE_MANAGE')";
        public static final String CC_SLA_MANAGE = "hasAuthority('CC_SLA_MANAGE')";
        public static final String CC_TICKET_ASSIGN = "hasAuthority('CC_TICKET_ASSIGN')";
        public static final String CC_KB_PUBLISH = "hasAuthority('CC_KB_PUBLISH')";
        public static final String CC_PROMOTION_MANAGE = "hasAuthority('CC_PROMOTION_MANAGE')";
        /** Whoever writes promotion codes, billing, and whoever reads all of sales. */
        public static final String CC_PROMOTION_READ = "hasAnyAuthority('CC_PROMOTION_MANAGE', 'PLATFORM_BILLING_VIEW', "
                + "'PLATFORM_BILLING_MANAGE', 'CC_SALES_VIEW_ALL')";
        public static final String CC_PROMOTION_STATE = "hasAnyAuthority('CC_PROMOTION_MANAGE', 'PLATFORM_BILLING_MANAGE')";
        /** Everyone in support reads the knowledge base, customer articles and internal ones. */
        public static final String CC_KB_READ =
                "hasAnyAuthority('PLATFORM_SUPPORT_VIEW', 'PLATFORM_SUPPORT_WORK', 'CC_KB_PUBLISH')";
        public static final String CC_SALES_WORK = "hasAuthority('CC_SALES_WORK')";
        public static final String CC_SALES_READ = "hasAnyAuthority('CC_SALES_WORK', 'CC_SALES_VIEW_ALL')";
        public static final String CC_SALES_MANAGE = "hasAuthority('CC_SALES_MANAGE')";
        public static final String CC_DISCOUNT_APPROVE = "hasAuthority('CC_DISCOUNT_APPROVE')";
        /** Records are read through the database, which also lets each person read their own. */
        public static final String CC_HR_RECORD_READ = "hasAnyAuthority('CC_HR_RECORD_VIEW', 'CC_HR_RECORD_MANAGE')";
        public static final String CC_HR_RECORD_MANAGE = "hasAuthority('CC_HR_RECORD_MANAGE')";
        public static final String CC_HR_PAY_MANAGE = "hasAuthority('CC_HR_PAY_MANAGE')";
        public static final String CC_LEAVE_MANAGE = "hasAuthority('CC_LEAVE_MANAGE')";
        public static final String CC_ATTENDANCE_MANAGE = "hasAuthority('CC_ATTENDANCE_MANAGE')";
        public static final String CC_HR_ROLE_ASSIGN = "hasAuthority('CC_HR_ROLE_ASSIGN')";
        public static final String CC_RECRUIT_READ =
                "hasAnyAuthority('CC_RECRUIT_WORK', 'CC_RECRUIT_MANAGE', 'CC_HIRING_APPROVE')";
        public static final String CC_RECRUIT_WORK = "hasAuthority('CC_RECRUIT_WORK')";
        public static final String CC_RECRUIT_MANAGE = "hasAuthority('CC_RECRUIT_MANAGE')";
        /** Decided through the approvals of slice 2b, which ask the database who may decide. */
        public static final String CC_HIRING_APPROVE = "hasAuthority('CC_HIRING_APPROVE')";
        public static final String CC_RECRUIT_SETTINGS = "hasAuthority('CC_RECRUIT_SETTINGS')";
        public static final String CC_SECURITY_READ =
                "hasAnyAuthority('CC_SECURITY_VIEW', 'CC_SECURITY_WORK', 'CC_SECURITY_MANAGE')";
        public static final String CC_SECURITY_WORK = "hasAuthority('CC_SECURITY_WORK')";
        public static final String CC_SECURITY_MANAGE = "hasAuthority('CC_SECURITY_MANAGE')";
        public static final String CC_SECURITY_POLICY_MANAGE = "hasAuthority('CC_SECURITY_POLICY_MANAGE')";
        /** Decided through the approvals of slice 2b, which ask the database who may decide. */
        public static final String CC_RISK_ACCEPT = "hasAuthority('CC_RISK_ACCEPT')";
        public static final String CC_ACCESS_REVIEW_READ = "hasAnyAuthority('CC_ACCESS_REVIEW', 'CC_ACCESS_REVIEW_MANAGE')";
        public static final String CC_ACCESS_REVIEW = "hasAuthority('CC_ACCESS_REVIEW')";
        public static final String CC_ACCESS_REVIEW_MANAGE = "hasAuthority('CC_ACCESS_REVIEW_MANAGE')";
        public static final String CC_ACCOUNT_SIGN_OUT = "hasAuthority('CC_ACCOUNT_SIGN_OUT')";
        public static final String CC_DISCOUNT_LIMITS_READ =
                "hasAnyAuthority('CC_SALES_WORK', 'CC_SALES_VIEW_ALL', 'CC_DECISION_RULE_MANAGE')";
        public static final String PLATFORM_EXTEND =
                "hasAnyAuthority('PLATFORM_BILLING_MANAGE', 'PLATFORM_CUSTOMER_MANAGE', 'PLATFORM_TRIAL_MANAGE')";
        public static final String PLATFORM_ADMIN = "hasAuthority('PLATFORM_ADMIN')";
        public static final String PLATFORM_CUSTOMER_VIEW = "hasAuthority('PLATFORM_CUSTOMER_VIEW')";
        public static final String PLATFORM_PLAN_VIEW = "hasAuthority('PLATFORM_PLAN_VIEW')";
        public static final String PLATFORM_BILLING_VIEW = "hasAuthority('PLATFORM_BILLING_VIEW')";
        public static final String PLATFORM_USAGE_VIEW = "hasAuthority('PLATFORM_USAGE_VIEW')";
        public static final String PLATFORM_ANALYTICS_VIEW = "hasAuthority('PLATFORM_ANALYTICS_VIEW')";
        /** Reading the dataset catalogue and its openings: analysts, those who ask for openings, and the data's owners. */
        public static final String CC_DATASET_LIST = "hasAnyAuthority('PLATFORM_ANALYTICS_VIEW', 'CC_DATASET_REQUEST', "
                + "'PLATFORM_BILLING_MANAGE', 'PLATFORM_CUSTOMER_MANAGE', 'CC_SLA_MANAGE', 'CC_SALES_MANAGE')";
        public static final String CC_DATASET_REQUEST = "hasAuthority('CC_DATASET_REQUEST')";
        /** Deciding is checked against the dataset's owning permission in the database. */
        public static final String CC_DATASET_DECIDE =
                "hasAnyAuthority('PLATFORM_BILLING_MANAGE', 'PLATFORM_CUSTOMER_MANAGE', 'CC_SLA_MANAGE', 'CC_SALES_MANAGE')";
        public static final String CC_DATASET_CLOSE = "hasAnyAuthority('CC_DATASET_REQUEST', 'PLATFORM_BILLING_MANAGE', "
                + "'PLATFORM_CUSTOMER_MANAGE', 'CC_SLA_MANAGE', 'CC_SALES_MANAGE')";
        public static final String PLATFORM_SUPPORT_VIEW = "hasAuthority('PLATFORM_SUPPORT_VIEW')";
        public static final String PLATFORM_SYSTEM_VIEW = "hasAuthority('PLATFORM_SYSTEM_VIEW')";
        public static final String PLATFORM_SECOND_FACTOR_RESET =
                "hasAuthority('PLATFORM_SECOND_FACTOR_RESET')";
        public static final String PLATFORM_BILLING_MANAGE = "hasAuthority('PLATFORM_BILLING_MANAGE')";
        public static final String PLATFORM_CUSTOMER_MANAGE = "hasAuthority('PLATFORM_CUSTOMER_MANAGE')";
        public static final String PLATFORM_OPERATOR_MANAGE = "hasAuthority('PLATFORM_OPERATOR_MANAGE')";
        public static final String PLATFORM_AUDIT_VIEW = "hasAuthority('PLATFORM_AUDIT_VIEW')";
        public static final String PLATFORM_SETTINGS_MANAGE = "hasAuthority('PLATFORM_SETTINGS_MANAGE')";
        public static final String PLATFORM_ACCOUNT_MANAGE =
                "hasAnyAuthority('PLATFORM_BILLING_MANAGE', 'PLATFORM_CUSTOMER_MANAGE')";
        public static final String CALIBRATION_VIEW = "hasAuthority('CALIBRATION_VIEW')";
        public static final String CALIBRATION_MANAGE = "hasAuthority('CALIBRATION_MANAGE')";
        public static final String AUDIT_VIEW = "hasAuthority('AUDIT_VIEW')";
        public static final String AUDIT_MANAGE = "hasAuthority('AUDIT_MANAGE')";
        public static final String AUDIT_CLOSE = "hasAuthority('AUDIT_CLOSE')";
        public static final String MATERIAL_CORRECTION_REQUEST = "hasAuthority('MATERIAL_CORRECTION_REQUEST')";
        public static final String MATERIAL_CORRECTION_APPROVE = "hasAuthority('MATERIAL_CORRECTION_APPROVE')";
        public static final String MANUFACTURING_VIEW = "hasAuthority('MANUFACTURING_VIEW')";
        public static final String MANUFACTURING_MANAGE = "hasAuthority('MANUFACTURING_MANAGE')";
        public static final String BOM_MANAGE = "hasAuthority('BOM_MANAGE')";
        public static final String BOM_APPROVE = "hasAuthority('BOM_APPROVE')";
        public static final String RECIPE_MANAGE = "hasAuthority('RECIPE_MANAGE')";
        public static final String RECIPE_APPROVE = "hasAuthority('RECIPE_APPROVE')";
        public static final String ROUTING_MANAGE = "hasAuthority('ROUTING_MANAGE')";
        public static final String ROUTING_APPROVE = "hasAuthority('ROUTING_APPROVE')";
        public static final String WORK_ORDER_VIEW = "hasAuthority('WORK_ORDER_VIEW')";
        public static final String WORK_ORDER_MANAGE = "hasAuthority('WORK_ORDER_MANAGE')";
        public static final String WORK_ORDER_APPROVE = "hasAuthority('WORK_ORDER_APPROVE')";
        public static final String WORK_ORDER_RELEASE = "hasAuthority('WORK_ORDER_RELEASE')";
        public static final String WORK_ORDER_CANCEL = "hasAnyAuthority('WORK_ORDER_MANAGE', 'WORK_ORDER_APPROVE')";
        public static final String WORK_ORDER_MATERIAL_RESERVE = "hasAuthority('WORK_ORDER_MATERIAL_RESERVE')";
        public static final String WORK_ORDER_MATERIAL_ISSUE = "hasAuthority('WORK_ORDER_MATERIAL_ISSUE')";
        public static final String WORK_ORDER_COMPLETE = "hasAuthority('WORK_ORDER_COMPLETE')";
        public static final String DOWNTIME_MANAGE = "hasAuthority('DOWNTIME_MANAGE')";
        public static final String PRODUCTION_COST_VIEW = "hasAuthority('PRODUCTION_COST_VIEW')";
        public static final String PRODUCTION_ANALYTICS_VIEW = "hasAuthority('PRODUCTION_ANALYTICS_VIEW')";
        public static final String PRODUCTION_PLAN_MANAGE = "hasAuthority('PRODUCTION_PLAN_MANAGE')";
        public static final String PRODUCTION_PLAN_APPROVE = "hasAuthority('PRODUCTION_PLAN_APPROVE')";
        public static final String PRODUCTION_EXECUTE = "hasAuthority('PRODUCTION_EXECUTE')";
        public static final String PRODUCTION_SUPERVISE = "hasAuthority('PRODUCTION_SUPERVISE')";
        public static final String QUALITY_CHECKPOINT_MANAGE = "hasAuthority('QUALITY_CHECKPOINT_MANAGE')";
        public static final String REWORK_MANAGE = "hasAuthority('REWORK_MANAGE')";
        public static final String REWORK_APPROVE = "hasAuthority('REWORK_APPROVE')";

        private Require() {
        }
    }
}
