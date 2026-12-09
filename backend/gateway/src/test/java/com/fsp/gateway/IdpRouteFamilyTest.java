package com.fsp.gateway;

import org.junit.jupiter.api.Test;

import static com.fsp.gateway.ForwardFilterConfig.ForwardFilter.idpRoute;
import static org.assertj.core.api.Assertions.assertThat;

/** The hosted IdP pages work through the gateway, every step of them, and nothing internal does. */
class IdpRouteFamilyTest {

    @Test
    void everyHostedSignInStepIsForwarded() {
        for (String p : new String[] {"/idp/par", "/idp/authorize", "/idp/login", "/idp/authorize/callback",
                "/idp/submit-once.js", "/idp/password/complete", "/idp/mfa/verify", "/idp/error", "/idp/token",
                "/idp/activate", "/idp/.well-known/openid-configuration"}) {
            assertThat(idpRoute(p)).as(p).isTrue();
        }
    }

    @Test
    void theStaffDeskPasskeyStepIsForwarded() {
        assertThat(idpRoute("/idp/passkey.js")).isTrue();
        assertThat(idpRoute("/idp/passkey/verify")).isTrue();
    }

    @Test
    void internalHopsAndUnknownPathsAreNot() {
        for (String p : new String[] {"/idp/internal/staff/x/enrolment", "/idp/internal/activation/x",
                "/idp/internal/clients", "/idp/password/reset-request", "/idp/mfa", "/idp/passkey", "/idp/"}) {
            assertThat(idpRoute(p)).as(p).isFalse();
        }
    }
}
