package com.fsp.idp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * private_key_jwt client authentication for the sign-in clients (the BFFs), at PAR, token,
 * refresh and revoke (FAPI 2.0 §5.3.2.1-4).
 *
 * <ul>
 *   <li><b>Staff IdP</b> ({@link IdpPlane#WORKFORCE}, #21 Phase 4a): only clients listed in the
 *       deploy-provided {@code fsp.idp.registered-clients-file}, each verified against ITS
 *       registered public key. A self-asserted key is refused. With no file, every client is
 *       refused, so the staff desk fails closed.</li>
 *   <li><b>Customer IdP</b>: unchanged for now. It accepts an ES256 assertion verified against the
 *       key embedded in the assertion header. That is a known gap (reported with #21 Phase 4a):
 *       the customer BFF regenerates its key at every start, so registering it needs a key the
 *       deploy provisions, as the staff side does here.</li>
 * </ul>
 */
@Component
public class ClientAuthenticator {

    private static final Logger log = LoggerFactory.getLogger(ClientAuthenticator.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final IdpProperties props;
    /** clientId → registered public JWKS (JSON text), loaded once at start-up. */
    private final Map<String, String> registered;

    public ClientAuthenticator(IdpProperties props) {
        this.props = props;
        this.registered = IdpPlane.current().workforce() ? load(props.getRegisteredClientsFile()) : Map.of();
    }

    /** @return the authenticated client id, or null (the caller answers invalid_client). */
    public String authenticate(String clientAssertion) {
        if (clientAssertion == null || clientAssertion.isBlank()) return null;
        if (!IdpPlane.current().workforce()) {
            return ClientAssertions.validate(clientAssertion, props.getIssuer());
        }
        String claimed = ClientAssertions.unverifiedIssuer(clientAssertion);
        String jwks = claimed == null ? null : registered.get(claimed);
        if (jwks == null) {
            log.warn("idp_client_refused reason=not_registered client={}", claimed);
            return null;
        }
        String clientId = ClientAssertions.validateRegistered(clientAssertion, props.getIssuer(), claimed, jwks);
        if (clientId == null) log.warn("idp_client_refused reason=assertion_invalid client={}", claimed);
        return clientId;
    }

    /** EC P-256 public JWK (kty, crv, x, y, kid = RFC 7638 thumbprint) from a public-key PEM. */
    static Map<String, Object> publicJwkFromPem(Path pem) throws IOException {
        try {
            String text = Files.readString(pem).replaceAll("-----(BEGIN|END) PUBLIC KEY-----", "").replaceAll("\\s", "");
            java.security.interfaces.ECPublicKey key = (java.security.interfaces.ECPublicKey)
                java.security.KeyFactory.getInstance("EC").generatePublic(
                    new java.security.spec.X509EncodedKeySpec(java.util.Base64.getDecoder().decode(text)));
            if (key.getParams().getCurve().getField().getFieldSize() != 256) {
                throw new IllegalStateException("registered client key must be P-256: " + pem);
            }
            Map<String, Object> jwk = new LinkedHashMap<>(com.fsp.shared.Es256.publicJwk(key));
            jwk.put("kid", com.fsp.shared.JwtService.jwkThumbprint(MAPPER.valueToTree(jwk)));
            return jwk;
        } catch (java.security.GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("registered client key unreadable: " + pem, e);
        }
    }

    static Map<String, String> load(String file) {
        if (file == null || file.isBlank()) {
            log.warn("idp_registered_clients_missing staff IdP accepts no sign-in client until fsp.idp.registered-clients-file is set");
            return Map.of();
        }
        try {
            JsonNode root = MAPPER.readTree(Files.readString(Path.of(file)));
            Map<String, String> out = new LinkedHashMap<>();
            Path base = Path.of(file).toAbsolutePath().getParent();
            for (JsonNode c : root.path("clients")) {
                String id = c.path("clientId").asString("");
                JsonNode jwks = c.path("jwks");
                // Alternative form: a P-256 public key PEM (SubjectPublicKeyInfo), path relative to
                // this file; its kid is the RFC 7638 thumbprint, as the BFF computes it.
                String pem = c.path("publicKeyFile").asString("");
                if (!pem.isBlank()) jwks = MAPPER.readTree(MAPPER.writeValueAsString(
                    Map.of("keys", List.of(publicJwkFromPem(base.resolve(pem))))));
                if (id.isBlank() || !jwks.path("keys").isArray() || jwks.path("keys").isEmpty()) {
                    throw new IllegalStateException("registered client entry needs clientId and jwks.keys");
                }
                for (JsonNode k : jwks.path("keys")) {
                    if (!k.path("d").isMissingNode()) {
                        throw new IllegalStateException("registered client " + id + " lists a PRIVATE key; give the public half only");
                    }
                }
                out.put(id, MAPPER.writeValueAsString(jwks));
            }
            log.info("idp_registered_clients_loaded count={} clients={}", out.size(), out.keySet());
            return Map.copyOf(out);
        } catch (IOException e) {
            throw new IllegalStateException("registered clients file unreadable: " + file, e);
        }
    }
}
