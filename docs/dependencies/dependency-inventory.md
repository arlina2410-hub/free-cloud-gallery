# FCG Dependency and Licence Inventory (Phase 1 + P2.1 frontend)

Recorded: 2026-12-21; updated 2026-12-22 for the Phase 1 TDLib adapter and again 2026-12-22 for the
owner-approved Phase 2 P2.1 frontend stack (Compose/M3, Navigation, Lifecycle, Coil, Media3 and
Compose UI test libraries; see `reports/phase-2-frontend/P2.0-PLANNING-REPORT.md` §12.2 and the
owner's P2.1 authorization). Source of versions:
`gradle/libs.versions.toml` and module `build.gradle.kts` files. This is a direct-dependency
engineering register, not a legal audit or a complete transitive notice file. Licence
identifications below are from the upstream projects' metadata; no automated licence-scanning tool
(e.g. a full SPDX report over all transitive artifacts) was run in this environment. Phase 3 / owner
review should verify transitive notices before distribution.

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
| `io.github.tdlib-android:core` (prebuilt TDLib + Java/JNI binding) | 0.1.6 (TDLib 1.8.72) | `:core:telegram-tdlib` (shipped via `:app`) | Official TDLib client library (community-maintained prebuilt AAR) for the user-account backup path | BSL-1.0 (declared in the artifact POM; TDLib upstream licence) | Yes — Java binding plus `libtdjni.so` for `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64` |

### P2.1 frontend additions (approved in P2.1 authorization; added 2026-12-22)

All of these are AndroidX/Kotlin Apache-2.0-family open-source artifacts resolved from `google()` and
`mavenCentral()` only. They add no native ABI libraries beyond existing TDLib; Media3 and Coil use
platform codecs/fetchers. Versions are pinned in `gradle/libs.versions.toml`.

| Artifact / plugin | Version | Used by | Purpose | Licence | Shipped in app artifact? |
|---|---|---|---|---|---|
| Kotlin Compose compiler plugin (`org.jetbrains.kotlin.plugin.compose`) | 2.5.0 | build only (`:app`) | Compose compiler plugin matching Kotlin 2.5.0 | Apache-2.0 | No |
| Compose BOM (`androidx.compose:compose-bom`) | 2026.12.00 | `:app` | Aligns Compose artifacts (ui/foundation 1.13.1, material3 1.5.0); these artifacts declare `minCompileSdk 37.1`, so the app compiles with `compileSdk 37`/`compileSdkMinor 1` while `minSdk 29`/`targetSdk 36` stay unchanged | Apache-2.0 | Version alignment only |
| `androidx.compose.ui:ui` / `androidx.compose.foundation:foundation` / `androidx.compose.material3:material3` | BOM 2026.12.00 | `:app` | Declarative UI, lazy grid/pager, Material 3 components/sheets | Apache-2.0 | Yes |
| `androidx.activity:activity-compose` | 1.13.1 | `:app` | Single-activity Compose host and Activity Result launchers | Apache-2.0 | Yes |
| `androidx.lifecycle:lifecycle-runtime-compose` / `lifecycle-viewmodel-compose` | 2.11.1 | `:app` | Lifecycle-aware state collection and ViewModel integration | Apache-2.0 | Yes |
| `androidx.navigation:navigation-compose` | 2.10.2 | `:app` | In-app navigation/back stack for Local, Hidden and Settings | Apache-2.0 | Yes |
| `io.coil-kt.coil3:coil-compose` / `coil-video` | 3.7.0 | `:app` | Local-content image/video-frame thumbnail loading with bounded caches | Apache-2.0 | Yes |
| `androidx.media3:media3-exoplayer` / `media3-ui-compose` | 1.11.2 | `:app` | In-app local video playback and Compose surface (no Transformer/session/editor modules) | Apache-2.0 | Yes |
| `androidx.compose.ui:ui-test-junit4` / `ui-test-manifest` | BOM 2026.12.00 | `:app` unit tests / debug manifest | Compose semantics/UI test rules and test host activity | Apache-2.0 | No (test only; manifest debug only) |
| `androidx.test.espresso:espresso-core` | 3.7.0 | `:app` instrumentation tests (if compiled) | AndroidX UI test interoperability | Apache-2.0 | No |
| `androidx.test:runner` / `rules` | 1.7.0 / 1.5.0 | `:app` instrumentation tests (if compiled) | Instrumentation test runner/rules for future device runs | Apache-2.0 | No |

Test-only status: JUnit/Truth/coroutines-test/Robolectric/AndroidX test core are already listed
above. Compose UI tests can run as Robolectric unit tests (TEST-VERIFIED only, not device evidence).
No Hilt/Koin, Navigation3, DataStore, material-icons-extended, analytics, ads, crash reporting,
paid SDK or hosted service was added.

### TDLib artifact provenance (recorded 2026-12-22)

- Maven Central coordinates: `io.github.tdlib-android:core:0.1.6` (resolved from `mavenCentral()`).
- AAR SHA-256 inspected before adoption:
  `07457bd11b30a084af6ebda954a5d1dfb954dad8f24e9b3cf23e9a31ab57333a` (40,751,082 bytes), containing
  88,909,407 bytes of entries; native `libtdjni.so` uncompressed total ~86 MB across the four ABIs.
- AAR manifest declares only `minSdkVersion 26` and package `io.github.tdlibandroid.core`; no
  permissions or exported components. Consumer ProGuard keeps `org.drinkless.tdlib.**`.
- Upstream source commit recorded by the artifact maintainer:
  `1d278035ae7c49688a6db9dcdb6d027af4617bb`. The Java binding resolves `kotlin-stdlib:2.0.21`
  transitively; the project compiles against Kotlin 2.5.0.
- The package is a community-maintained prebuilt distribution of TDLib, not a Telegram-published
  AAR. This is a supply-chain and update-tracking risk; CI/build reproducibility still depends on
  Maven Central availability. The release's POM metadata and embedded native binaries should be
  re-verified before any public distribution or version update. Maintaining a locally built TDLib
  from the official `tdlib/td` repository is a possible future hardening option but requires the
  Android NDK and is out of scope for this environment (no NDK installed).
- TDLib's Boost Software License 1.0 is permissive and does not impose source-disclosure
  obligations, but the maintainer/upstream notices should be preserved in distribution as required
  by the licence text. This register is not legal advice; Phase 3/owner review should confirm.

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
| Chitralaya / cloud-gallery reference code or assets | **Not used** | GPL-3.0 vs Apache-2.0/F-Droid licence discrepancy unresolved (see P1.0 §9) |
| Hilt/Dagger, Koin, DataStore, Navigation3, material-icons-extended | **Not added** | Not needed for the approved P2.1 stack; manual `AppContainer` and Navigation Compose are used |
| BiometricPrompt AndroidX library, editor/Transformer/Media3-session modules, cache/download SDKs, FileProvider | **Not added in P2.1** | Platform BiometricPrompt belongs to P2.2-T01; editing (OD-08), remote cache (OD-17/A3) and restore share are out of P2.1 scope |
| Compose/Media3/Coil | **Added in P2.1** | Approved by the owner's P2.1 authorization per P2.0 §12.2 (see P2.1 frontend additions above) |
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
- Telegram application credentials (`FCG_TELEGRAM_API_ID`, `FCG_TELEGRAM_API_HASH`) are optional
  build-time environment inputs that must be supplied together. When both are absent, the app builds
  in its fail-closed state (`UnconfiguredTelegramGateway`) and performs no network calls. Invalid or
  partial non-empty values fail the build without echoing them, and `TdlibCredentials.from` also
  fails closed for callers that bypass Gradle validation. Values are never logged, checked in, or
  written to reports. An API hash embedded in a distributed APK is extractable and is not treated as
  a user secret; the user's TDLib database key and session remain protected by the Android Keystore.
