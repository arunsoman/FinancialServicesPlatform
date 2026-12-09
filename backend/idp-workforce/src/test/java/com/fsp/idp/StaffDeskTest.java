package com.fsp.idp;

import com.fsp.shared.Es256;
import com.fsp.shared.JwtService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The staff desk end to end (#21 Phase 4a, ADR-0001 §8.5): this module's jar marker makes the IdP
 * idp-workforce; it runs on a real Postgres with every core migration, connected as its own role.
 *
 * <p>Proves: a password alone never yields a code or token; enrolment = password + passkey via a
 * one-time link; sign-in = password, then a passkey assertion; the token carries the staff
 * audience, issuer and amr; only the registered client key is accepted; the password and
 * client_credentials grants are refused; a replayed or cloned passkey is refused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StaffDeskTest {

    static final String ISSUER = "https://idp-workforce.test";
    static final String ORIGIN = "http://localhost:8190";
    static final String CLIENT = "fsp-bff-backoffice";
    static final String REDIRECT = "http://localhost:5174/bff/auth/callback";
    static final String INTERNAL = "test-internal-credential";
    static final String PASSWORD = "Staff-desk-pass-1";
    static final ObjectMapper JSON = new ObjectMapper();
    static final Base64.Encoder B64U = Base64.getUrlEncoder().withoutPadding();

    static PostgreSQLContainer pg;
    static KeyPair clientKey;
    static String clientKid;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws Exception {
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker is required");
        pg = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("fsp").withUsername("fsp").withPassword("fsp")
            .withCopyFileToContainer(MountableFile.forHostPath(repoFile("infrastructure/db/fsp-platform-roles.sql")),
                "/opt/fsp/db/fsp-platform-roles.sql");
        pg.start();
        var res = pg.execInContainer("psql", "-v", "ON_ERROR_STOP=1", "-q", "-U", "fsp", "-d", "fsp",
            "-v", "core_owner_pw=owner-pw", "-v", "core_app_pw=core-pw", "-v", "idp_app_pw=idp-pw",
            "-v", "bo_app_pw=bo-pw", "-v", "idp_wf_app_pw=idp-wf-pw", "-f", "/opt/fsp/db/fsp-platform-roles.sql");
        if (res.getExitCode() != 0) throw new IllegalStateException(res.getStderr());
        String db = System.getProperty("fsp.migrations");
        Flyway.configure().dataSource(pg.getJdbcUrl(), "fsp_core_owner", "owner-pw").defaultSchema("public")
            .locations("filesystem:" + db + "/migration", "filesystem:" + db + "/seed/system")
            .placeholders(Map.of("fspBootstrapPassword", "test-bootstrap")).load().migrate();

        Path dir = Files.createTempDirectory("idp-wf");
        KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA");
        rsa.initialize(2048);
        Path signing = dir.resolve("signing.pem");
        Files.writeString(signing, pem("PRIVATE KEY", rsa.generateKeyPair().getPrivate().getEncoded()));
        KeyPairGenerator ec = KeyPairGenerator.getInstance("EC");
        ec.initialize(new ECGenParameterSpec("secp256r1"));
        clientKey = ec.generateKeyPair();
        Files.writeString(dir.resolve("client.pub.pem"), pem("PUBLIC KEY", clientKey.getPublic().getEncoded()));
        Path clients = dir.resolve("clients.json");
        Files.writeString(clients, "{\"clients\":[{\"clientId\":\"" + CLIENT + "\",\"publicKeyFile\":\"client.pub.pem\"}]}");
        clientKid = JwtService.jwkThumbprint(JSON.valueToTree(Es256.publicJwk((ECPublicKey) clientKey.getPublic())));

        r.add("spring.datasource.url", pg::getJdbcUrl);
        r.add("spring.datasource.username", () -> "fsp_idp_wf_app");
        r.add("spring.datasource.password", () -> "idp-wf-pw");
        r.add("fsp.idp.issuer", () -> ISSUER);
        r.add("fsp.idp.signing-key-path", signing::toString);
        r.add("fsp.idp.registered-clients-file", clients::toString);
        r.add("fsp.idp.internal-credential", () -> INTERNAL);
        r.add("fsp.idp.public-base-url", () -> ORIGIN);
        r.add("fsp.idp.passkey.origins", () -> ORIGIN);
        r.add("fsp.idp.passkey.rp-id", () -> "localhost");
    }

    @AfterAll
    static void stop() {
        if (pg != null) pg.stop();
    }

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    LoginThrottle throttle;

    final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    UUID staffId;
    String staffName;

    @BeforeEach
    void staffWithKnownPassword() {
        JdbcTemplate owner = new JdbcTemplate(new DriverManagerDataSource(pg.getJdbcUrl(), "fsp_core_owner", "owner-pw"));
        Map<String, Object> row = owner.queryForMap(
            "SELECT id, username FROM idp_workforce.persons WHERE status = 'ACTIVE' ORDER BY username LIMIT 1");
        staffId = (UUID) row.get("id");
        staffName = (String) row.get("username");
        owner.update("""
            UPDATE idp_workforce.persons SET password_hash = ?, password_must_change = false, contact_verified_at = now()
             WHERE id = ?""", new BCryptPasswordEncoder().encode(PASSWORD), staffId);
        owner.update("DELETE FROM idp_workforce.passkeys");
        throttle.success(staffName);
    }

    @Test
    void runsAsTheStaffDeskWithItsOwnRoleOnly() {
        assertThat(IdpPlane.current()).isEqualTo(IdpPlane.WORKFORCE);
        assertThat(IdpPlaneGuard.check(IdpPlane.WORKFORCE, jdbc, ISSUER)).isEmpty();
        // the customer IdP's role cannot read staff credentials, and is refused as a staff desk role
        JdbcTemplate customerIdp = new JdbcTemplate(new DriverManagerDataSource(pg.getJdbcUrl(), "fsp_idp_app", "idp-pw"));
        assertThat(IdpPlaneGuard.check(IdpPlane.WORKFORCE, customerIdp, ISSUER)).isNotEmpty();
        for (String[] role : new String[][] {{"fsp_idp_app", "idp-pw"}, {"fsp_core_app", "core-pw"}, {"fsp_bo_app", "bo-pw"}}) {
            JdbcTemplate other = new JdbcTemplate(new DriverManagerDataSource(pg.getJdbcUrl(), role[0], role[1]));
            assertThat(other.queryForObject("SELECT has_schema_privilege('idp_workforce', 'USAGE')", Boolean.class))
                .as(role[0] + " must not reach idp_workforce").isFalse();
        }
        // the staff desk's role cannot reach Engagement or the customer IdP
        assertThat(jdbc.queryForObject("SELECT has_schema_privilege('engagement', 'USAGE')", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("SELECT has_schema_privilege('idp_customer', 'USAGE')", Boolean.class)).isFalse();
        // the customer IdP keeps no usable staff password
        JdbcTemplate owner = new JdbcTemplate(new DriverManagerDataSource(pg.getJdbcUrl(), "fsp_core_owner", "owner-pw"));
        assertThat(owner.queryForList("""
            SELECT p.password_hash FROM engagement.persons p JOIN engagement.tenants t ON t.id = p.tenant_id
             WHERE t.parent_tenant_id IS NULL""", String.class))
            .isNotEmpty().allMatch(h -> h.startsWith("!"));
    }

    @Test
    void passwordAndMachineGrantsAreRefused() throws Exception {
        var pw = postJson("/idp/token", Map.of("grant_type", "password", "username", staffName, "password", PASSWORD));
        assertThat(pw.statusCode()).isEqualTo(400);
        assertThat(pw.body()).contains("UNSUPPORTED_GRANT").doesNotContain("access_token");
        var cc = postJson("/idp/token", Map.of("grant_type", "client_credentials", "client_assertion", assertion()));
        assertThat(cc.statusCode()).isEqualTo(400);
        assertThat(postForm("/idp/password/reset-request", Map.of()).statusCode()).isNotEqualTo(204);
    }

    @Test
    void onlyTheRegisteredClientKeyIsAccepted() throws Exception {
        // a well-formed assertion carrying its own key (what the customer IdP still accepts)
        KeyPairGenerator ec = KeyPairGenerator.getInstance("EC");
        ec.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair rogue = ec.generateKeyPair();
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "ES256");
        header.put("typ", "JWT");
        header.put("jwk", Es256.publicJwk((ECPublicKey) rogue.getPublic()));
        String selfSigned = Es256.sign(header, assertionClaims(CLIENT), (ECPrivateKey) rogue.getPrivate());
        assertThat(par(selfSigned).statusCode()).isEqualTo(401);
        // the registered key, naming an unregistered client
        header = new LinkedHashMap<>(Map.of("alg", "ES256", "typ", "JWT", "kid", clientKid));
        String other = Es256.sign(header, assertionClaims("fsp-bff"), (ECPrivateKey) clientKey.getPrivate());
        assertThat(par(other).statusCode()).isEqualTo(401);
        assertThat(par(assertion()).statusCode()).isIn(200, 201);
    }

    @Test
    void withoutAPasskeyTheRightPasswordEndsAtEnrolment() throws Exception {
        var res = signInWithPassword(startPar("v-no-passkey"), PASSWORD);
        assertThat(res.statusCode()).isEqualTo(302);
        assertThat(location(res)).isEqualTo("/idp/error?code=enrolment_required");
    }

    @Test
    void enrolThenSignInWithPasswordAndPasskey() throws Exception {
        SoftwarePasskey device = new SoftwarePasskey("localhost", ORIGIN);
        enrol(device);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM passkeys WHERE person_id = ?", Integer.class, staffId)).isEqualTo(1);

        String verifier = "verifier-" + UUID.randomUUID() + "-" + UUID.randomUUID();
        var page = signInWithPassword(startPar(verifier), PASSWORD);
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).contains("Confirm with your passkey").doesNotContain("code=");
        // a hosted page, whatever Accept says (the gateway forwards none): the browser must render it
        assertThat(page.headers().firstValue("Content-Type").orElse("")).startsWith("text/html");
        String ticket = field(page.body(), "name=\"ticket\" value=\"([^\"]+)\"");
        String challenge = field(page.body(), "data-challenge=\"([^\"]+)\"");

        var done = passkey(ticket, device.sign(challenge));
        assertThat(done.statusCode()).isEqualTo(302);
        URI back = URI.create(location(done));
        assertThat(back.toString()).startsWith(REDIRECT + "?code=").contains("&state=st-1")
            .contains("&iss=" + URLEncoder.encode(ISSUER, StandardCharsets.UTF_8));
        String code = query(back, "code");

        KeyPair dpop = ec();
        var token = postJson("/idp/token", Map.of("grant_type", "authorization_code", "code", code,
            "code_verifier", verifier, "redirect_uri", REDIRECT, "client_assertion", assertion(),
            "client_assertion_type", "urn:ietf:params:oauth:client-assertion-type:jwt-bearer"),
            Map.of("DPoP", dpopProof(dpop, ISSUER + "/idp/token")));
        assertThat(token.statusCode()).as(token.body()).isEqualTo(200);
        JsonNode body = JSON.readTree(token.body());
        JsonNode claims = JSON.readTree(Base64.getUrlDecoder().decode(body.path("accessToken").asString().split("\\.")[1]));
        assertThat(claims.path("iss").asString()).isEqualTo(ISSUER);
        assertThat(claims.path("aud").toString()).contains("fsp-staff-api");
        assertThat(claims.path("sub").asString()).isEqualTo(staffId.toString());
        assertThat(claims.path("amr").toString()).contains("\"pwd\"").contains("\"hwk\"");
        assertThat(claims.path("cnf").path("jkt").asString()).isNotBlank();
        assertThat(body.path("refreshToken").asString()).isNotBlank();

        // the same signed assertion cannot be replayed into a new sign-in (fresh challenge each time)
        var again = signInWithPassword(startPar(verifier + "x"), PASSWORD);
        String ticket2 = field(again.body(), "name=\"ticket\" value=\"([^\"]+)\"");
        assertThat(passkey(ticket2, device.sign(challenge)).statusCode()).isEqualTo(200); // re-rendered, no code
        // a counter that goes backwards (cloned authenticator) is refused
        String challenge2 = field(passkeyPageAfterFailure(ticket2), "data-challenge=\"([^\"]+)\"");
        var cloned = passkey(ticket2, device.sign(challenge2, ORIGIN, 1, SoftwarePasskey.UP_UV));
        assertThat(cloned.statusCode()).isEqualTo(200);
        assertThat(cloned.body()).contains("did not succeed");
        // an assertion made for another origin (phishing page) is refused
        String challenge3 = field(cloned.body(), "data-challenge=\"([^\"]+)\"");
        var phished = passkey(ticket2, device.sign(challenge3, "https://evil.example", 99, SoftwarePasskey.UP_UV));
        assertThat(phished.statusCode()).isEqualTo(200);
        // without user verification (no PIN / biometric) it is refused; that is the 5th failed
        // passkey attempt, so the sign-in is locked like 5 wrong passwords and the ticket is gone
        String challenge4 = field(phished.body(), "data-challenge=\"([^\"]+)\"");
        var noUv = passkey(ticket2, device.sign(challenge4, ORIGIN, 100, (byte) 0x01));
        assertThat(noUv.statusCode()).isEqualTo(302);
        assertThat(location(noUv)).isEqualTo("/idp/error?code=authentication_failed");
        assertThat(signInWithPassword(startPar(verifier + "y"), PASSWORD).statusCode()).isEqualTo(302);
    }

    @Test
    void wrongPasswordNeverReachesThePasskeyStep() throws Exception {
        enrol(new SoftwarePasskey("localhost", ORIGIN));
        var res = signInWithPassword(startPar("v-wrong"), "not-the-password");
        assertThat(res.statusCode()).isEqualTo(302);
        assertThat(location(res)).isEqualTo("/idp/error?code=authentication_failed");
    }

    @Test
    void enrolmentLinksNeedTheInternalCredentialAndWorkOnce() throws Exception {
        var refused = http.send(HttpRequest.newBuilder(url("/idp/internal/staff/" + staffId + "/enrolment"))
            .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(refused.statusCode()).isEqualTo(401);
        SoftwarePasskey device = new SoftwarePasskey("localhost", ORIGIN);
        String token = enrol(device);
        var reuse = http.send(HttpRequest.newBuilder(url("/idp/activate?token=" + token)).GET().build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(reuse.body()).contains("expired or was already used");
    }

    // ------------------------------------------------------------------ helpers

    private String enrol(SoftwarePasskey device) throws Exception {
        var issued = http.send(HttpRequest.newBuilder(url("/idp/internal/staff/" + staffId + "/enrolment"))
            .header("X-FSP-Internal-Credential", INTERNAL).POST(HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(issued.statusCode()).as(issued.body()).isEqualTo(200);
        String link = JSON.readTree(issued.body()).path("url").asString();
        assertThat(link).startsWith(ORIGIN + "/idp/activate?token=");
        String token = link.substring(link.indexOf("token=") + 6);
        var page = http.send(HttpRequest.newBuilder(url("/idp/activate?token=" + token)).GET().build(),
            HttpResponse.BodyHandlers.ofString());
        String challenge = field(page.body(), "data-challenge=\"([^\"]+)\"");
        PasskeyService.Attestation att = device.register(challenge);
        Map<String, String> form = new LinkedHashMap<>();
        form.put("token", token);
        form.put("new_password", PASSWORD);
        form.put("confirm_password", PASSWORD);
        form.put("attestation_object", att.attestationObject());
        form.put("client_data", att.clientDataJson());
        form.put("transports", att.transports());
        form.put("device_label", "test key");
        var done = postForm("/idp/activate", form);
        assertThat(done.body()).as(done.body()).contains("You are enrolled");
        return token;
    }

    private String passkeyPageAfterFailure(String ticket) throws Exception {
        return passkey(ticket, new PasskeyService.Assertion("AA", "AA", "AA", "AA", null)).body();
    }

    private String startPar(String verifier) throws Exception {
        var res = postJson("/idp/par", Map.of("grant_type", "authorization_code", "response_type", "code",
            "code_challenge", B64U.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII))),
            "code_challenge_method", "S256", "redirect_uri", REDIRECT, "scope", "openid", "state", "st-1",
            "client_assertion", assertion()));
        assertThat(res.statusCode()).as(res.body()).isIn(200, 201);
        String requestUri = JSON.readTree(res.body()).path("requestUri").asString();
        // the browser step: /authorize opens the PAR's interaction window, then the hosted login
        var authorize = http.send(HttpRequest.newBuilder(url("/idp/authorize?client_id=" + CLIENT + "&request_uri="
            + URLEncoder.encode(requestUri, StandardCharsets.UTF_8))).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(location(authorize)).startsWith("/idp/login?");
        return requestUri;
    }

    private HttpResponse<String> signInWithPassword(String requestUri, String password) throws Exception {
        return postForm("/idp/authorize/callback", Map.of("request_uri", requestUri, "username", staffName, "password", password));
    }

    private HttpResponse<String> passkey(String ticket, PasskeyService.Assertion a) throws Exception {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("ticket", ticket);
        form.put("credential_id", a.credentialId());
        form.put("client_data", a.clientDataJson());
        form.put("authenticator_data", a.authenticatorData());
        form.put("signature", a.signature());
        return postForm("/idp/passkey/verify", form);
    }

    private HttpResponse<String> par(String clientAssertion) throws Exception {
        return postJson("/idp/par", Map.of("grant_type", "authorization_code", "response_type", "code",
            "code_challenge", "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ", "code_challenge_method", "S256",
            "redirect_uri", REDIRECT, "scope", "openid", "client_assertion", clientAssertion));
    }

    private String assertion() {
        return Es256.sign(new LinkedHashMap<>(Map.of("alg", "ES256", "typ", "JWT", "kid", clientKid)),
            assertionClaims(CLIENT), (ECPrivateKey) clientKey.getPrivate());
    }

    private static Map<String, Object> assertionClaims(String clientId) {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("iss", clientId);
        p.put("sub", clientId);
        p.put("aud", ISSUER);
        p.put("jti", UUID.randomUUID().toString());
        p.put("iat", now);
        p.put("exp", now + 60);
        return p;
    }

    private static String dpopProof(KeyPair key, String htu) {
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("typ", "dpop+jwt");
        h.put("alg", "ES256");
        h.put("jwk", Es256.publicJwk((ECPublicKey) key.getPublic()));
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("htu", htu);
        p.put("htm", "POST");
        p.put("iat", Instant.now().getEpochSecond());
        p.put("jti", UUID.randomUUID().toString());
        return Es256.sign(h, p, (ECPrivateKey) key.getPrivate());
    }

    private static KeyPair ec() throws Exception {
        KeyPairGenerator ec = KeyPairGenerator.getInstance("EC");
        ec.initialize(new ECGenParameterSpec("secp256r1"));
        return ec.generateKeyPair();
    }

    private HttpResponse<String> postJson(String path, Map<String, String> body) throws Exception {
        return postJson(path, body, Map.of());
    }

    private HttpResponse<String> postJson(String path, Map<String, String> body, Map<String, String> headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(url(path)).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        headers.forEach(b::header);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postForm(String path, Map<String, String> form) throws Exception {
        StringBuilder s = new StringBuilder();
        form.forEach((k, v) -> s.append(s.isEmpty() ? "" : "&").append(k).append('=')
            .append(URLEncoder.encode(v == null ? "" : v, StandardCharsets.UTF_8)));
        return http.send(HttpRequest.newBuilder(url(path)).header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(s.toString())).build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI url(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static String location(HttpResponse<?> res) {
        return res.headers().firstValue("Location").orElse("");
    }

    private static String field(String html, String regex) {
        Matcher m = Pattern.compile(regex).matcher(html);
        assertThat(m.find()).as("no " + regex + " in page:\n" + html).isTrue();
        return m.group(1);
    }

    private static String query(URI uri, String name) {
        for (String kv : uri.getRawQuery().split("&")) {
            if (kv.startsWith(name + "=")) return java.net.URLDecoder.decode(kv.substring(name.length() + 1), StandardCharsets.UTF_8);
        }
        throw new AssertionError(name + " missing in " + uri);
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n" + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
            .encodeToString(der) + "\n-----END " + type + "-----\n";
    }

    private static Path repoFile(String relative) {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            Path candidate = dir.resolve(relative);
            if (Files.isRegularFile(candidate)) return candidate;
            dir = dir.getParent();
        }
        throw new IllegalStateException(relative + " not found");
    }

}
