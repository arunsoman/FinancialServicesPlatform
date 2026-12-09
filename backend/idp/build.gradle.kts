dependencies {
    implementation("tools.jackson.core:jackson-databind")
    implementation(project(":shared"))
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.security:spring-security-crypto")
    // WebAuthn (passkeys) for the staff build, idp-workforce (#21 Phase 4a). Jackson 3 based.
    implementation("com.webauthn4j:webauthn4j-core:0.32.1.RELEASE")
    runtimeOnly("org.postgresql:postgresql")
}

// #21 Phase 4 (ADR-0001 §8.5): this module is the CUSTOMER IdP (org users, customers). The same
// sources are built a second time as :idp-workforce, the staff IdP. The plane is baked into the jar
// (META-INF/fsp-plane + manifest FSP-Plane) and read by IdpPlane at start-up.
tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    manifest { attributes("FSP-Plane" to "engagement") }
}
