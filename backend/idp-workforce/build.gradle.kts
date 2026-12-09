import java.util.jar.Manifest
import java.util.zip.ZipFile

// #21 Phase 4a (ADR-0001 §8.5): idp-workforce, the staff sign-in desk. The SAME IdP code as :idp,
// compiled from the same sources, with its own resources: plane marker `backoffice`, its own
// configuration (issuer, signing key, database role, schema idp_workforce), passkeys required.
// "Same code, build-time plane" (#21 §4): no runtime switch can turn one into the other.
sourceSets {
    main {
        java.srcDir("../idp/src/main/java")
    }
}

dependencies {
    implementation("tools.jackson.core:jackson-databind")
    implementation(project(":shared"))
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.security:spring-security-crypto")
    implementation("com.webauthn4j:webauthn4j-core:0.32.1.RELEASE")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.flywaydb:flyway-core")
    testImplementation("org.flywaydb:flyway-database-postgresql")
}

tasks.withType<Test> {
    systemProperty("fsp.repo", rootProject.projectDir.parentFile.absolutePath)
    // the migrations core applies (idp-workforce runs none; its schema idp_workforce is V48)
    systemProperty("fsp.migrations", rootProject.file("core/src/main/resources/db").absolutePath)
}

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    manifest { attributes("FSP-Plane" to "backoffice") }
}
val verifyPlaneJar by tasks.registering {
    description = "Fails if the idp-workforce boot jar is not marked as the staff (backoffice) plane exactly once."
    group = "verification"
    val jar = tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar").flatMap { it.archiveFile }
    inputs.file(jar)
    doLast {
        ZipFile(jar.get().asFile).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            val markers = names.filter { it.endsWith("META-INF/fsp-plane") }
            if (markers != listOf("META-INF/fsp-plane")) throw GradleException("idp-workforce jar plane markers: $markers")
            val built = zip.getInputStream(zip.getEntry("META-INF/fsp-plane")).use { String(it.readAllBytes()).trim() }
            if (built != "backoffice") throw GradleException("idp-workforce jar is marked '$built'")
            val manifest = zip.getInputStream(zip.getEntry("META-INF/MANIFEST.MF")).use { Manifest(it) }
            if (manifest.mainAttributes.getValue("FSP-Plane") != "backoffice") throw GradleException("idp-workforce manifest lacks FSP-Plane: backoffice")
            val leaked = names.filter { it.startsWith("BOOT-INF/lib/idp-0") || it.startsWith("BOOT-INF/classes/db/") }
            if (leaked.isNotEmpty()) throw GradleException("idp-workforce jar holds customer-IdP artefacts: $leaked")
            logger.lifecycle("plane jar ok: idp-workforce (backoffice), ${names.size} entries")
        }
    }
}
tasks.named("check") { dependsOn(verifyPlaneJar) }
