plugins {
    java
    id("org.springframework.boot") version "4.0.9" apply false
    id("io.spring.dependency-management") version "1.1.7" apply false
}

allprojects {
    group = "com.fsp"
    version = "0.0.1-SNAPSHOT"

    repositories {
        mavenCentral()
        maven { url = uri("https://repo.spring.io/milestone") }
    }
}

subprojects {
    apply(plugin = "java")
    // Aggregator/container projects (e.g. ':plugins' — the parent of 'plugins:kyc',
    // implicitly registered by settings.gradle.kts) have no sources and must NOT get the
    // Spring Boot plugin: its bootJar task would fail with "mainClass could not be resolved",
    // breaking a plain ./gradlew build on the root project (seen 2026-11-19).
    val isSourceProject = projectDir.resolve("src/main/java").isDirectory
    if (isSourceProject) {
        apply(plugin = "org.springframework.boot")
        apply(plugin = "io.spring.dependency-management")
        // Jackson 3, latest release (owner, 2026-12-09) — ahead of Boot 4.0.9's managed 3.1.x.
        // Our code uses no Jackson 2 (com.fasterxml.jackson.databind); jackson-annotations keeps its
        // com.fasterxml.jackson.annotation package in Jackson 3 by design.
        extra["jackson-bom.version"] = "3.3.0"
        // Only Flyway still needs Jackson 2 (its own config parsing). Kept on the matching latest 2.x
        // so jackson-annotations resolves to 2.23 — the version Jackson 3.3.0 declares.
        extra["jackson-2-bom.version"] = "2.23.0"
        // Tomcat 11.0.27 (Boot 4.0.9/4.0.10) has critical CVE-2026-116561 / CVE-2026-118028, fixed in
        // 11.0.29; the image scan (grype --fail-on critical) blocks it. Drop once Boot manages >= 11.0.29.
        extra["tomcat.version"] = "11.0.30"
    }

    java {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(25))
        }
    }

    dependencies {
        implementation("org.slf4j:slf4j-api")
        implementation("org.projectlombok:lombok")
        annotationProcessor("org.projectlombok:lombok")
        testImplementation("org.springframework.boot:spring-boot-starter-test")
    }

    tasks.withType<JavaCompile> {
        options.release = 25
        // Spring MVC param-name discovery (path variables by name) requires -parameters in the bytecode:
        options.compilerArgs.add("-parameters")
        // JDK 23+ disables implicit annotation processing — Lombok (@Slf4j, AGENTS.md §2c) needs this:
        options.compilerArgs.add("-proc:full")
    }

    tasks.withType<Test> {
        useJUnitPlatform()
    }}