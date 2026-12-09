package com.fsp.idp;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * #21 Phase 4a: the customer IdP (this module's marker: engagement) never signs in platform staff,
 * even with the right password; staff sign in only at idp-workforce with a passkey.
 */
class CustomerDeskRefusesStaffTest {

    static final String PASSWORD = "Right-password-1";
    final PPersonRepository persons = mock(PPersonRepository.class);
    final PTenantRepository tenants = mock(PTenantRepository.class);
    final IdpConfigRepository configs = mock(IdpConfigRepository.class);
    IdpTokenService service;

    @BeforeEach
    void setUp() throws Exception {
        Path key = Files.createTempFile("idp-signing", ".pem");
        KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA");
        rsa.initialize(2048);
        Files.writeString(key, "-----BEGIN " + "PRIVATE KEY-----\n" // generated per run; split so scanners see no key
            + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(rsa.generateKeyPair().getPrivate().getEncoded())
            + "\n-----END " + "PRIVATE KEY-----\n");
        IdpProperties props = new IdpProperties();
        props.setSigningKeyPath(key.toString());
        when(configs.findByTenantId(any())).thenReturn(Optional.empty());
        service = new IdpTokenService(persons, tenants, configs, mock(IdpAuthService.class), mock(JdbcTemplate.class),
            props, new LoginThrottle(), mock(RefreshTokens.class), new ClientAuthenticator(props));
    }

    @Test
    void thisBuildIsTheCustomerDesk() {
        assertThat(IdpPlane.current()).isEqualTo(IdpPlane.CUSTOMER);
    }

    @Test
    void platformStaffAreRefusedEvenWithTheRightPassword() {
        person("platform-admin", tenant(null));
        assertThatThrownBy(() -> service.grantPassword(new IdpDtos.TokenGrant("password", "platform-admin", PASSWORD, "fsp-bff", null)))
            .isInstanceOfSatisfying(IdpProblemException.class, e -> {
                assertThat(e.problem().code()).isEqualTo("STAFF_SIGN_IN_ELSEWHERE");
                assertThat(e.problem().status()).isEqualTo(403);
            });
    }

    @Test
    void staffWhoMustChangePasswordAreRefusedBeforeAnyPasswordChangeStep() {
        PPerson p = person("platform-admin", tenant(null));
        p.mustChangePassword = true;
        assertThatThrownBy(() -> service.grantPassword(new IdpDtos.TokenGrant("password", "platform-admin", PASSWORD, "fsp-bff", null)))
            .isInstanceOfSatisfying(IdpProblemException.class,
                e -> assertThat(e.problem().code()).isEqualTo("STAFF_SIGN_IN_ELSEWHERE"));
    }

    @Test
    void orgUsersStillGetPastTheDeskCheck() {
        PPerson p = person("org-user", tenant(UUID.randomUUID()));
        p.mustChangePassword = true; // the first step after the desk check
        assertThatThrownBy(() -> service.grantPassword(new IdpDtos.TokenGrant("password", "org-user", PASSWORD, "fsp-bff", null)))
            .isInstanceOfSatisfying(IdpProblemException.class,
                e -> assertThat(e.problem().code()).isEqualTo("PASSWORD_CHANGE_REQUIRED"));
    }

    private PTenant tenant(UUID parent) {
        PTenant t = new PTenant();
        t.id = UUID.randomUUID();
        t.parentTenantId = parent;
        t.status = "ACTIVE";
        t.type = parent == null ? "PLATFORM" : "ORG";
        t.legalName = "T";
        when(tenants.findById(t.id)).thenReturn(Optional.of(t));
        return t;
    }

    private PPerson person(String username, PTenant tenant) {
        PPerson p = new PPerson();
        p.id = UUID.randomUUID();
        p.tenantId = tenant.id;
        p.username = username;
        p.fullName = username;
        p.status = "ACTIVE";
        p.passwordHash = new BCryptPasswordEncoder().encode(PASSWORD);
        when(persons.findByUsername(username)).thenReturn(Optional.of(p));
        return p;
    }
}
