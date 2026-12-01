package com.qualityos.identity.service;

import com.qualityos.common.audit.AuditService;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ErrorCode;
import com.qualityos.common.exception.QualityOsException;
import com.qualityos.common.security.SecretBox;
import com.qualityos.common.security.Totp;
import com.qualityos.common.tenant.TenantContext;
import com.qualityos.identity.repository.UserRepository;
import com.qualityos.identity.dto.AuthDtos.SecondFactorEnrolment;
import com.qualityos.identity.dto.AuthDtos.SecondFactorState;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A user's authenticator app, which each may set up or leave. The secret lives sealed in the database, behind
 * functions that only answer for the user themselves. A code is accepted once, and so is each recovery code.
 */
@Service
public class SecondFactor {

    public static final String ISSUER = "ProductionOS";

    private static final String ENROLLED = "ENROLLED";
    private static final int RECOVERY_CODES = 10;
    /** Eighty bits: enough that the stored hashes are no use without the codes. */
    private static final int RECOVERY_CODE_BYTES = 10;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbc;
    private final SecretBox secrets;
    private final UserRepository users;
    private final AuditService audit;
    private final AccountEmailService accountEmails;
    private final TransactionTemplate tx;

    SecondFactor(
            JdbcTemplate jdbc,
            SecretBox secrets,
            UserRepository users,
            AuditService audit,
            AccountEmailService accountEmails,
            PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.secrets = secrets;
        this.users = users;
        this.audit = audit;
        this.accountEmails = accountEmails;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** For the signed-in user. */
    public SecondFactorState state() {
        return tx.execute(status -> new SecondFactorState(
                currentState(),
                jdbc.queryForObject("SELECT second_factor_recovery_codes_left()", Integer.class)));
    }

    /** A new secret, shown once. Starting again before confirming replaces the secret not yet confirmed. */
    public SecondFactorEnrolment begin() {
        return tx.execute(status -> {
            if (ENROLLED.equals(currentState())) {
                throw new ConflictException("An authenticator is already set up. Turn it off before setting up another.");
            }
            byte[] secret = Totp.newSecret();
            jdbc.queryForObject("SELECT second_factor_begin(?)::text", String.class, secrets.seal(secret));
            String email = users.findById(TenantContext.getCurrentUserId()).orElseThrow().getEmail();
            return new SecondFactorEnrolment(Totp.base32(secret), Totp.otpauthUri(ISSUER, email, secret));
        });
    }

    /**
     * The first code from the app proves it holds the secret. From here on, signing in asks for one.
     *
     * @return the recovery codes, which cannot be seen again
     */
    public List<String> confirm(String code) {
        return tx.execute(status -> {
            byte[] sealed = jdbc.queryForObject("SELECT second_factor_pending()", byte[].class);
            if (sealed == null) {
                throw new BusinessRuleException("Start by adding the account to your authenticator app.");
            }
            OptionalLong step = Totp.matchingStep(secrets.open(sealed), code, Instant.now());
            if (step.isEmpty()) {
                throw new QualityOsException(ErrorCode.SECOND_FACTOR_FAILED,
                        "That code is not right. Codes change every 30 seconds, so try the current one.");
            }
            if (!Boolean.TRUE.equals(
                    jdbc.queryForObject("SELECT second_factor_confirm(?)", Boolean.class, step.getAsLong()))) {
                throw new ConflictException("An authenticator is already set up.");
            }
            UUID userId = TenantContext.getCurrentUserId();
            audit.record("SECOND_FACTOR_ENROLLED", "User", userId);
            accountEmails.sendSecondFactorEnrolled(userId);
            return issueRecoveryCodes();
        });
    }

    /** The old codes stop working. The caller has proved who they are. */
    public List<String> replaceRecoveryCodes() {
        return tx.execute(status -> {
            audit.record("SECOND_FACTOR_RECOVERY_CODES_REPLACED", "User", TenantContext.getCurrentUserId());
            return issueRecoveryCodes();
        });
    }

    /** The caller has proved who they are. */
    public void disable() {
        UUID userId = TenantContext.getCurrentUserId();
        tx.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT second_factor_disable()", Boolean.class);
            audit.record("SECOND_FACTOR_DISABLED", "User", userId);
            accountEmails.sendSecondFactorReset(userId);
        });
    }

    /** Whether signing in as this account needs a code. */
    public boolean required(UUID userId) {
        return secretOf(userId) != null;
    }

    /** Spends a code from the app, or a recovery code. False for a wrong one, or one already used. */
    public boolean verify(UUID userId, String code) {
        byte[] sealed = secretOf(userId);
        if (sealed == null) {
            return false;
        }
        if (code.length() != Totp.DIGITS) {
            String hash = hash(code);
            return Boolean.TRUE.equals(as(userId, () -> {
                boolean used = Boolean.TRUE.equals(
                        jdbc.queryForObject("SELECT second_factor_use_recovery_code(?)", Boolean.class, hash));
                if (used) {
                    audit.record("SECOND_FACTOR_RECOVERY_CODE_USED", "User", userId);
                }
                return used;
            }));
        }
        OptionalLong step = Totp.matchingStep(secrets.open(sealed), code, Instant.now());
        return step.isPresent() && Boolean.TRUE.equals(as(userId, () ->
                jdbc.queryForObject("SELECT second_factor_use(?)", Boolean.class, step.getAsLong())));
    }

    private byte[] secretOf(UUID userId) {
        return as(userId, () -> jdbc.queryForObject("SELECT second_factor_secret()", byte[].class));
    }

    private <T> T as(UUID userId, java.util.function.Supplier<T> work) {
        return TenantContext.callAs(null, userId, () -> tx.execute(status -> work.get()));
    }

    private String currentState() {
        return jdbc.queryForObject("SELECT second_factor_state()", String.class);
    }

    private List<String> issueRecoveryCodes() {
        List<String> codes = Stream.generate(SecondFactor::newRecoveryCode).limit(RECOVERY_CODES).toList();
        String[] hashes = codes.stream().map(SecondFactor::hash).toArray(String[]::new);
        jdbc.queryForObject("SELECT second_factor_set_recovery_codes(?)::text", String.class, (Object) hashes);
        return codes;
    }

    /** Sixteen characters, in fours for reading. */
    private static String newRecoveryCode() {
        byte[] random = new byte[RECOVERY_CODE_BYTES];
        RANDOM.nextBytes(random);
        return String.join("-", Totp.base32(random).split("(?<=\\G.{4})"));
    }

    private static String hash(String recoveryCode) {
        return RefreshTokens.hash(recoveryCode.replace("-", "").toUpperCase(Locale.ROOT));
    }
}
