package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;

import com.qualityos.common.tenant.TenantContext;
import com.qualityos.identity.service.TenantAccessService;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.expression.Expression;
import org.springframework.security.access.expression.ExpressionUtils;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.util.SimpleMethodInvocation;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Who may do what in the Control Center, worked out from what the application really does, and compared with
 * docs/AUTHORIZATION_MATRIX.md. Each built-in role is held by one operator alone; beside them, an operator who has
 * left, a customer's member and a caller with no user at all, as a background job is. For each of them:
 *
 * <ul>
 *   <li>every Control Center endpoint's own check, on the permissions the application gives that person at sign-in;
 *   <li>every database function the application may call, called as the application's database role on that
 *       person's behalf with empty arguments, and rolled back. A function refuses with {@code insufficient_privilege};
 *       anything else means it let the caller in, though empty arguments may then stop it.
 * </ul>
 *
 * <p>A change to who may do what fails here until the matrix is changed with it, on purpose. The matrix the
 * application now has is written to {@code target/AUTHORIZATION_MATRIX.md} to compare and copy.
 */
class AuthorizationMatrixIT extends AbstractIntegrationTest {

    /** The roles the migrations create. Roles added in the Control Center are not part of the matrix. */
    static final List<String> ROLES = List.of("SUPER_ADMIN", "READ_ONLY_AUDITOR", "BILLING_ADMIN",
            "SUPPORT_MANAGER", "SENIOR_SUPPORT_ENGINEER", "SUPPORT_ENGINEER",
            "SALES_MANAGER", "SENIOR_SALES_EXECUTIVE", "SALES_EXECUTIVE",
            "HR_MANAGER", "SENIOR_HR", "RECRUITING_MANAGER", "RECRUITER",
            "SECURITY_MANAGER", "SENIOR_SECURITY_ENGINEER", "SECURITY_ENGINEER",
            "BUSINESS_ADMINISTRATOR", "SENIOR_DATA_SCIENTIST", "DATA_SCIENTIST", "DEPARTMENT_LEAD");
    static final String FORMER = "a former operator";
    static final String CUSTOMER = "a customer's member";
    static final String NOBODY = "no user (a job)";

    private static final Path WRITTEN = Path.of("..", "docs", "AUTHORIZATION_MATRIX.md");
    private static final Path ACTUAL = Path.of("target", "AUTHORIZATION_MATRIX.md");

    @Autowired
    private TenantAccessService access;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Autowired
    private ApplicationContext context;

    private record Who(String label, UUID userId, UUID tenantId) {
    }

    @Test
    void whoMayDoWhatIsWhatTheMatrixSays() throws Exception {
        List<Who> everyone = people();
        String matrix = header() + roles() + endpoints(everyone) + functions(everyone);
        Files.createDirectories(ACTUAL.getParent());
        Files.writeString(ACTUAL, matrix, StandardCharsets.UTF_8);
        String written = Files.exists(WRITTEN) ? Files.readString(WRITTEN, StandardCharsets.UTF_8) : "";
        assertThat(written)
                .as("Who may do what changed. Compare %s with %s, and copy it over if the change is meant.",
                        ACTUAL.toAbsolutePath().normalize(), WRITTEN.toAbsolutePath().normalize())
                .isEqualTo(matrix);
    }

    /**
     * A yes-or-no check that answers NULL lets the caller through when it follows "IF NOT", so every one answers yes or
     * no even when what it compares is missing. These may answer NULL, each for its reason.
     */
    private static final Map<String, String> MAY_BE_UNKNOWN = Map.of(
            "performance_met", "a month's figure against its target, not a permission",
            "ticket_stopped", "whether a ticket's clock stops, not a permission",
            "scope_fits", "every caller gives the scope, or uses COALESCE for it",
            "covers", "an empty list of permissions asks for nothing more",
            "super_decides", "every approval names the permission that decides it",
            "employee_visible", "stops on an empty employee instead of answering");

    /**
     * A function that runs with its owner's rights must say where it finds what it names, or a caller's own objects,
     * found first, would run with those rights; and nobody but the roles it is granted to may call it.
     */
    @Test
    void everyFunctionWithItsOwnersRightsFixesItsSearchPathAndIsNotOpenToEveryone() {
        List<String> unsafe = asDatabaseSuperuser().queryForList("""
                SELECT n.nspname || '.' || p.proname || '(' || pg_get_function_identity_arguments(p.oid) || ')'
                       || CASE WHEN NOT EXISTS (SELECT 1 FROM unnest(COALESCE(p.proconfig, '{}')) c
                                                WHERE c LIKE 'search_path=%') THEN ' has no fixed search path' ELSE '' END
                       || CASE WHEN EXISTS (SELECT 1 FROM aclexplode(COALESCE(p.proacl, acldefault('f', p.proowner))) a
                                            WHERE a.grantee = 0 AND a.privilege_type = 'EXECUTE')
                               THEN ' may be called by everyone' ELSE '' END
                FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                WHERE p.prosecdef AND n.nspname IN ('public', 'control_center')
                  AND (NOT EXISTS (SELECT 1 FROM unnest(COALESCE(p.proconfig, '{}')) c WHERE c LIKE 'search_path=%')
                       OR EXISTS (SELECT 1 FROM aclexplode(COALESCE(p.proacl, acldefault('f', p.proowner))) a
                                  WHERE a.grantee = 0 AND a.privilege_type = 'EXECUTE'))
                ORDER BY 1""", String.class);
        assertThat(unsafe).isEmpty();
    }

