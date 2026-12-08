import java.util.jar.Manifest
import java.util.zip.ZipFile

dependencies {
    implementation(project(":shared"))
    implementation(project(":core-kernel"))

    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    // F-12 email channel (V29) — JavaMailSender/SMTP transport, the one accepted notify dependency
    implementation("org.springframework.boot:spring-boot-starter-mail")

    implementation("org.flywaydb:flyway-core")
    implementation("org.flywaydb:flyway-database-postgresql")
    // Boot 4 modularization: the Flyway AUTO-CONFIGURATION lives in this jar (raw flyway-core doesn't trigger it)
    implementation("org.springframework.boot:spring-boot-flyway")
    runtimeOnly("org.postgresql:postgresql")


    // Cryptography for audit hashes / tokens
    implementation("org.bouncycastle:bcprov-jdk18on:1.87")

    // Lombok: @Slf4j only (AGENTS.md §2b/§2c) — BOM-managed version
    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")

    // spring-boot-starter-test is inherited from the root build (JUnit 5, Mockito, AssertJ)
    // #21 Phase 1 proof: least-privilege roles checked against a real Postgres (LeastPrivilegeRolesTest)
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
}

// #21 Phase 3.5 (ADR-0001 §2.6): the plane is fixed at build time. The jar says which plane it is
// (manifest FSP-Plane + META-INF/fsp-plane, read by PlaneGuard at start-up), and `check` proves the
// boot jar carries none of the other plane's code.
tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    manifest { attributes("FSP-Plane" to "engagement") }
}
val verifyPlaneJar by tasks.registering {
    description = "Fails if the engagement boot jar holds code of the other trust plane."
    group = "verification"
    val jar = tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar").flatMap { it.archiveFile }
    inputs.file(jar)
    doLast {
        val forbidden = listOf("BOOT-INF/classes/com/fsp/core/ledger/", "BOOT-INF/classes/com/fsp/core/journal/", "BOOT-INF/classes/com/fsp/core/billing/", "BOOT-INF/classes/com/fsp/core/orders/", "BOOT-INF/classes/com/fsp/core/backoffice/", "BOOT-INF/classes/com/fsp/core/BackOfficeApplication", "BOOT-INF/lib/core-backoffice", "BOOT-INF/lib/tigerbeetle")
        ZipFile(jar.get().asFile).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            val leaked = names.filter { n -> forbidden.any { n.startsWith(it) } }
            if (leaked.isNotEmpty()) throw GradleException("engagement jar holds the other plane's code: " + leaked.take(10))
            val marker = zip.getEntry("META-INF/fsp-plane")
                ?: throw GradleException("engagement jar has no META-INF/fsp-plane marker")
            val built = zip.getInputStream(marker).use { String(it.readAllBytes()).trim() }
            if (built != "engagement") throw GradleException("engagement jar is marked '$built'")
            val manifest = zip.getInputStream(zip.getEntry("META-INF/MANIFEST.MF")).use { Manifest(it) }
            if (manifest.mainAttributes.getValue("FSP-Plane") != "engagement") throw GradleException("engagement jar manifest lacks FSP-Plane: engagement")
            logger.lifecycle("plane jar ok: engagement, ${names.size} entries, none of the other plane's")
        }
    }
}
tasks.named("check") { dependsOn(verifyPlaneJar) }
