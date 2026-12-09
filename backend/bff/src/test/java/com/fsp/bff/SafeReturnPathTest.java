package com.fsp.bff;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** After sign-in the BFF lands on an app path of its own SPA origin, never on another site. */
class SafeReturnPathTest {

    @Test
    void appPathsAreKept() {
        assertThat(BffSessionController.safeReturnPath("/admin")).isEqualTo("/admin");
        assertThat(BffSessionController.safeReturnPath("/merchant/orders?x=1#y")).isEqualTo("/merchant/orders?x=1#y");
    }

    @Test
    void otherSitesAndTricksLandOnTheHomePath() {
        for (String evil : new String[] {"https://evil.example/x", "http://evil.example", "//evil.example/x",
                "/\\evil.example", "\\\\evil.example", "javascript:alert(1)", "evil.example", "/ok\r\nSet-Cookie: x",
                "", null}) {
            assertThat(BffSessionController.safeReturnPath(evil)).as(String.valueOf(evil)).isEqualTo("/");
        }
    }
}
