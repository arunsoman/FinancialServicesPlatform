import java.util.jar.Manifest
import java.util.zip.ZipFile

// #21 Phase 3 (ADR-0001 §8.2): the Back Office trust plane as its own service. Money only:
// ledger, journals, books, bank accounts, invoices, SKU orders. It shares only core-kernel with the
// Engagement service; nothing here may depend on :core (the jar-content test proves the reverse).
dependencies {
    implementation(project(":shared"))
    implementation(project(":core-kernel"))

    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    runtimeOnly("org.postgresql:postgresql")

    // TigerBeetle client (must match server 0.17.9) — the Back Office is the only core service with one
    implementation("com.tigerbeetle:tigerbeetle-java:0.17.9")

    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")

    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.flywaydb:flyway-core")
    testImplementation("org.flywaydb:flyway-database-postgresql")
}

// The Back Office runs no migrations: the schema owner migrates the shared `fsp` database from core's
// Flyway until Phase 6 gives the Back Office its own cluster. Tests read those migrations from :core.
tasks.withType<Test> {
    systemProperty("fsp.migrations", rootProject.file("core/src/main/resources/db").absolutePath)
}

// #21 Phase 3.5 (ADR-0001 §2.6): the plane is fixed at build time. The jar says which plane it is
// (manifest FSP-Plane + META-INF/fsp-plane, read by PlaneGuard at start-up), and `check` proves the
// boot jar carries none of the other plane's code.
tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    manifest { attributes("FSP-Plane" to "backoffice") }
}
val verifyPlaneJar by tasks.registering {
    description = "Fails if the backoffice boot jar holds code of the other trust plane."
    group = "verification"
    val jar = tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar").flatMap { it.archiveFile }
    inputs.file(jar)
    doLast {
        val forbidden = listOf("BOOT-INF/classes/com/fsp/core/actas/", "BOOT-INF/classes/com/fsp/core/config/", "BOOT-INF/classes/com/fsp/core/customer/", "BOOT-INF/classes/com/fsp/core/identity/", "BOOT-INF/classes/com/fsp/core/notify/", "BOOT-INF/classes/com/fsp/core/orgunit/", "BOOT-INF/classes/com/fsp/core/plugin/", "BOOT-INF/classes/com/fsp/core/rbac/", "BOOT-INF/classes/com/fsp/core/tenant/", "BOOT-INF/classes/com/fsp/core/ui/", "BOOT-INF/classes/com/fsp/core/CoreApplication", "BOOT-INF/lib/core-0", "BOOT-INF/classes/db/migration/")
        ZipFile(jar.get().asFile).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            val leaked = names.filter { n -> forbidden.any { n.startsWith(it) } }
            if (leaked.isNotEmpty()) throw GradleException("backoffice jar holds the other plane's code: " + leaked.take(10))
            val marker = zip.getEntry("META-INF/fsp-plane")
                ?: throw GradleException("backoffice jar has no META-INF/fsp-plane marker")
            val built = zip.getInputStream(marker).use { String(it.readAllBytes()).trim() }
            if (built != "backoffice") throw GradleException("backoffice jar is marked '$built'")
            val manifest = zip.getInputStream(zip.getEntry("META-INF/MANIFEST.MF")).use { Manifest(it) }
            if (manifest.mainAttributes.getValue("FSP-Plane") != "backoffice") throw GradleException("backoffice jar manifest lacks FSP-Plane: backoffice")
            logger.lifecycle("plane jar ok: backoffice, ${names.size} entries, none of the other plane's")
        }
    }
}
tasks.named("check") { dependsOn(verifyPlaneJar) }
