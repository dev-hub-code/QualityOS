package com.qualityos.identity.service;

import com.qualityos.common.audit.AuditService;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.mail.EmailRequest;
import com.qualityos.common.mail.EmailTemplate;
import com.qualityos.common.mail.MailRequested;
import com.qualityos.common.tenant.TenantContext;
import com.qualityos.common.util.UuidV7;
import com.qualityos.identity.dto.AuthDtos.AcceptInvitationRequest;
import com.qualityos.identity.dto.AuthDtos.InvitationPreview;
import com.qualityos.identity.dto.AuthDtos.SecondFactorChallenge;
import com.qualityos.identity.entity.Membership;
import com.qualityos.identity.entity.User;
import com.qualityos.identity.repository.MembershipRepository;
import com.qualityos.identity.repository.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Invitations to one of the platform's own teams. The database decides who may send one and what accepting it grants;
 * this class only looks after the account, the same way an organisation's invitation does.
 */
@Service
public class PlatformInvitations {

    /** Where invited team users belong: the platform's own organisation, made by V18. They have no role in it. */
    public static final UUID STAFF_TENANT = UUID.fromString("00000000-0000-7000-8000-000000000001");

    private static final String PREFIX = "platform.";

    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final MembershipRepository memberships;
    private final AuthService auth;
    private final PasswordEncoder passwordEncoder;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private final String appUrl;

    PlatformInvitations(
            JdbcTemplate jdbc,
            UserRepository users,
            MembershipRepository memberships,
            AuthService auth,
            PasswordEncoder passwordEncoder,
            AuditService audit,
            ApplicationEventPublisher events,
            PlatformTransactionManager transactionManager,
            @Value("${qualityos.app-url}") String appUrl) {
        this.jdbc = jdbc;
        this.users = users;
        this.memberships = memberships;
        this.auth = auth;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
        this.events = events;
        this.tx = new TransactionTemplate(transactionManager);
        this.appUrl = appUrl;
    }

    /** Whether a link is to one of these, rather than to an organisation. */
    public static boolean handles(String token) {
        return token.startsWith(PREFIX);
    }

    private record Invited(UUID id, String email, String roleName) {

        String team() {
            return "ProductionOS team (" + roleName + ")";
        }
    }

    public List<OpenInvitation> open() {
        return tx.execute(status -> jdbc.query("SELECT * FROM platform_open_invitations()", (rows, row) ->
                new OpenInvitation(rows.getObject("id", UUID.class), rows.getString("email"), rows.getString("role_name"),
                        rows.getTimestamp("expires_at").toInstant())));
    }

    public record OpenInvitation(UUID id, String email, String roleName, Instant expiresAt) {
    }

    public void invite(String email, String role, String scope, String reason) {
        String address = AuthService.normalizeEmail(email);
        String secret = RefreshTokens.generate();
        UUID id = UuidV7.generate();
        tx.executeWithoutResult(status -> {
            String outcome = jdbc.queryForObject("SELECT platform_invite(?, ?, ?, ?, ?)", String.class, id, address, role, scope,
                    RefreshTokens.hash(secret));
            switch (outcome) {
                case "OK" -> { }
                case "ALREADY_OPERATOR" ->
                    throw new ConflictException("This person is already an operator. Change it from the list instead.");
                case "ALREADY_INVITED" ->
                    throw new ConflictException("This address already has an open invitation. Send it again from the list.");
                default -> throw refusedRole(outcome);
            }
            audit.record("OPERATOR_INVITED", "PlatformInvitation", id, null,
                    Map.of("email", address, "role", role, "scope", scope == null ? "ORGANISATION" : scope, "reason", reason));
            send(find(PREFIX + secret), secret);
        });
    }

    /** Why the database would not give a role. */
    public static BusinessRuleException refusedRole(String outcome) {
        return new BusinessRuleException(switch (outcome) {
            case "UNKNOWN_ROLE" -> "Unknown role.";
            case "SCOPE" -> "This role cannot be limited that way: it has nothing that can be, or the person has no "
                    + "department or team yet.";
            case "EXITED" -> "This person has left. Change their employment status first.";
            case "OWN_ROLES" -> "You cannot change your own roles.";
            case "BEYOND_YOURS" -> "You cannot give or take away access you do not have yourself, nor a privileged "
                    + "role, which only a Super Admin gives or takes away.";
            default -> throw new IllegalStateException(outcome);
        });
    }

