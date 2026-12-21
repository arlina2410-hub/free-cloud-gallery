# FCG Dependency and Licence Inventory (P1.1)

Recorded: 2026-12-21. Source of versions: `gradle/libs.versions.toml` and module
`build.gradle.kts` files. This is a direct-dependency engineering register, not a legal audit or a
complete transitive notice file. Licence identifications below are from the upstream projects'
well-known licence metadata; no automated licence-scanning tool (e.g. a full SPDX report over all
transitive artifacts) was run in this environment. Phase 3 / owner review should verify transitive
notices before distribution.

## Direct dependencies

| Artifact / plugin | Version | Used by | Purpose | Licence | Shipped in app artifact? |
|---|---|---|---|---|---|
| Android Gradle Plugin (`com.android.application`, `com.android.library`) | 9.5.3 | build only | Android build tooling | Apache-2.0 | No |
| Kotlin Gradle plugin (`org.jetbrains.kotlin.jvm`) | 2.5.0 | build + runtime | Kotlin compilation/runtime | Apache-2.0 | Kotlin stdlib is runtime |
| KSP plugin (`com.google.devtools.ksp`) | 2.3.15 | build only | Room annotation processing | Apache-2.0 | No |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core` | 1.11.0 | core modules | Structured concurrency, streams | Apache-2.0 | Yes |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.11.0 | `:core:data`, `:app` | Main dispatcher support | Apache-2.0 | Yes |
| `androidx.room:room-runtime` / `room-ktx` | 2.8.5 | `:core:database` | Local SQLite persistence + coroutines/Flow | Apache-2.0 | Yes |
| `androidx.room:room-compiler` | 2.8.5 | `:core:database` (KSP/build only) | Room code generation | Apache-2.0 | No |
| `androidx.work:work-runtime-ktx` | 2.12.0 | `:core:work`, `:app` | Persistent background work scheduling | Apache-2.0 | Yes |
| `androidx.exifinterface:exifinterface` | 1.4.2 | `:core:media` | EXIF metadata reading | Apache-2.0 | Yes |
| AndroidX Startup (transitive via WorkManager) | resolved transitively | `:app` runtime | App startup provider used by WorkManager | Apache-2.0 | Yes |

## Test-only dependencies (not shipped in the app APK)

| Artifact | Version | Used by | Purpose | Licence |
|---|---|---|---|---|
| `junit:junit` | 4.13.2 | all test suites | JUnit 4 test runner | Eclipse Public License 1.0 |
| `com.google.truth:truth` | 1.4.4 | all test suites | Fluent assertions | Apache-2.0 |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test` | 1.11.0 | model/data/media/work tests | Deterministic coroutine tests | Apache-2.0 |
| `org.robolectric:robolectric` | 4.18.1 | database/data/media/work tests | Android framework unit-test runtime | MIT |
| `androidx.test:core` | 1.7.0 | Android unit tests | ApplicationProvider and test utilities | Apache-2.0 |
| `androidx.test.ext:junit` | 1.3.0 | Android unit tests | AndroidX JUnit integration | Apache-2.0 |
| `androidx.room:room-testing` | 2.8.5 | `:core:database` tests (declared) | Room test utilities | Apache-2.0 |
| `androidx.work:work-testing` | 2.12.0 | `:core:work` tests | WorkManager test harness | Apache-2.0 |

`androidx.test:runner` and `androidx.test:rules` are declared in the version catalog as candidates
for future instrumentation tests; no instrumentation test source or runner configuration was added
in P1.1.

## Transitive dependencies (not individually audited)

The resolved Android runtime classpath additionally includes AndroidX libraries pulled by Room,
WorkManager, ExifInterface, Lifecycle, Core, Annotation, Collection, Concurrent Futures, SQLite,
Startup, Kotlin stdlib, and coroutines. WorkManager also contributes library manifest permissions
(`WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, `FOREGROUND_SERVICE`) and system components to the merged
app manifest; these are recorded for Phase 3 permission/component review. These are generally
Apache-2.0 AndroidX/Kotlin artifacts;
the test classpath additionally includes Truth/Guava/Checker/ErrorProne annotations, Robolectric's
bytecode/test dependencies (including ASM, Guava, and JUnit-related libraries), and JUnit/Hamcrest.
Exact resolved graphs can be inspected with `./gradlew :app:dependencies --configuration
debugRuntimeClasspath` and the corresponding test classpaths in a network-enabled build. No
licence with distribution obligations (copyleft/AGPL/SSPL/commercial/paid) was intentionally added
to the runtime classpath. JUnit 4's EPL-1.0 is test-only and not bundled in the application.

## Explicitly rejected / deferred dependencies

| Candidate | Status | Reason |
|---|---|---|
| TDLib / Telegram client library / Bot API SDK | **Not added — blocked** | OD-01/OD-02 and Telegram API terms compliance are unresolved; no live adapter or credentials authorized |
| Any Chitralaya CloudGallery code or assets | **Not used** | GPL-3.0 vs Apache-2.0/F-Droid licence discrepancy unresolved (see P1.0 §8) |
| Hilt/Dagger, Compose, Media3, appcompat/biometric UI stack | **Not added in P1.1** | Belong to future approved UI/architecture decisions; fail-closed auth boundary is provided without them |
| Ads, analytics, telemetry, crash reporting, paid/hosted SDKs | **Not added** | Explicitly prohibited without owner approval |
| Destructive Room fallback (`fallbackToDestructiveMigration`) | **Not used** | Would violate data-preservation requirements |

## Supply-chain / build hygiene notes

- Gradle wrapper version is pinned in `gradle/wrapper/gradle-wrapper.properties`; all dependency
  versions are centralized in `gradle/libs.versions.toml`.
- Repository configuration uses `FAIL_ON_PROJECT_REPOS` and only `google()` + `mavenCentral()`;
  dependency verification/locking metadata is not configured yet (follow-up for Phase 3/supply
  chain hardening).
- CI uses `gradle/actions/setup-gradle@v6.5.0` with `cache-provider: basic` (the MIT-licensed
  GitHub Actions cache wrapper) and no external build-scan or Dependency Graph submission.
- No secret, token, API hash, signing keystore, `local.properties`, or personal media is tracked
  or needed by the build; `.gitignore` excludes build output, local configuration, and key/secret
  files.
