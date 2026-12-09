package com.fsp.idp;

import com.fsp.shared.JwtService;
import com.fsp.shared.PkiKeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * One shared JwtService bean for the IdP (PAR client-assertion validation and
 * token issuance use the same RS256 key + issuer). Built from IdpProperties the
 * same way IdpTokenService resolves its signing key.
 */
@Configuration
public class IdpJwtBeanConfig {

    @Bean
    public JwtService jwtService(IdpProperties props) {
        JwtService jwt = new JwtService(resolveSigningKey(props.getSigningKeyPath()), props.getIssuer(), props.getSigningKeyId());
        if (!jwt.canSign()) {
            throw new IllegalStateException("idp_signing_key_missing run 'make pki' (" + devKeyFile() + ")");
        }
        return jwt;
    }

    /** Signing key lookup via the shared relative-only PkiKeyResolver (launcher-cwd-independent).
     *  The dev fallback file follows the plane: the staff IdP can never fall back to the customer
     *  IdP's key (#21 Phase 4a: each IdP has its own keys). */
    static java.nio.file.Path resolveSigningKey(String configured) {
        return PkiKeyResolver.resolve(configured, devKeyFile());
    }

    static String devKeyFile() {
        return IdpPlane.current().workforce() ? "idp-workforce-signing.pem" : "idp-signing.pem";
    }
}