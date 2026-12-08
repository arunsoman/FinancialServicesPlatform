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
