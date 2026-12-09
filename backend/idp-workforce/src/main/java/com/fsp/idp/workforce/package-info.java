/**
 * idp-workforce (#21 Phase 4a, ADR-0001 §8.5): the staff sign-in desk.
 *
 * <p>Deliberately empty. This module compiles the SAME sources as {@code :idp} (see
 * {@code build.gradle.kts}); what makes it the staff IdP is only what is baked into its jar:
 * the plane marker {@code META-INF/fsp-plane = backoffice} and its own {@code application.yml}
 * (issuer, signing key, audience, database role, schema {@code idp_workforce}, passkey relying
 * party). Put no code here: staff-only behaviour lives in the shared sources behind
 * {@code IdpPlane.current().workforce()}, so both builds are reviewed and tested as one codebase.
 */
package com.fsp.idp.workforce;