    @Test
    void noCheckLetsSomeoneThroughForWantOfAnAnswer() {
        Session customer;
        try {
            customer = register();
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
        List<String> unknown = TenantContext.callAs(customer.tenantId(), customer.userId(), () ->
                new TransactionTemplate(transactionManager).execute(status -> {
                    status.setRollbackOnly();
                    List<String> found = new ArrayList<>();
                    for (Map<String, Object> check : jdbc.queryForList("""
                            SELECT p.proname AS name,
                                   (SELECT COALESCE(string_agg('NULL::' || format_type(t, NULL), ', ' ORDER BY i), '')
                                    FROM unnest(p.proargtypes) WITH ORDINALITY AS a(t, i)) AS arguments
                            FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                            WHERE n.nspname = 'control_center' AND p.prorettype = 'boolean'::regtype AND NOT p.proretset
                              AND has_function_privilege(current_user, p.oid, 'EXECUTE')""")) {
                        String name = (String) check.get("name");
                        if (MAY_BE_UNKNOWN.containsKey(name)) {
                            continue;
                        }
                        jdbc.execute("SAVEPOINT probe");
                        try {
                            Boolean answer = jdbc.queryForObject(
                                    "SELECT control_center." + name + "(" + check.get("arguments") + ")", Boolean.class);
                            if (answer == null) {
                                found.add(name);
                            }
                        } catch (DataAccessException stopped) {
                            // Refusing or stopping is an answer too.
                        }
                        jdbc.execute("ROLLBACK TO SAVEPOINT probe");
                    }
                    return found;
                }));
        assertThat(unknown).as("checks that answer NULL on empty input").isEmpty();
    }

    private List<Who> people() throws Exception {
        List<Who> everyone = new ArrayList<>();
        for (String role : ROLES) {
            Session session = register();
            makeOperator(session, role);
            everyone.add(new Who(role, session.userId(), session.tenantId()));
        }
        // Left the company: switched off as an operator, as leaving does, and the employee record closed.
        Session former = register();
        makeOperator(former, "SUPPORT_MANAGER");
        asDatabaseSuperuser().update("UPDATE platform_admins SET deactivated_at = now() WHERE user_id = ?", former.userId());
        asDatabaseSuperuser().update("UPDATE control_center.employees SET status = 'EXITED', exited_on = current_date WHERE user_id = ?",
                former.userId());
        everyone.add(new Who(FORMER, former.userId(), former.tenantId()));
        Session customer = register();
        everyone.add(new Who(CUSTOMER, customer.userId(), customer.tenantId()));
        everyone.add(new Who(NOBODY, null, null));
        return everyone;
    }

    private static String header() {
        return """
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

                """;
    }

    private String roles() {
        StringBuilder out = new StringBuilder("## Roles and their permissions\n\n| Role | Permissions |\n|---|---|\n");
        for (String role : ROLES) {
            List<String> held = asDatabaseSuperuser().queryForList("""
                    SELECT p.code FROM control_center.roles r
                    JOIN control_center.permissions p ON r.is_super
                        OR p.code IN (SELECT rp.permission_code FROM control_center.role_permissions rp WHERE rp.role_id = r.id)
                    WHERE r.code = ? ORDER BY p.code""", String.class, role);
            boolean everything = Boolean.TRUE.equals(asDatabaseSuperuser().queryForObject(
                    "SELECT is_super FROM control_center.roles WHERE code = ?", Boolean.class, role));
            out.append("| ").append(role).append(" | ")
                    .append(everything ? "every permission" : held.isEmpty() ? "none" : String.join(", ", held))
                    .append(" |\n");
        }
        return out.append('\n').toString();
    }

    private String endpoints(List<Who> everyone) {
        Map<Who, UsernamePasswordAuthenticationToken> signedIn = new LinkedHashMap<>();
        for (Who who : everyone) {
            Set<String> granted = who.userId() == null ? Set.of()
                    : access.resolvePermissions(who.tenantId(), who.userId()).orElse(Set.of());
            signedIn.put(who, UsernamePasswordAuthenticationToken.authenticated(who.label(), null,
                    granted.stream().map(SimpleGrantedAuthority::new).toList()));
        }
        DefaultMethodSecurityExpressionHandler handler = new DefaultMethodSecurityExpressionHandler();
        handler.setApplicationContext(context);

        Map<String, String> rows = new TreeMap<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : mappings.getHandlerMethods().entrySet()) {
            HandlerMethod method = entry.getValue();
            for (String path : entry.getKey().getPatternValues()) {
                if (!path.startsWith("/api/v1/platform") && !path.startsWith("/api/v1/control-center")) {
                    continue;
                }
                PreAuthorize rule = AnnotatedElementUtils.findMergedAnnotation(method.getMethod(), PreAuthorize.class);
                if (rule == null) {
                    rule = AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), PreAuthorize.class);
                }
                String who;
                String check;
                if (rule == null) {
                    check = "none";
                    who = "anyone";
                } else {
                    check = "`" + rule.value() + "`";
                    Expression expression = handler.getExpressionParser().parseExpression(rule.value());
                    Set<String> passed = new TreeSet<>();
                    for (Map.Entry<Who, UsernamePasswordAuthenticationToken> person : signedIn.entrySet()) {
                        Method target = method.getMethod();
                        var evaluation = handler.createEvaluationContext(person::getValue,
                                new SimpleMethodInvocation(null, target, new Object[target.getParameterCount()]));
                        if (ExpressionUtils.evaluateAsBoolean(expression, evaluation)) {
                            passed.add(person.getKey().label());
                        }
                    }
                    who = summary(passed);
                }
                String verbs = entry.getKey().getMethodsCondition().getMethods().stream().map(Enum::name).sorted()
                        .collect(Collectors.joining(","));
                rows.put(path + " " + verbs, "| " + (verbs.isEmpty() ? "ANY" : verbs) + " `" + path + "` | " + check
                        + " | " + who + " |\n");
            }
        }
        StringBuilder out = new StringBuilder("## Endpoints\n\n| Endpoint | Check | Who gets past it |\n|---|---|---|\n");
        rows.values().forEach(out::append);
        return out.append('\n').toString();
    }

    private String functions(List<Who> everyone) {
        List<Map<String, Object>> callable = inTransactionAs(null, null, () -> jdbc.queryForList("""
                SELECT n.nspname || '.' || p.proname AS name, p.oid::regprocedure::text AS signature,
                       (SELECT COALESCE(string_agg('NULL::' || format_type(t, NULL), ', ' ORDER BY i), '')
                        FROM unnest(p.proargtypes) WITH ORDINALITY AS a(t, i)) AS arguments
                FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                WHERE p.prokind = 'f' AND p.prorettype <> 'trigger'::regtype
                  AND has_function_privilege(current_user, p.oid, 'EXECUTE')
                  AND (n.nspname = 'control_center' OR (n.nspname = 'public' AND p.proname LIKE 'platform\\_%'))
                ORDER BY n.nspname, p.proname, signature"""));
        StringBuilder out = new StringBuilder("""
                ## Database functions

                | Function | Who it lets in |
                |---|---|
                """);
        for (Map<String, Object> function : callable) {
            String call = "SELECT count(*) FROM " + function.get("name") + "(" + function.get("arguments") + ")";
            Set<String> passed = new TreeSet<>();
            boolean ranForSomeone = false;
            for (Who who : everyone) {
                Outcome outcome = call(who, call);
                if (outcome != Outcome.REFUSED) {
                    passed.add(who.label());
                }
                ranForSomeone |= outcome == Outcome.RAN;
            }
            out.append("| `").append(function.get("signature")).append("` | ").append(summary(passed))
                    .append(ranForSomeone || passed.isEmpty() ? "" : " (empty arguments stop it first, so not decided here)")
                    .append(" |\n");
        }
        return out.toString();
    }

    private enum Outcome { RAN, REFUSED, STOPPED }

    /** What the function did for the caller: ran, refused them, or stopped on something else. Rolled back. */
    private Outcome call(Who who, String sql) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        return TenantContext.callAs(who.tenantId(), who.userId(), () -> tx.execute(status -> {
            status.setRollbackOnly();
            jdbc.execute("SET LOCAL statement_timeout = '5s'");
            try {
                jdbc.execute(sql);
                return Outcome.RAN;
            } catch (DataAccessException failure) {
                return "42501".equals(sqlState(failure)) ? Outcome.REFUSED : Outcome.STOPPED;
            }
        }));
    }

    private static String sqlState(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return "";
    }

    /** Names who got in, shortest first: everyone, every operator, or the roles one by one. */
    private static String summary(Set<String> passed) {
        Set<String> others = new TreeSet<>(passed);
        others.removeAll(ROLES);
        boolean allRoles = passed.containsAll(ROLES);
        if (allRoles && others.containsAll(List.of(FORMER, CUSTOMER, NOBODY))) {
            return "**anyone**";
        }
        List<String> parts = new ArrayList<>();
        if (allRoles) {
            parts.add("every operator");
        } else {
            ROLES.stream().filter(passed::contains).forEach(parts::add);
        }
        others.forEach(other -> parts.add("**" + other + "**"));
        return parts.isEmpty() ? "nobody" : String.join(", ", parts);
    }
}
