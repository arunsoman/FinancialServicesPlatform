package com.fsp.idp;

import com.webauthn4j.converter.AttestationObjectConverter;
import com.webauthn4j.converter.AuthenticatorDataConverter;
import com.webauthn4j.converter.util.ObjectConverter;
import com.webauthn4j.data.attestation.AttestationObject;
import com.webauthn4j.data.attestation.authenticator.AAGUID;
import com.webauthn4j.data.attestation.authenticator.AttestedCredentialData;
import com.webauthn4j.data.attestation.authenticator.AuthenticatorData;
import com.webauthn4j.data.attestation.authenticator.EC2COSEKey;
import com.webauthn4j.data.attestation.statement.COSEAlgorithmIdentifier;
import com.webauthn4j.data.attestation.statement.NoneAttestationStatement;
import com.webauthn4j.data.extension.authenticator.AuthenticationExtensionAuthenticatorOutput;
import com.webauthn4j.data.extension.authenticator.RegistrationExtensionAuthenticatorOutput;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

/** A software WebAuthn authenticator (P-256, "none" attestation) for tests: what a security key does. */
final class SoftwarePasskey {

    static final byte UP_UV = (byte) (AuthenticatorData.BIT_UP | AuthenticatorData.BIT_UV);
    private static final ObjectConverter OC = new ObjectConverter();
    private static final Base64.Encoder B64U = Base64.getUrlEncoder().withoutPadding();

    private final KeyPair key;
    final byte[] credentialId = new byte[32];
    private final String rpId;
    private final String origin;
    private long counter;

    SoftwarePasskey(String rpId, String origin) {
        this.rpId = rpId;
        this.origin = origin;
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
            kpg.initialize(new ECGenParameterSpec("secp256r1"));
            key = kpg.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        new SecureRandom().nextBytes(credentialId);
    }

    PasskeyService.Attestation register(String challenge) {
        AttestedCredentialData acd = new AttestedCredentialData(AAGUID.ZERO, credentialId,
            EC2COSEKey.create((ECPublicKey) key.getPublic(), COSEAlgorithmIdentifier.ES256));
        AuthenticatorData<RegistrationExtensionAuthenticatorOutput> ad = new AuthenticatorData<>(
            sha256(rpId.getBytes(StandardCharsets.UTF_8)), (byte) (UP_UV | AuthenticatorData.BIT_AT), 0, acd);
        byte[] ao = new AttestationObjectConverter(OC).convertToBytes(new AttestationObject(ad, new NoneAttestationStatement()));
        return new PasskeyService.Attestation(B64U.encodeToString(ao),
            B64U.encodeToString(clientData("webauthn.create", challenge, origin)), "usb");
    }

    PasskeyService.Assertion sign(String challenge) {
        return sign(challenge, origin, ++counter, UP_UV);
    }

    PasskeyService.Assertion sign(String challenge, String fromOrigin, long count, byte flags) {
        AuthenticatorData<AuthenticationExtensionAuthenticatorOutput> ad = new AuthenticatorData<>(
            sha256(rpId.getBytes(StandardCharsets.UTF_8)), flags, count, (AttestedCredentialData) null);
        byte[] adBytes = new AuthenticatorDataConverter(OC).convert(ad);
        byte[] cd = clientData("webauthn.get", challenge, fromOrigin);
        try {
            Signature s = Signature.getInstance("SHA256withECDSA");
            s.initSign(key.getPrivate());
            s.update(adBytes);
            s.update(sha256(cd));
            return new PasskeyService.Assertion(B64U.encodeToString(credentialId), B64U.encodeToString(cd),
                B64U.encodeToString(adBytes), B64U.encodeToString(s.sign()), null);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] clientData(String type, String challenge, String origin) {
        return ("{\"type\":\"" + type + "\",\"challenge\":\"" + challenge + "\",\"origin\":\"" + origin
            + "\",\"crossOrigin\":false}").getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] sha256(byte[] in) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(in);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
