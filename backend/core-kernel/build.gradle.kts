plugins {
    `java-library`
}

// #21 Phase 3 (ADR-0001 §8.2): platform plumbing shared by both trust planes — actor admission,
// the operation catalog, audit, outbox, idempotency, the approval framework and plane events.
// It holds no plane data and imports no plane code: each app (core = Engagement,
// core-backoffice = Back Office) supplies the Pdp / ApprovalPeople / ApprovalNotifier beans.
dependencies {
    api("org.springframework.boot:spring-boot-starter-web")
    api("org.springframework.boot:spring-boot-starter-data-jpa")
    api("org.springframework.boot:spring-boot-starter-validation")
    api("tools.jackson.core:jackson-databind")

    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")
}

// A plain library: no application class, so no bootJar (same as :shared).
tasks {
    bootJar { enabled = false }
    jar { enabled = true }
}
