package com.fsp.idp;

import com.webauthn4j.WebAuthnManager;
import com.webauthn4j.converter.AttestedCredentialDataConverter;
import com.webauthn4j.converter.util.ObjectConverter;
import com.webauthn4j.credential.CredentialRecordImpl;
import com.webauthn4j.data.AuthenticationData;
import com.webauthn4j.data.AuthenticationParameters;
import com.webauthn4j.data.AuthenticationRequest;
import com.webauthn4j.data.PublicKeyCredentialParameters;
import com.webauthn4j.data.PublicKeyCredentialType;
import com.webauthn4j.data.RegistrationData;
import com.webauthn4j.data.RegistrationParameters;
import com.webauthn4j.data.RegistrationRequest;
import com.webauthn4j.data.attestation.authenticator.AttestedCredentialData;
import com.webauthn4j.data.attestation.statement.COSEAlgorithmIdentifier;
import com.webauthn4j.data.client.Origin;
import com.webauthn4j.data.client.challenge.DefaultChallenge;
import com.webauthn4j.server.ServerProperty;
import com.webauthn4j.verifier.exception.VerificationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Staff passkeys (WebAuthn) for idp-workforce (#21 Phase 4a, ADR-0001 §8.5).
 *
 * <ul>
 *   <li><b>Challenges</b> are 32 random bytes, single use, valid {@code fsp.idp.passkey.challenge-seconds},
 *       bound to one sign-in ticket or one enrolment link.</li>
 *   <li><b>Verification</b> requires user presence AND user verification (PIN or biometric), the
 *       configured relying-party id and exact origins, and a credential registered to THIS person.
 *       A signature counter that goes backwards is refused (cloned authenticator).</li>
 *   <li><b>Storage</b>: only the public credential (AAGUID + credential id + COSE public key) in
 *       {@code idp_workforce.passkeys}, which no other database role can read.</li>
 *   <li>A successful sign-in yields a {@link Proof}, the only way the staff desk can mint an
 *       authorization code ({@link ParService#storeAuthCodeAfterPasskey}).</li>
 * </ul>
 */
@Service
public class PasskeyService {

    private static final Logger log = LoggerFactory.getLogger(PasskeyService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder B64U = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64U_DEC = Base64.getUrlDecoder();
    /** ES256 first (platform authenticators, security keys), RS256 for Windows Hello. */
    private static final List<PublicKeyCredentialParameters> ALGORITHMS = List.of(
        new PublicKeyCredentialParameters(PublicKeyCredentialType.PUBLIC_KEY, COSEAlgorithmIdentifier.ES256),
        new PublicKeyCredentialParameters(PublicKeyCredentialType.PUBLIC_KEY, COSEAlgorithmIdentifier.RS256));

    /** Proof that THIS person just passed a passkey check. Only this service can create one. */
    public static final class Proof {
        private final UUID personId;
        private Proof(UUID personId) { this.personId = personId; }
        public UUID personId() { return personId; }
    }

    /** What the browser sends after {@code navigator.credentials.get()} (all base64url). */
    public record Assertion(String credentialId, String clientDataJson, String authenticatorData,
                            String signature, String userHandle) {}

    /** What the browser sends after {@code navigator.credentials.create()} (base64url). */
    public record Attestation(String attestationObject, String clientDataJson, String transports) {}

    private record Pending(byte[] value, Instant expiresAt) {}

    private final JdbcTemplate jdbc;
    private final IdpProperties props;
    private final ObjectConverter converter = new ObjectConverter();
    private final WebAuthnManager webauthn = WebAuthnManager.createNonStrictWebAuthnManager(converter);
    private final AttestedCredentialDataConverter acdConverter = new AttestedCredentialDataConverter(converter);
    private final Map<String, Pending> challenges = new ConcurrentHashMap<>();

    public PasskeyService(JdbcTemplate jdbc, IdpProperties props) {
        this.jdbc = jdbc;
        this.props = props;
    }

    // ---------------------------------------------------------------- challenges

    /** A fresh challenge for {@code key} (replaces any earlier one for the same key), base64url. */
    public String newChallenge(String key) {
        byte[] value = new byte[32];
        RANDOM.nextBytes(value);
        Instant now = Instant.now();
        challenges.put(key, new Pending(value, now.plusSeconds(props.getPasskey().getChallengeSeconds())));
        if (challenges.size() > 10_000) challenges.entrySet().removeIf(e -> e.getValue().expiresAt().isBefore(now));
        return B64U.encodeToString(value);
    }

    /** Takes the challenge out (single use); null when missing or expired. */
    private byte[] takeChallenge(String key) {
        Pending p = challenges.remove(key);
        return p == null || p.expiresAt().isBefore(Instant.now()) ? null : p.value();
    }

    public String rpId() { return props.getPasskey().getRpId(); }

    public String rpName() { return props.getPasskey().getRpName(); }

    /** The person's registered credential ids (base64url), for allowCredentials. */
    public List<String> credentialIds(UUID personId) {
        return jdbc.queryForList("SELECT credential_id FROM passkeys WHERE person_id = ? ORDER BY created_at",
            byte[].class, personId).stream().map(B64U::encodeToString).toList();
    }

    public boolean hasPasskey(UUID personId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM passkeys WHERE person_id = ?", Integer.class, personId);
        return n != null && n > 0;
    }

    // ---------------------------------------------------------------- sign-in

    /**
     * Verifies a sign-in assertion against the challenge issued for {@code challengeKey}.
     * @throws IdpProblemException PASSKEY_INVALID on any failure (the reason is logged, not shown)
     */
    public Proof verifyAssertion(String challengeKey, UUID personId, Assertion a) {
        byte[] challenge = takeChallenge(challengeKey);
        if (challenge == null) throw refused(personId, "challenge_missing_or_expired");
        byte[] credentialId;
        try {
            credentialId = B64U_DEC.decode(a.credentialId());
        } catch (IllegalArgumentException | NullPointerException e) {
            throw refused(personId, "credential_id_malformed");
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT id, attested_credential_data, sign_count FROM passkeys WHERE person_id = ? AND credential_id = ?",
            personId, credentialId);
        if (rows.isEmpty()) throw refused(personId, "credential_not_registered_to_person");
        UUID passkeyId = (UUID) rows.get(0).get("id");
        long storedCount = ((Number) rows.get(0).get("sign_count")).longValue();
        AttestedCredentialData acd = acdConverter.convert((byte[]) rows.get(0).get("attested_credential_data"));
        CredentialRecordImpl record = new CredentialRecordImpl(
            null, true, null, null, storedCount, acd, null, null, null, null);
        try {
            AuthenticationRequest request = new AuthenticationRequest(
                credentialId,
                a.userHandle() == null || a.userHandle().isBlank() ? null : B64U_DEC.decode(a.userHandle()),
                B64U_DEC.decode(a.authenticatorData()),
                B64U_DEC.decode(a.clientDataJson()),
                B64U_DEC.decode(a.signature()));
            AuthenticationParameters params = new AuthenticationParameters(
                serverProperty(challenge), record, List.of(credentialId), true, true);
            AuthenticationData data = webauthn.verify(request, params);
            long newCount = data.getAuthenticatorData() == null ? storedCount : data.getAuthenticatorData().getSignCount();
            // CAS on the counter: two concurrent uses of one credential cannot both win
            int n = jdbc.update("""
                UPDATE passkeys SET sign_count = ?, last_used_at = now(), version = version + 1
                 WHERE id = ? AND sign_count = ?""", Math.max(newCount, storedCount), passkeyId, storedCount);
            if (n != 1) throw refused(personId, "concurrent_use");
        } catch (VerificationException | IllegalArgumentException | NullPointerException e) {
            throw refused(personId, "verification_failed:" + e.getClass().getSimpleName());
        } catch (RuntimeException e) {
            if (e instanceof IdpProblemException ipe) throw ipe;
            throw refused(personId, "verification_error:" + e.getClass().getSimpleName());
        }
        log.info("idp_passkey_verified person={} passkey={}", personId, passkeyId);
        return new Proof(personId);
    }

    // ---------------------------------------------------------------- enrolment

    /**
     * Verifies a registration against the challenge issued for {@code challengeKey} and returns the
     * credential to store. Nothing is written here: {@link #replaceAll} stores it inside the
     * enrolment transaction.
     */
    public AttestedCredentialData verifyRegistration(String challengeKey, UUID personId, Attestation att) {
        byte[] challenge = takeChallenge(challengeKey);
        if (challenge == null) throw refused(personId, "enrol_challenge_missing_or_expired");
        try {
            Set<String> transports = new LinkedHashSet<>();
            if (att.transports() != null && !att.transports().isBlank()) {
                transports.addAll(Arrays.asList(att.transports().split(",")));
            }
            RegistrationRequest request = new RegistrationRequest(
                B64U_DEC.decode(att.attestationObject()), B64U_DEC.decode(att.clientDataJson()), transports);
            RegistrationParameters params = new RegistrationParameters(serverProperty(challenge), ALGORITHMS, true, true);
            RegistrationData data = webauthn.verify(request, params);
            AttestedCredentialData acd = data.getAttestationObject().getAuthenticatorData().getAttestedCredentialData();
            if (acd == null) throw refused(personId, "enrol_no_credential");
            return acd;
        } catch (VerificationException | IllegalArgumentException | NullPointerException e) {
            throw refused(personId, "enrol_verification_failed:" + e.getClass().getSimpleName());
        }
    }

    /** Replaces every passkey of the person by {@code acd} (enrolment = the one current device). */
    public UUID replaceAll(UUID personId, AttestedCredentialData acd, String label, String transports) {
        Integer clash = jdbc.queryForObject(
            "SELECT count(*) FROM passkeys WHERE credential_id = ? AND person_id <> ?",
            Integer.class, acd.getCredentialId(), personId);
        if (clash != null && clash > 0) throw refused(personId, "credential_belongs_to_someone_else");
        int removed = jdbc.update("DELETE FROM passkeys WHERE person_id = ?", personId);
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO passkeys (id, person_id, credential_id, attested_credential_data, aaguid, sign_count, transports, label)
            VALUES (?, ?, ?, ?, ?, 0, ?, ?)""",
            id, personId, acd.getCredentialId(), acdConverter.convert(acd), acd.getAaguid().getValue(),
            transports == null || transports.isBlank() ? null : transports, label);
        log.info("idp_passkey_enrolled person={} passkey={} replaced={}", personId, id, removed);
        return id;
    }

    // ---------------------------------------------------------------- helpers

    private ServerProperty serverProperty(byte[] challenge) {
        Set<Origin> origins = new LinkedHashSet<>();
        for (String o : props.getPasskey().getOrigins().split(",")) {
            if (!o.isBlank()) origins.add(new Origin(o.trim()));
        }
        return new ServerProperty(origins, props.getPasskey().getRpId(), new DefaultChallenge(challenge));
    }

    private IdpProblemException refused(UUID personId, String reason) {
        log.warn("idp_passkey_refused person={} reason={}", personId, reason);
        return new IdpProblemException(new IdpDtos.IdpProblem(
            "PASSKEY_INVALID", "The passkey check did not succeed. Try again.", 401));
    }

    static String b64u(byte[] raw) { return B64U.encodeToString(raw); }
}
