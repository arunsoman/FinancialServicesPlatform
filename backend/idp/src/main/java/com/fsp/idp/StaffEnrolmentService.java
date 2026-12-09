package com.fsp.idp;

import com.webauthn4j.data.attestation.authenticator.AttestedCredentialData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

/**
 * Staff enrolment at idp-workforce (#21 Phase 4a, ADR-0001 §8.5): a one-time link lets a staff
 * member set their password AND register their passkey in one step. Without a passkey a staff
 * member cannot sign in at all.
 *
 * <ul>
 *   <li>The link is issued only through the internal endpoint (internal credential held by
 *       operations); it is returned to the operator, never mailed by Engagement. A new link
 *       supersedes the previous one. Valid {@link #LINK_TTL_HOURS} hours, single use.</li>
 *   <li>Enrolling REPLACES every earlier passkey of the person and revokes their refresh tokens: a
 *       lost or stolen device stops working the moment the new one is registered.</li>
 *   <li>Every issue and completion is audited (append-only {@code idp_workforce.audit_log}).</li>
 * </ul>
 */
@Service
public class StaffEnrolmentService {

    private static final Logger log = LoggerFactory.getLogger(StaffEnrolmentService.class);
    static final long LINK_TTL_HOURS = 24;
    static final String PURPOSE = "ACTIVATION";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final PPersonRepository persons;
    private final PasswordResetRepository resets;
    private final PasskeyService passkeys;
    private final IdpAudit audit;
    private final IdpProperties props;
    private final JdbcTemplate jdbc;
    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();

    public StaffEnrolmentService(PPersonRepository persons, PasswordResetRepository resets, PasskeyService passkeys,
                                 IdpAudit audit, IdpProperties props, JdbcTemplate jdbc) {
        this.persons = persons;
        this.resets = resets;
        this.passkeys = passkeys;
        this.audit = audit;
        this.props = props;
        this.jdbc = jdbc;
    }

    public record Link(String url, Instant expiresAt) {}

    /** Issues a fresh enrolment link for an ACTIVE staff member (supersedes any earlier one). */
    @Transactional
    public Link issue(UUID personId) {
        requireWorkforce();
        PPerson p = persons.findById(personId).orElseThrow(() ->
            IdpAuthService.problem("STAFF_NOT_FOUND", "No such staff member", 404));
        if (!"ACTIVE".equals(p.status)) {
            throw IdpAuthService.problem("PERSON_INACTIVE", "Staff member is not active", 409);
        }
        Instant now = Instant.now();
        resets.consumePending(p.id, now);
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        PasswordReset row = new PasswordReset();
        row.id = UUID.randomUUID();
        row.personId = p.id;
        row.purpose = PURPOSE;
        row.channel = "EMAIL";
        row.tokenHash = IdpAuthService.sha256Hex(token);
        row.expiresAt = now.plusSeconds(LINK_TTL_HOURS * 3600);
        resets.saveAndFlush(row);
        audit.record(null, p.tenantId, "STAFF_ENROLMENT_ISSUED", p.id, "enrolmentId=" + row.id + ";expiresAt=" + row.expiresAt);
        log.info("idp_staff_enrolment_issued person={} expiresAt={}", p.id, row.expiresAt);
        return new Link(props.getPublicBaseUrl() + "/idp/activate?token=" + token, row.expiresAt);
    }

    /** The person a live link belongs to (does not consume it). */
    @Transactional(readOnly = true)
    public Optional<PPerson> personFor(String token) {
        return live(token).flatMap(r -> persons.findById(r.personId));
    }

    /** Challenge key that binds a registration to this exact link. */
    public static String challengeKey(String token) {
        return "enrol:" + IdpAuthService.sha256Hex(token == null ? "" : token.trim());
    }

    /**
     * Completes enrolment: the passkey is verified first, then the password is set, the passkey
     * replaces any earlier one, sessions are revoked and the link is consumed, all in one
     * transaction. A policy or passkey failure consumes nothing (the person retries).
     */
    @Transactional(noRollbackFor = IdpProblemException.class)
    public String complete(String token, String newPassword, String confirmPassword,
                           PasskeyService.Attestation attestation, String deviceLabel) {
        requireWorkforce();
        PasswordReset row = live(token).orElseThrow(() ->
            IdpAuthService.problem("ACTIVATION_INVALID", "This link is invalid or has expired. Ask for a new one.", 400));
        if (newPassword == null || !newPassword.equals(confirmPassword)) {
            throw IdpAuthService.problem("ACTIVATION_CONFIRM_MISMATCH", "The two passwords do not match.", 400);
        }
        IdpAuthService.passwordPolicy(newPassword);
        PPerson p = persons.findById(row.personId).orElse(null);
        if (p == null || !"ACTIVE".equals(p.status)) {
            throw IdpAuthService.problem("ACTIVATION_INVALID", "This link is invalid or has expired. Ask for a new one.", 400);
        }
        AttestedCredentialData acd = passkeys.verifyRegistration(challengeKey(token), p.id, attestation);

        Instant now = Instant.now();
        p.passwordHash = bcrypt.encode(newPassword);
        p.mustChangePassword = false;
        if (p.contactVerifiedAt == null) p.contactVerifiedAt = now;
        persons.save(p); // @Version CAS
        String label = deviceLabel == null || deviceLabel.isBlank() ? "Passkey" : deviceLabel.strip();
        UUID passkeyId = passkeys.replaceAll(p.id, acd, label.length() > 60 ? label.substring(0, 60) : label,
            attestation.transports());
        int revoked = jdbc.update("""
            UPDATE idp_refresh_tokens SET revoked_at = now(), revoke_reason = 'passkey_enrolled'
             WHERE person_id = ? AND revoked_at IS NULL""", p.id);
        row.consumedAt = now;
        resets.save(row);
        audit.record(p.id, p.tenantId, "STAFF_PASSKEY_ENROLLED", p.id,
            "enrolmentId=" + row.id + ";passkeyId=" + passkeyId + ";sessionsRevoked=" + revoked);
        log.info("idp_staff_enrolled person={} passkey={} sessionsRevoked={}", p.id, passkeyId, revoked);
        return p.username;
    }

    private Optional<PasswordReset> live(String token) {
        if (token == null || token.isBlank() || token.length() > 128) return Optional.empty();
        return resets.findFirstByTokenHashAndConsumedAtIsNullOrderByCreatedAtDesc(IdpAuthService.sha256Hex(token.trim()))
            .filter(r -> PURPOSE.equals(r.purpose) && r.expiresAt.isAfter(Instant.now()));
    }

    private static void requireWorkforce() {
        if (!IdpPlane.current().workforce()) {
            throw IdpAuthService.problem("NOT_FOUND", "Not available on this identity provider", 404);
        }
    }
}
