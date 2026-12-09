package com.fsp.idp;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "fsp.idp")
public final class IdpProperties {
    private String issuer = "https://idp.fsp.local";
    private long accessTokenTtlSeconds = 900;
    /** Refresh token lifetime — at most the BFF's absolute session (8 h); revoked earlier at logout. */
    private long refreshTokenTtlSeconds = 28800;
    private String signingKeyPath = "../infrastructure/pki/dev/idp-signing.pem";
    // Red-team P0 fix: NO in-code default — deny-all until the operator injects the secret
    // via env (FSP_INTERNAL_CREDENTIAL_IDP); only the gateway's /idp/policy hop uses it.
    private String internalCredential = "";
    /** Portal origin the reset mail points at (V30 auth-plane); SPA hosts the reset form. */
    private String resetUrlBase = "http://localhost:5173";

    /** V36: public origin (the gateway) the hosted activation page is reached at. */
    private String publicBaseUrl = "http://localhost:8090";

    public String getPublicBaseUrl() { return publicBaseUrl; }
    public void setPublicBaseUrl(String v) { this.publicBaseUrl = v; }
    public String getIssuer() { return issuer; }
    public void setIssuer(String issuer) { this.issuer = issuer; }
    public long getAccessTokenTtlSeconds() { return accessTokenTtlSeconds; }
    public long getRefreshTokenTtlSeconds() { return refreshTokenTtlSeconds; }
    public void setRefreshTokenTtlSeconds(long v) { this.refreshTokenTtlSeconds = v; }
    public void setAccessTokenTtlSeconds(long v) { this.accessTokenTtlSeconds = v; }
    public String getSigningKeyPath() { return signingKeyPath; }
    public void setSigningKeyPath(String p) { this.signingKeyPath = p; }
    public String getInternalCredential() { return internalCredential; }
    public void setInternalCredential(String c) { this.internalCredential = c; }
    public String getResetUrlBase() { return resetUrlBase; }
    public void setResetUrlBase(String v) { this.resetUrlBase = v; }

    // ---- #21 Phase 4a: one IdP per plane (the staff build sets all of these) ----

    /** Audience of the access tokens this IdP issues. Staff: {@code fsp-staff-api}. */
    private String audience = com.fsp.shared.JwtService.DEFAULT_AUDIENCE;
    /** Key id of the signing key in the JWKS; each IdP has its own. */
    private String signingKeyId = com.fsp.shared.JwtService.KID;
    /** Staff build: JSON file with the ONLY sign-in clients it accepts, each with its public JWKS
     *  ({"clients":[{"clientId":"fsp-bff-backoffice","jwks":{"keys":[...]}}]}). Provided by the deploy. */
    private String registeredClientsFile = "";
    private final Passkey passkey = new Passkey();

    public String getAudience() { return audience; }
    public void setAudience(String v) { this.audience = v; }
    public String getSigningKeyId() { return signingKeyId; }
    public void setSigningKeyId(String v) { this.signingKeyId = v; }
    public String getRegisteredClientsFile() { return registeredClientsFile; }
    public void setRegisteredClientsFile(String v) { this.registeredClientsFile = v; }
    public Passkey getPasskey() { return passkey; }

    /** WebAuthn relying party (staff build only). */
    public static final class Passkey {
        /** Relying-party id: the registrable domain of the sign-in page, e.g. {@code stage.afriqpay.com}. */
        private String rpId = "localhost";
        private String rpName = "FSP Back Office";
        /** Exact origins the sign-in page is served from (comma-separated). */
        private String origins = "http://localhost:8190";
        /** Seconds a sign-in or enrolment challenge stays valid. */
        private long challengeSeconds = 300;

        public String getRpId() { return rpId; }
        public void setRpId(String v) { this.rpId = v; }
        public String getRpName() { return rpName; }
        public void setRpName(String v) { this.rpName = v; }
        public String getOrigins() { return origins; }
        public void setOrigins(String v) { this.origins = v; }
        public long getChallengeSeconds() { return challengeSeconds; }
        public void setChallengeSeconds(long v) { this.challengeSeconds = v; }
    }
}