    public void resend(UUID id) {
        String secret = RefreshTokens.generate();
        tx.executeWithoutResult(status -> {
            Invited invited = jdbc.query("SELECT * FROM platform_invitation_renew(?, ?)", (rows, row) -> new Invited(id,
                            rows.getString("email"), rows.getString("role_name")),
                    id, RefreshTokens.hash(secret)).stream().findFirst()
                    .orElseThrow(() -> new ResourceNotFoundException("Invitation", id));
            audit.record("OPERATOR_INVITATION_RESENT", "PlatformInvitation", id);
            send(invited, secret);
        });
    }

    public void revoke(UUID id) {
        tx.executeWithoutResult(status -> {
            if (!Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT platform_invitation_revoke(?)", Boolean.class, id))) {
                throw new ResourceNotFoundException("Invitation", id);
            }
            audit.record("OPERATOR_INVITATION_REVOKED", "PlatformInvitation", id);
        });
    }

    private void send(Invited invited, String secret) {
        events.publishEvent(new MailRequested(new EmailRequest(STAFF_TENANT, invited.email(), EmailTemplate.INVITATION,
                Map.of("organizationName", "the " + invited.team(),
                        "actionUrl", appUrl + "/accept-invitation?token=" + PREFIX + secret))));
    }

    public InvitationPreview preview(String token) {
        return tx.execute(status -> {
            Invited invited = find(token);
            return new InvitationPreview("the " + invited.team(), invited.email(),
                    users.findByEmail(invited.email()).isPresent());
        });
    }

    /** A new account takes the password given here. An existing one proves itself, with its code if it has one. */
    public AuthService.LoginResult accept(AcceptInvitationRequest request) {
        String hash = hash(request.token());
        Invited invited = tx.execute(status -> find(request.token()));
        Optional<User> existing = tx.execute(status -> users.findByEmail(invited.email()));
        User user = existing.orElseGet(() -> InvitationService.newUser(invited.email(), request, passwordEncoder));
        if (existing.isPresent()) {
            auth.requirePassword(user, request.password());
        }
        Optional<SecondFactorChallenge> challenge = existing.flatMap(
                account -> auth.secondFactorChallenge(account.getId(), STAFF_TENANT));

        return TenantContext.callAs(STAFF_TENANT, user.getId(), () -> tx.execute(status -> {
            User account = existing.isPresent() ? users.findById(user.getId()).orElseThrow() : users.saveAndFlush(user);
            String outcome = jdbc.queryForObject("SELECT platform_invitation_accept(?)", String.class, hash);
            if ("ALREADY_OPERATOR".equals(outcome)) {
                throw new ConflictException("You are already in a team.");
            }
            if (!"OK".equals(outcome)) {
                throw invalid();
            }
            // Reading the invitation proves this mailbox.
            account.markEmailVerified(Instant.now());
            if (memberships.findByUserId(account.getId()).isEmpty()) {
                memberships.saveAndFlush(new Membership(account.getId()));
            }
            audit.record("OPERATOR_JOINED", "PlatformOperator", account.getId(), null,
                    Map.of("role", invited.roleName()));
            return challenge
                    .map(needed -> new AuthService.LoginResult(null, null, needed))
                    .orElseGet(() -> new AuthService.LoginResult(
                            auth.issueSession(account.getId(), STAFF_TENANT), null, null));
        }));
    }

    private Invited find(String token) {
        List<Invited> found = jdbc.query("SELECT * FROM platform_invitation_by_hash(?)", (rows, row) -> new Invited(
                rows.getObject("id", UUID.class), rows.getString("email"), rows.getString("role_name")), hash(token));
        return found.stream().findFirst().orElseThrow(PlatformInvitations::invalid);
    }

    private static String hash(String token) {
        return RefreshTokens.hash(token.substring(PREFIX.length()));
    }

    private static BusinessRuleException invalid() {
        return new BusinessRuleException("This invitation is not valid or has expired. Please ask for a new one.");
    }
}
