# Auto-generated — Gradle project dependencies (parsed from build.gradle.kts).

```mermaid
flowchart LR
    core["core "]
    core --> shared
    core --> core-kernel
    core-kernel["core-kernel "]
    core-backoffice["core-backoffice "]
    core-backoffice --> shared
    core-backoffice --> core-kernel
    idp["idp "]
    idp --> shared
    gateway["gateway "]
    gateway --> shared
    bff["bff "]
    bff --> shared
    shared["shared "]
    p-kyc["plugins/kyc "]
    p-kyc --> shared
```
