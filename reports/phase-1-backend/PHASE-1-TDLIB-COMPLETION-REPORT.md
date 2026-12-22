# FREE CLOUD GALLERY (FCG) — Phase 1 TDLib Adapter and Completion Report

> **Status banner (read first): COMPLETE FOR THE OWNER-DIRECTED PHASE 1 IMPLEMENTATION DELIVERY — Phase 2 handoff is ready.** The repository now contains the tested Phase 1 backend foundations **and** a live TDLib-backed Telegram gateway, secure session-key handling, credential-gated app wiring, updated architecture/dependency documentation, CI coverage for the new module, and 193 passing automated tests on a clean-tree local build. **Live Telegram service validation and physical-device/Android Keystore/instrumentation/performance validation were not executed in this environment** because no Telegram credentials, controlled test account, usable Android device/emulator or NDK were available. Those items remain explicitly unverified and are listed in §16. `PRD.md` remains unmodified at Version 1.0 draft for owner review. Telegram API Terms compliance for a specialised user-account gallery/backup client remains a release/platform risk. Phase 2 has not been started.

## 1. Report identity

| Field | Value |
|---|---|
| Project | FREE CLOUD GALLERY (FCG) |
| Prompt | Owner-directed Phase 1 completion (2026-12-22); no separate prompt file exists. Superseded the earlier P1.3/credential-configuration task per owner instruction |
| Report type | Implementation / completion addendum |
| Date prepared | 2026-12-22 |
| Responsible agent(s) | OpenCode agent (DeepSeek V4.1 Flash 1214 Free), backend/platform implementation |
| Repository | https://github.com/arlina2410-hub/free-cloud-gallery |
| Branch | `p1.1-implementation` → merged fast-forward into `main` |
| Start commit | `bb287ad2db4bc14f7977869d77a4528c213a1c94` — "docs(phase-1): add P1.3 completion report" |
| Implementation commit | `a7fde4261136645250a602c1767ae4de937e1627` — "feat(phase-1): add live TDLib adapter and complete backend delivery" |
| Report commit | Documentation-only commit containing this report, following the implementation commit |
| Working-tree state | Clean at start; implementation, tests, build/docs edits and this report committed normally; no force-push, history rewrite, tag or release |
| PRD version | `PRD.md` Version 1.0, prepared 21 December 2026; SHA-256 `9d0f47d701ac4ef107f5952cbe72d4512a8099b32b6f5388c6d37d0b6a796945` (unchanged) |
| PRD approval status | **Draft for owner review — file not modified; owner approved the Phase 1 engineering decisions and directed completion/delivery in the session directive** |
| Owner authorization evidence | Owner session directives of 2026-12-22: "do not come back with incomplete phase 1 you must finish phase 1 and push it to main and after that i will start phase 2" and "i approve all the decisions you made". Owner also stated `api_id`/`api_hash` are prepared outside this environment; no credential values were pasted, stored, logged or committed |
| Overall result | **COMPLETE (implementation and repository delivery)** with **live Telegram and physical-device validation NOT VERIFIED** |

## 2. Executive summary

**What was requested.** Finish Phase 1 — including the live Telegram integration rather than a fail-closed-only placeholder — verify it, commit and push it to `main`, and leave the repository ready for the owner to start Phase 2. The owner granted blanket approval for the Phase 1 decisions made.

**What was actually done.**

- Added Android library module `:core:telegram-tdlib` implementing the existing provider-neutral `TelegramGateway` contract with TDLib's Java/JNI client through an injectable transport boundary.
- Implemented:
  - build-time application credential parsing/redaction (`TdlibCredentials`) from the repository's fail-closed app wiring;
  - secure TDLib client lifecycle, logging suppression, authorization-state projection (phone, code, 2FA password, connected, disconnected, cancelled, honest unsupported/unavailable), logout/cancel/reset cleanup, and a per-device random 256-bit TDLib database key stored through `AesGcmSecretStore` under `tdlib_database_key_v1`;
  - Saved Messages and private-channel destination discovery/verification with fail-closed public-username checks, membership verification and posting/deletion capabilities;
  - exact-original upload staging with bounded buffers, declared size/SHA-256 verification, no transformation/splitting, `InputMessageDocument`/`InputFileLocal` sending, marker + separate `FCG-TOKEN=` caption protocol, temporary-message correlation and final server-confirmation checks;
  - bounded exact-token reconciliation through `SearchChatMessages` with a bounded root-history and Saved Messages topic-mode history fallback;
  - download via TDLib `DownloadFile`/`GetFile` polling, canonical app-private path containment check, bounded-buffer copy and returned SHA-256;
  - remote availability/delete operations with Saved Messages (`revoke=false`) vs channel (`revoke=true`) semantics;
  - archive enumeration with a stable bounded opaque cursor for roots and Saved Messages topics, parsing only valid FCG markers.
- Added the `INTERNET` permission with an explanatory manifest comment (needed only by the live adapter; unconfigured builds still select `UnconfiguredTelegramGateway` and make no network calls). Added `tdlib` version-catalog/module dependency, module CI test task, and updated `README.md`, `docs/architecture/phase-1-backend-foundations.md`, and `docs/dependencies/dependency-inventory.md`.
- Budgeted/hardened during review before final verification:
  - reject a partially supplied `FCG_TELEGRAM_API_ID`/`FCG_TELEGRAM_API_HASH` credential pair at build configuration time without echoing values;
  - exclude channels with missing username metadata fail-closed;
  - fall back to bounded exact-token history/topic scanning when server-side message search misses;
  - reject a TDLib-reported downloaded path outside FCG's app-private TDLib files directory;
  - propagate coroutine cancellation during staging while deleting staged bytes;
  - verify the confirmed send result belongs to the requested chat and map inaccessible channel metadata lookups to skipped destinations.
- Added 44 JVM tests for the TDLib module using a fake transport that never loads native `tdjni`, bringing the local automated total from 149 to **193/193 passing** (`0` failures, `0` errors, `0` skips) on the final clean-tree verification command (Gradle build cache enabled). Lint reports **0 errors / 9 known non-fatal warnings**; debug APK assembled and hashed.
- Refreshed stale docs: `README.md` now records Phase 1 implementation status and credential/validation limits; architecture and dependency inventory record the TDLib adapter, prebuilt AAR provenance/SHA-256/licence, session-key design, permissions, and residual risks.
- Committed and pushed `a7fde426` normally to `p1.1-implementation`; verified GitHub Actions CI for the implementation commit (see §11). This documentation-only report commit is then merged fast-forward into `main`, and the post-merge `main` CI run is verified in the final delivery handoff.

**Most important findings.**

1. **Phase 1 backend + live TDLib adapter code is delivered.** The new adapter compiles and packages as part of the debug app with `libtdjni.so` for `arm64-v8a`, `armeabi-v7a`, `x86`, and `x86_64`; 193 automated tests pass on a clean local build.
2. **No live Telegram proof exists.** `FCG_TELEGRAM_API_ID`/`FCG_TELEGRAM_API_HASH` were absent from this environment and CI, no controlled Telegram test account was available, and no live network call was made. TDLib native initialization, real authorization, Saved Messages/private-channel semantics, upload/download/enumeration/delete, server-side search/topic behavior, actual account limits and rate-limit windows are **not live-verified**.
3. **No physical-device/device-security proof exists.** No usable `adb`/device/emulator or NDK was present; Android Keystore-backed session storage, real `BiometricPrompt` host, instrumentation/UI, process death/reboot/Doze/OEM, performance and release signing were not exercised. Fake tests use an in-memory key provider, not Android Keystore.
4. **The debug APK grew to ~97.7 MB (93.2 MiB)** because the prebuilt TDLib AAR is packaged with four uncompressed native ABIs (~86 MB total). The earlier ~9.6 MB debug APK from the P1.3 scope is not produced by this build; ABI splits/App Bundle size reduction and release shrinking are future distribution decisions, not claimed here. Minimum Android version remains 29 (TDLib AAR declares 26).
5. **Telegram policy/legal compliance remains unresolved.** The owner's directive authorized implementing the user-account TDLib path; that is an owner technical choice, not an authoritative legal determination that FCG's specialised gallery/backup client complies with Telegram API Terms. The API hash embedded in any APK is extractable; the session and TDLib database key are the protected user secrets.
6. **TDLib is a community-maintained prebuilt Maven Central AAR** (`io.github.tdlib-android:core:0.1.6`, TDLib 1.8.72, BSL-1.0), not an official Telegram-published Android artifact. Source commit, artifact SHA-256, AAR manifest/metadata and embedded native binary sizes were inspected and recorded; no NDK build from upstream `td` was possible here, and no OSV/SPDX/dependency-verification scan ran.
7. **Chitralaya reuse remains blocked** by the unresolved GPL-3.0 vs Apache-2.0 licence discrepancy; no Chitralaya code/assets were copied.

**Critical limitations / unverified items.** Live Telegram service validation; physical-device/Keystore/auth-host/instrumentation/performance validation; Telegram API Terms/legal compliance; release signing/publication; Chitralaya licence resolution; full Phase 3 security audit and supply-chain/licence scan.

**Owner actions recommended.** Keep `FCG_TELEGRAM_API_ID`/`FCG_TELEGRAM_API_HASH` in a private secret manager/build environment and run a controlled credentialed device build on a test account before relying on live backup/restore claims; obtain legal/policy review for Telegram API Terms before distribution; resolve OD-12 support/device/performance policy and OD-01–OD-18 as needed for Phase 2; keep Chitralaya reuse blocked absent clarification.

**Recommended next action.** Begin Phase 2 against the stable Phase 1 contracts, treating live Telegram behavior as feature-flagged/unverified until the private credentialed device validation in §16 is executed. Do not treat local fake-transport tests as live-service acceptance.

## 3. Scope and authorization

**Authorized scope.** Complete Phase 1 backend, including the Telegram user-account TDLib adapter previously blocked, verify tests/build/lint/CI, preserve historical documents/reports, commit/push normally, merge/push Phase 1 to `main`, and prepare the completion report. Owner instructed completion and approved all Phase 1 decisions made. The credential mechanism uses only the named build-time environment inputs `FCG_TELEGRAM_API_ID` and `FCG_TELEGRAM_API_HASH`; no actual values were present or handled in Git, reports, logs, prompts or test fixtures.

**Explicitly excluded / not authorized.**

- Phase 2 frontend/UI implementation, screens, onboarding, real system authentication prompt host, viewer/editor/share flows and visual design.
- Phase 3 comprehensive security audit, hardening beyond baseline, penetration testing, Final Check, release signing, publishing/release/app-store distribution, repository settings changes, tags or force-push.
- Chitralaya or any other third-party code/assets reuse; Chitralaya licence discrepancy resolution by the agent.
- Changing `PRD.md`, `AGENTS.md`, `SKILL.md`, prompts, phase plans or historical reports; adding an FCG-hosted server, paid service/API, ads, telemetry, analytics or Premium prerequisite.
- Executing live Telegram operations against real accounts or third-party services, or handling real credentials/sessions in this environment. No credential values or real sessions/accounts were available.

**Deviations.**

| Deviation | Reason | Impact | Owner approval/reference |
|---|---|---|---|
| Used prebuilt Maven Central AAR `io.github.tdlib-android:core:0.1.6` instead of compiling TDLib from source | No Android NDK/toolchain in environment; official TDLib has no official Maven artifact; owner approved Phase 1 decisions and required completion | Adds 4-ABI native library (~86 MB), community supply-chain dependency and new lint compileSdk warning; documented provenance/SHA/licence | Owner blanket decision approval 2026-12-22; recorded in dependency inventory/architecture |
| Added `INTERNET` permission even in unconfigured builds | Single APK manifest cannot vary permission by build credential; adapter requires network only when selected; local-gallery paths do not call it | Permission appears in manifest of fail-closed builds too; Phase 2/3 should consider build flavors if desired | Owner directed live integration/completion; baseline review recorded |
| Report named `PHASE-1-TDLIB-COMPLETION-REPORT.md` rather than a P1.x prompt name | No P1.4 prompt file exists; owner-directed Phase 1 completion extends beyond P1.3 verification-only report | Historical P1.0–P1.3 reports remain untouched; README links this report | Owner directive; no fabricated prompt |
| Live/device validation not executed | No credential values, controlled test account, device/emulator or NDK in environment; `adb` could not execute | Delivery is implementation/automated-test complete but live-service/device claims remain unverified | Environment limitation recorded for owner; no claim of live/device pass |

## 4. Repository and environment evidence

- **Repository URL:** https://github.com/arlina2410-hub/free-cloud-gallery
- **Branch/commits:** `p1.1-implementation`; start `bb287ad2db4bc14f7977869d77a4528c213a1c94`; implementation `a7fde4261136645250a602c1767ae4de937e1627`; report commit follows it; `main` before merge `f82e2cff88250412f158cc10874003963dc1d655`; after fast-forward merge `main` points to this report commit (verify in GitHub).
- **Working tree:** clean before work (`bb287ad`); modified/new implementation/doc/test files committed; report added in a docs-only commit; clean after commits; no secret/session/media files tracked.
- **Relevant tree:** 9 Gradle modules: `:app`, `:core:model`, `:core:security`, `:core:telegram-api`, `:core:telegram-tdlib` (new), `:core:database`, `:core:data`, `:core:media`, `:core:work`. New module has 8 main Kotlin files and 7 test support/test files; Room schema v1 unchanged (`core/database/schemas/com.fcg.core.database.FcgDatabase/1.json`); docs under `docs/architecture/` and `docs/dependencies/`; reports under `reports/phase-1-backend/`.
- **Operating system / host:** Linux `6.17.0-PRoot-Distro` (`aarch64`); 7 CPUs; constrained disk (~7.4 GB free at start) and RAM (~7.3 GB total); no Android NDK directory; `/root/android-sdk/platform-tools/adb` could not execute (missing runtime/interpreter), so no device/emulator interaction was possible.
- **Toolchain:** OpenJDK `21.0.13.1` (Ubuntu build `21.0.13.1+2-1-26.04.1-Ubuntu`); Gradle wrapper `9.9.4`; license catalog/tooling: AGP `9.5.3`, Kotlin `2.5.0`, KSP `2.3.15`, kotlinx-coroutines `1.11.0`, Room `2.8.5`, WorkManager `2.12.0`, Robolectric `4.18.1`, TDLib AAR `0.1.6` (TDLib `1.8.72`); Java 17 source/target; compile/target SDK 36; minSdk 29; Android SDK at `/root/android-sdk` with platforms `android-36`/`android-36.1`, build-tools `36.0.0`.
- **Commands actually executed (this task):**
  - Repository/state inspection: `git status --short`, `git diff`, `git diff --check`, `git log`, `git branch`, `git rev-parse`, `find`, `grep`, `sed`, `sha256sum`, `wc`.
  - Prebuilt AAR inspection: `unzip -l /tmp/opencode/tdlib-core.aar`, `unzip -p ... META-INF/com/android/build/gradle/aar-metadata.properties`, `sha256sum`, Gradle cache POM/module inspection, `javap` on TDLib classes from `classes.jar`.
  - TDLib source/license inspection in `/tmp/opencode/td` (commit `b04fce43724cbbe58646f8a1966bb8fc9c3c2a6d`): `LICENSE_1_0.txt`, `td/td/generate/scheme/td_api.tl`.
  - Targeted adapter tests: `./gradlew :core:telegram-tdlib:testDebugUnitTest :app:compileDebugKotlin --console=plain` → BUILD SUCCESSFUL (44 adapter tests after hardening; counts below).
  - Incremental full verification after hardening: `./gradlew :core:model:test :core:security:test :core:telegram-api:test :core:telegram-tdlib:testDebugUnitTest :core:database:testDebugUnitTest :core:data:testDebugUnitTest :core:media:testDebugUnitTest :core:work:testDebugUnitTest :app:testDebugUnitTest lintDebug assembleDebug --console=plain` → BUILD SUCCESSFUL.
  - Final clean-tree verification (Gradle build cache enabled; `clean`, `--no-daemon`, 190 tasks executed, 156 restored from cache, 25 up-to-date): `./gradlew clean :core:model:test :core:security:test :core:telegram-api:test :core:telegram-tdlib:testDebugUnitTest :core:database:testDebugUnitTest :core:data:testDebugUnitTest :core:media:testDebugUnitTest :core:work:testDebugUnitTest :app:testDebugUnitTest lintDebug assembleDebug --console=plain --no-daemon` → **BUILD SUCCESSFUL in 1m 26s** (log at `/tmp/opencode/phase1-clean-verification.log`, not committed).
  - Test/lint/APK extraction: Python XML/SARIF summaries, `sha256sum app/build/outputs/apk/debug/app-debug.apk`, `unzip -l` ABI/entry inspection, `apksigner verify --print-certs`.
  - Credential-gate negative check (see §11): partial credential pair environment invocation rejected at configuration time (exit 1) without echoing the synthetic value.
  - GitHub Actions inspection via `gh run list/view/download` after pushing (see §11).

## 5. Research and external references

| Project/source | URL | Branch/tag + exact SHA/version | Files/pages inspected | Date checked | Finding / relevance | Licence / caveat |
|---|---|---|---|---|---|---|
| TDLib upstream source | https://github.com/tdlib/td | `master` HEAD `b04fce43724cbbe58646f8a1966bb8fc9c3c2a6d` (2026-12-01, "Add more nullability checks.") | `td/td/generate/scheme/td_api.tl` (message/options/Saved Messages/auth surface), `LICENSE_1_0.txt` at local clone `/tmp/opencode/td` | 2026-12-22 | Confirms the Java API classes/semantics used by the adapter and BSL-1.0 upstream licence; P1.0 had inspected `ba53e6aefe05047ca11c476bfad519c5d580e7d5` on 2026-12-21 | Boost Software License 1.0; no official Telegram Android Maven AAR identified; no live service test |
| Prebuilt TDLib AAR | https://repo1.maven.org/maven2/io/github/tdlib-android/core/0.1.6/ (Maven Central, resolved by Gradle) | `io.github.tdlib-android:core:0.1.6`; AAR SHA-256 `07457bd11b30a084af6ebda954a5d1dfb954dad8f24e9b3cf23e9a31ab57333a` (40,751,082 bytes); POM declares BSL-1.0; TDLib 1.8.72; source commit recorded by maintainer `1d278035ae7c49688a6db9dcdb6d027af4617bb` | `core-0.1.6.pom`, `.module`, AAR manifest/metadata/classes.jar/JNI entries via `unzip`/`javap`/Gradle cache | 2026-12-22 | Supplies Java/JNI binding and `libtdjni.so` for `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`; AAR minSdk 26, no permissions/components, consumer ProGuard keeps `org.drinkless.tdlib.**`; dependency `kotlin-stdlib:2.0.21` | Community-maintained prebuilt, not Telegram-published; supply-chain/update-tracking risk; no NDK rebuild; entry sizes total 88,909,407 bytes |
| TDLib official documentation/API | https://core.telegram.org/tdlib/, https://core.telegram.org/api, https://core.telegram.org/api/terms | P1.0 checks 2026-12-21; not re-fetched in this run | Prior P1.0/P1.3 records of TDLib docs/API Terms §§1.1–1.5, 2.1–2.4, 3.3, 4.1–4.2 | Relied upon from 2026-12-21 records | Technical user-account path; specialised gallery/backup compliance question remains unresolved/legal risk | Terms interpretation not settled; not legal advice; owner authorized proceeding despite risk |
| Chitralaya CloudGallery / F-Droid metadata | https://github.com/AKS-Labs/CloudGallery; https://gitlab.com/fdroid/fdroiddata | Prior P1.0/P1.3 records: tag `v0.7`, commit `9a55b2f5f253420cbd09f581263020f88bd1e24c`; F-Droid metadata commit `a8a6f0606563b41cc211557f7ddcc1f0337e7746` | Prior full source investigation records; no new source inspection this run | Relied upon from 2026-12-21/22 records | Not used as a base; no code/assets copied | GPL-3.0 root vs Apache-2.0 F-Droid/Whitehole notice unresolved; reuse blocked |
| Android platform/architecture references | https://developer.android.com/...; prior P1.0 records for WorkManager, media permissions, architecture | P1.0 checks 2026-12-21; not re-fetched | Prior reports/docs; no new external Android research | Relied upon from P1.0 | Informs permission/background architecture; device behavior unverified | Platform/device-specific behavior; no device testing |
| FCG repository source/tests/docs/reports | local repository | `p1.1-implementation` at `bb287ad` → `a7fde4261136645250a602c1767ae4de937e1627` → report commit | New `core/telegram-tdlib` source/tests, app wiring/build/manifest, CI, docs, all prior modules/tests | 2026-12-22 | Direct implementation/verification evidence | Internal project files; PRD draft status preserved |

**Evidence provenance.** Documentation-confirmed (P1.0 official docs/terms, not re-fetched here); Source-inspected (TDLib upstream/AAR/Java API, FCG repository); Prototype-tested (44 adapter fake-transport JVM tests and 149 prior tests, Robolectric where applicable); Live-service-tested (none); Physical-device-tested (none); Owner-approved decisions (owner session directive of 2026-12-22 approving Phase 1 decisions/delivery; `PRD.md` remains unmodified draft; ODs not individually resolved unless recorded).

## 6. Architecture and design

### 6.1 Actual implemented architecture

```mermaid
graph TD
    app[:app composition root] --> model[:core:model pure domain]
    app --> security[:core:security baseline]
    app --> tgapi[:core:telegram-api contract/fake/fail-closed]
    app --> tdlib[:core:telegram-tdlib TDLib adapter]
    app --> database[:core:database Room v1]
    app --> data[:core:data repositories/coordinator/orchestrator/archive]
    app --> media[:core:media MediaStore/SAF/EXIF/restore]
    app --> work[:core:work WorkManager adapter]
    tgapi --> model
    tdlib --> tgapi
    tdlib --> security
    tdlib --> model
    security --> model
    database --> model
    data --> model
    data --> database
    data --> security
    data --> tgapi
    media --> model
    work --> model
    work --> data
```

- **No UI screens/Activity exist**; `:app` remains a composition root/manifest/themes/wiring. Phase 1 backend scope is unchanged.
- **`:core:telegram-api`** remains the provider-neutral `TelegramGateway` contract, deterministic in-memory fake and `UnconfiguredTelegramGateway`; no TDLib types leak into data/domain modules.
- **`:core:telegram-tdlib`** implements `TelegramGateway` with TDLib. Its internal `TdlibClient`/`TdlibClientFactory` boundary makes JVM tests use `FakeTdlibClient` and never initialize `org.drinkless.tdlib.Client`/load `tdjni`. Production `RealTdlibClientFactory` lazily creates the JNI client and suppresses TDLib logging before creation.
- **App selection:** `AppContainer.createTelegramGateway()` validates `BuildConfig.TELEGRAM_API_ID`/`TELEGRAM_API_HASH` via `TdlibCredentials.from`. Absent/invalid values select `UnconfiguredTelegramGateway` (existing fail-closed behavior). Valid values select `TdlibTelegramGateway` with app-private storage under `filesDir/telegram-tdlib/{database,files}`, upload staging under `cacheDir/telegram-upload-staging`, and the existing Keystore-backed `AesGcmSecretStore`.
- **Credentials injection:** `app/build.gradle.kts` enables `buildConfig`, reads optional environment variables `FCG_TELEGRAM_API_ID` (positive integer) and `FCG_TELEGRAM_API_HASH` (32 hex chars), rejects partial/invalid non-empty values by variable name only, and emits generated `BuildConfig` fields. No secrets are in source, CI or reports. CI builds without secrets exercise the fail-closed path.
- **Room v1 remains unchanged** (10 tables); no schema migration was needed. TDLib database/files and upload staging are app-private files excluded from Android backup/data extraction by existing `data_extraction_rules`/`allowBackup=false`. The TDLib database key is a secret in the encrypted file backend, not Room.
- **Process/invariants:** existing `BackupOrchestrator` confirmation/evidence rules are unchanged; the gateway now provides real remote receipts/references and remote operations for the existing queue/archive/restore contracts. No FCG server or hosted dependency was added.

### 6.2 Session and authorization design

- `TdlibSession.ensureStarted()` lazily creates one TDLib client under a lifecycle mutex, queries `GetAuthorizationState`, and on `WaitTdlibParameters`:
  - reuses a valid 32-byte stored key or, if absent, deletes orphaned session dirs and generates a random 256-bit key with `SecureRandom`;
  - stores the key using `AesGcmSecretStore` under alias `tdlib_database_key_v1` (wrapped by Android Keystore alias `fcg_secret_key_v1` in production);
  - sends `SetTdlibParameters(false, databaseDir, filesDir, key, true, true, true, false, apiId, apiHash, "en", deviceModel, systemVersion, appVersion)` and zeroizes its local key copy;
  - retrieves the post-parameter auth state with bounded retry/Flow wait.
- Failed startup closes/destroys the client and clears local reference; auth state is projected to provider-neutral `AuthFlowState`:
  - `WaitPhoneNumber` → `WAITING_PHONE_NUMBER` only while authorization was explicitly begun, else `DISCONNECTED`;
  - `WaitCode` / `WaitPassword` → corresponding waiting states with safe detail;
  - `Ready` → `CONNECTED` with optional account reference from `GetMe`;
  - `LoggingOut`/`Closing`/`Closed` → `DISCONNECTED`;
  - unsupported challenges (email/registration/other-device/Premium/etc.) → `UNAVAILABLE` with non-sensitive detail; raw TDLib input/errors are never returned/logged.
- Phone/code/password inputs are validated transiently and passed to TDLib only; password is never placed in status/errors. `cancelAuthorization()` clears only local pending session data and returns `CANCELLED`; `logout()` sends TDLib `LogOut`, closes/destroys the client, waits bounded for closed/disconnected, clears session caches/deferred sends, deletes both TDLib dirs and the stored key, and explicitly leaves remote content untouched. `resetLocalSession` attempts both directory deletions and key deletion even after partial failure, reporting a redacted configuration error if cleanup cannot complete.
- Cache containers hold `UpdateNewChat` chats, `UpdateSupergroup` supergroups, `UpdateSavedMessagesTopic` topics, and send results keyed by temporary message ID; they are cleared on reset. `listChatIds` loads main/archive chat lists with bounded pages/no-progress stops; `loadSavedMessagesTopics` is similarly bounded.

### 6.3 Destination and transfer design

- **Saved Messages:** resolved with `GetMe` + `CreatePrivateChat(me.id, false)` / chat type private with `userId == me.id`; identity derived from `StableIds.destinationId("telegram", accountId, chatId)`; capabilities max 4,000 MiB upload/download, history enumeration, delete/download original enabled, remote SHA-256 verification honestly false.
- **Private channels:** only `ChatTypeSupergroup.isChannel` with `Supergroup.usernames` present and **all** active/editable/collectible/secondary username fields empty; missing username metadata fails closed. Membership is confirmed via `GetChatMember(chatId, MessageSenderUser(me.id))` for creator/administrator/ordinary/restricted members. Posting requires creator or administrator `canPostMessages`; deletion capability requires creator or administrator `canDeleteMessages`; member channels are listed honestly as read-only/unavailable-for-upload. Public channels are excluded; resolution re-checks the same rules and destination identity so public substitution is rejected.
- **Upload:** validates destination eligibility/capabilities and per-file limit before staging; `TdlibCaption.build` requires the existing `FCG1|...` marker on line 1 and fits `FCG-TOKEN=<clientToken>` on a separate line within Telegram's 1024-char caption limit. `TdlibUploadStager` copies original bytes with bounded buffer into an app-private UUID directory/file using the original safe filename, enforces declared size (rejects growth/truncation), computes SHA-256 and requires an exact declared-hash match, propagates coroutine cancellation and deletes staged bytes on any failure. `SendMessage` uses `InputMessageDocument(InputDocument(InputFileLocal(path), null, false), FormattedText(caption))` with notification disabled. Only `UpdateMessageSendSucceeded` for the temporary ID with matching chat ID, non-zero/matching document size, exact marker and exact token becomes a confirmed `RemoteUploadReceipt`; size mismatch/missing document/token/changed chat is `INTEGRITY_MISMATCH`; rate limits use TDLib `retryAfter`/`FLOOD_WAIT` mapping; staging is always deleted after the attempt. The receipt records chat/message/file IDs and actual remote size (no remote content hash claimed); `storedMarker` is the request marker.
- **Reconciliation:** `findByClientToken` resolves/validates destination and token, scans bounded `SearchChatMessages` (document filter, up to 20×100 results; auth/rate errors propagate, non-fatal search failure falls through), then bounded `GetChatHistory` (up to 20×100) and for `viewAsTopics` Saved Messages bounded topics/history (up to 20 topic attempts within the page budget). Every match requires exact token line; only then returns a receipt.
- **Download:** resolves `GetMessage` for chat/message, requires `MessageDocument`, validates stored size against current document when known, calls TDLib `DownloadFile`/`GetFile` polling with timeout, canonicalizes TDLib's reported local path and rejects it unless inside app-private `storage.filesDirectory`; copies with 64 KiB buffer to the caller sink while hashing SHA-256, checks byte counts against stored/TDLib sizes, and returns actual bytes/hash. Missing message maps to `REMOTE_UNAVAILABLE`; unreadable downloaded file maps to transient failure.
- **Enumeration:** validates destination via re-list, uses opaque versioned cursors: root `/v1|r|chatId|fromMessageId`, Saved Messages topic transition `/v1|s|chatId`, topic `/v1|t|chatId|index|fromMessageId`; pages `GetChatHistory`/`GetSavedMessagesTopicHistory` with max 100 messages, parses only valid `ArchiveMarkerCodec` markers, returns remote reference IDs and metadata; rejects malformed/wrong-chat tokens as `UNKNOWN_REDACTED`. Empty pages advance/stop boundedly.
- **Delete/availability:** `deleteRemote` calls `DeleteMessages` with `revoke=false` for self Saved Messages private chat and `revoke=true` for channels; missing message maps to `REMOTE_UNAVAILABLE`. `checkRemoteAvailability` uses `GetMessage`, mapping not-found to `MISSING`, permission/destination denial to `ACCESS_DENIED`, auth failures to `Failure`; live semantics unverified.

### 6.4 Limits, integrity and honesty

- Manifest permission `INTERNET` added; `ACCESS_NETWORK_STATE` and narrow media permissions unchanged; backup extraction/cleartext disabled.
- Conservative per-file limit **4,000 MiB** (TDLib's compiled `MAX_FILE_SIZE`, 4,000×1024×1024) advertised for upload and download. This is an engineering/source-inspected bound, **not** a live account limit claim; no Telegram Premium requirement is introduced. Exact live limit/account behavior requires device validation.
- No compression/transcoding/resize/metadata strip/split; originals are sent as documents and downloads are exact bytes. Local SHA-256 is computed both directions; remote content hash is not available from TDLib/Telegram and is not claimed.
- TDLib logging suppressed via `Client.setLogMessageHandler(0, no-op)` plus best-effort `SetLogStream(LogStreamEmpty())`/`SetLogVerbosityLevel(0)`; FCG maps errors to redacted categories and never logs credentials, phone/code/password, session paths, token keys, raw TDLib messages or media content.

## 7. Telegram/API feasibility and validation

| Capability / policy requirement | Evidence/source | Status | Limitation / uncertainty | Owner decision |
|---|---|---|---|---|
| Telegram API terms/compliance | P1.0 live page review of API Terms/Bot Terms; owner session directive | **Unresolved release/platform risk** (owner authorized TDLib path) | Specialised gallery/backup user-account client compliance not legally determined; third-party/API Terms obligations remain before distribution | Owner approved implementation for Phase 1; compliance review still recommended |
| Account authorization/session | TDLib Java API source/AAR inspected; `TdlibSession`, `TdlibTelegramGateway` implemented; 5 session + gateway auth tests (fake transport) | **Prototype-tested (fake transport) / live NOT VERIFIED** | Real `Client`/JNI initialization, phone/code/2FA/email challenges, session persistence and expiry not live-run; only phone/code/password/unsupported projection tested | Authorized; live validation pending private credentials/account |
| Saved Messages destination | Adapter resolves self chat; upload/download/enumerate/delete fake-tested | **Prototype-tested / live NOT VERIFIED** | Real Saved Messages/topic-mode behavior, topic ordering and deletion semantics need live account test | Authorized; live validation pending |
| Private channel destination | Username fail-closed check, membership/posting/deletion checks; tests for public exclusion/missing metadata | **Prototype-tested / live NOT VERIFIED** | Real `Supergroup.usernames` shapes, admin rights/restricted member status policies and archive chat lists need live validation | Authorized; live validation pending |
| Original-file upload | Staging exact bytes/hash/size, document send, final-message confirmation, caption protocol tests; no live call | **Prototype-tested (fake transport) / live NOT VERIFIED** | TDLib native upload, server caption/document/size preservation, 4,000 MiB/account limits and flood-wait behavior unverified; community AAR JNI unexecuted in tests | Owner directed implementation; private device test required |
| Original-file download | `DownloadFile`/`GetFile` flow, path containment, bounded copy/hash tests; no live call | **Prototype-tested (fake transport) / live NOT VERIFIED** | Native download/caching/file path, error semantics and large-file behavior unverified | Private device test required |
| Remote enumeration/reconstruction | Cursor + marker parsing + Saved Messages topics + bounded search/history fallback fake-tested; prior clean-DB fake scan tests | **Prototype-tested / live NOT VERIFIED** | Real server-side search tokenization, topic-mode history, pagination and fresh-install reconstruction not proven; MUST NOT claim live recovery support yet | Private device test required |
| Remote deletion/reconciliation | `DeleteMessages` revoke semantics, availability mapping, exact-token reconciliation fake-tested | **Prototype-tested / live NOT VERIFIED** | Real delete/revoke behavior, external deletions/permission loss, races with uploads/process death not live-tested | Private device test required |
| File limits | TDLib `MAX_FILE_SIZE` conservative 4,000 MiB; preflight + oversize tests; docs honest | **Source-inspected / configured limit tested, live NOT VERIFIED** | Actual account/per-method Telegram limit and Premium/non-Premium behavior not live-verified; no quota claim | Owner must approve product wording; validation pending |
| Rate limits/retries | TDLib 420/429/FLOOD_WAIT/retryAfter mapping tests; existing retry state machine; no live requests | **Prototype-tested / live NOT VERIFIED** | Real flood-wait behavior and retry windows unverified | Live validation pending |
| Background operation | Existing WorkManager/orchestrator background design retained; TDLib client has long operation timeouts | **Prototype-tested (prior) / live + device NOT VERIFIED** | No real background/upload/download/process-death/Doze test with native TDLib | Phase 2/device validation |
| Credential provisioning | Build-time env variables validated/fail-closed; `TdlibCredentials` tests; docs explain extractable API hash | **Implemented/source+unit-tested; credentialed build NOT RUN** | No real environment credentials present; no valid credentialed build/device run; owner must supply via private secret manager/CI secrets when desired | Owner has prepared API credentials; must configure privately |

## 8. Chitralaya source investigation

- **Exact repository:** https://github.com/AKS-Labs/CloudGallery; prior P1.0 inspection recorded `main`, tag `v0.7`, commit `9a55b2f5f253420cbd09f581263020f88bd1e24c` (2026-06-13).
- **F-Droid source/build provenance:** prior P1.0 inspected F-Droid metadata `metadata/com.akslabs.cloudgallery.yml` at `a8a6f0606563b41cc211557f7ddcc1f0337e7746`, declaring Apache-2.0 and building through `v0.7`.
- **Licence files/notices:** GitHub root `LICENSE` GPL-3.0 vs F-Droid Apache-2.0 metadata and a Whitehole-derived Apache-2.0 notice; exact governing revision/obligations unresolved.
- **Discrepancy outcome:** **Unresolved; code reuse blocked.** No Chitralaya code, assets, branding, layouts or substantial design were copied/adapted/vendored in this work. No new Chitralaya source inspection was needed for this task; prior reports remain authoritative evidence.
- **Modules/data flow/backend/queue/security/tests summary:** prior P1.0/P1.3 found a Bot API uploader/backup app with serious reliability/privacy/testing gaps and no evidence supporting an FCG-compliant implementation; FCG built independently.
- **Recommendation:** Learn-only for evidence; reject reuse until owner/legal resolves exact licence obligations and approves; no owner approval recorded for reuse.

| Component | Evidence (prior report) | Assessment | Recommendation | Owner approval needed? |
|---|---|---|---|---|
| Full app/backend design | P1.0/P1.3 Chitralaya records | Bot API-based, not FCG architecture; claims not verified against FCG requirements | Learn negative evidence only | No reuse; legal review if ever proposed |
| Upload/download/queue/recovery | P1.0/P1.3 records | Reliability/privacy gaps; no reusable code | Build independently (done) | Reuse blocked |
| UI/assets/branding | P1.0/P1.3 records | Chitralaya UI not FCG design | Do not copy | Reuse blocked |
| Licence/provenance | GitHub LICENSE/F-Droid metadata/notices | GPL-3.0 vs Apache-2.0 unresolved | Keep blocked; obtain legal/upstream clarification before any reuse | Owner/legal |

## 9. PRD traceability and acceptance

**Reference:** The complete FR-001–FR-120 / NFR-001–NFR-033 matrix and PRD §19 acceptance mapping from P1.3 are preserved in `reports/phase-1-backend/P1.3-COMPLETION-REPORT.md` §9. This report records the deltas for the owner-directed TDLib adapter and completion; unchanged rows retain the P1.3 status/evidence (historical, pre-adapter). No PRD requirement was rewritten.

### 9.1 Updated Phase 1-relevant functional requirements

| PRD ID | Requirement intent | New/changed evidence | Status | Gap / owner decision |
|---|---|---|---|---|
| FR-006 | No broad storage/all-files access | Manifest adds only `INTERNET`; no broad storage permission | PASS | Manifest/source; lint/none new broad perms |
| FR-007 | Telegram optional; Local Gallery usable without it | Credential absent → `UnconfiguredTelegramGateway`; local modules unchanged | PARTIAL | Backend separation; offline UI/device Phase 2 |
| FR-029 | Direct understandable Telegram setup | Provider-neutral auth flow and TDLib states implemented; no UI | PARTIAL | Live auth unverified; Phase 2 setup UI |
| FR-030 | Operations without Telegram app open | In-process TDLib adapter implements gateway; fake-tested | PARTIAL | Live/in-app service behavior unverified |
| FR-031 | Auth states phone/code/2FA/re-auth/cancel/logout | `TdlibSession`/gateway auth state mapping + tests; `TdlibTelegramGatewayTest`/`TdlibSessionTest` | PARTIAL | Fake transport only; live account flow unverified |
| FR-032 | Show account connection status | AuthStatus from real TDLib state model; no UI | PARTIAL | Live model; Phase 2 UI |
| FR-033 | Protect session/credentials at rest and out of logs/source | Random TDLib key via AES-GCM secret store (`tdlib_database_key_v1`), zeroization, redacted credentials/errors, suppressed TDLib logs, tests | PARTIAL | Real Android Keystore/device path unverified; Phase 3 audit |
| FR-034 | Logout impact + remote untouched | `logout` sends TDLib `LogOut`, clears local dirs/key/client, does not delete remote content; test | PARTIAL | Live logout/remote behavior unverified; UI copy Phase 2 |
| FR-035 | Reconnect/re-authorize | TDLib client reset/restart/auth state handling; fake tests | PARTIAL | Live reconnect/session expiry unverified |
| FR-038 | Own API ID/credential provisioning protected | Build-time env pair validation, fail-closed absent/invalid, redacted `TdlibCredentials`; inventory documents API-hash extractability | PARTIAL | No credentialed build performed; owner must provision privately; API hash extractable |
| FR-039 | Saved Messages destination | TDLib self-chat resolution/upload/download/enumerate/delete fake-tested | PARTIAL | Live Saved Messages validation unavailable |
| FR-040 | Private channel destination + membership/posting checks | Fail-closed username check, `GetChatMember`, creator/admin capability rules, tests | PARTIAL | Live channel/rights validation unavailable |
| FR-041 | Never substitute public/other destination | `isPrivateChannel` rejects any username and missing metadata; resolve re-checks ID/peer; tests | PASS | Source/fake invariant; live metadata shapes unverified |
| FR-042 | Destination selection flow | Backend `listDestinations`/`verifyDestination` implemented; no UI | PARTIAL | Phase 2 UI; live list behavior |
| FR-043 | Non-secret destination/message/file references persisted | Adapter emits TDLib chat/message/file IDs as remote references; existing Room persistence unchanged | PASS | Backend/fake tested; live ID behavior unverified |
| FR-045 | Missing destination explained/not healthy | TDLib 403/404 mapping + list/verify failure paths | PARTIAL | Live loss behavior; Phase 2 explanation |
| FR-065 | Explicit truthful item states | Live gateway state/error mapping + queue/state machine unchanged | PARTIAL | Live provider mapping unverified |
| FR-066 | Confirm only after remote success + durable reference | Adapter confirms only final `UpdateMessageSendSucceeded` with exact marker/token/size; orchestrator transaction unchanged; tests | PARTIAL | Fake/DB verified; live server confirmation unverified |
| FR-067 | Interrupted upload without false completion/fake resume | Correlation by temporary ID + bounded token reconciliation/search/history/topics tests; no byte-resume claim | PARTIAL | Live process death/account truth unverified |
| FR-072 | Duplicate prevention | Exact-token lookup + bounded fallback tests; existing idempotency/DB unchanged | PARTIAL | Live provider dedup unverified |
| FR-073 | Upload size/hash verification where supported | Local staging exact SHA-256/size; confirmation checks remote size; `canVerifyRemoteSha256=false`; download hashes bytes | PARTIAL | Remote hash not available/claimed; live limits/verification unverified |
| FR-074 | Preflight against integration limit | Conservative 4,000 MiB `maxUploadBytes` enforced before staging/send; oversize test | PARTIAL | Exact live account limit unverified |
| FR-075 | No silent degradation/splitting | Document send of verified original bytes; no conversion code; staging tests | PASS | Local/fake implementation invariant; live round-trip unverified |
| FR-076 | Rate-limit handling without flooding | TDLib 420/429/FLOOD_WAIT/retryAfter mapping tests; existing retry state machine | PARTIAL | Live flood-wait unverified |
| FR-078 | Preserve original bytes via original/document path | Exact staged bytes sent as document; fake upload/download integrity tests | PARTIAL | Live Telegram round-trip unverified |
| FR-080 | Preserve original filename/type | Safe original display name used as staged filename for `InputFileLocal`; metadata original name/MIME stored in marker; fake test | PARTIAL | Live Telegram document name/MIME behavior unverified |
| FR-082 | Show actual per-method/account limit | Conservative 4,000 MiB capability advertised; no UI | PARTIAL | Exact live limit unknown; Phase 2 UI |
| FR-093 | No Telegram app handoff for ordinary archive use | In-process TDLib adapter implements data/search/transfer/delete | PARTIAL | Live in-app behavior unverified |
| FR-094 | Download single backed-up item | TDLib download path/containment/hash tests + existing restore queue tests | PARTIAL | Live download/restore unverified; device/UI Phase 2 |
| FR-097 | Restore original bytes/filename | Adapter returns exact bytes/SHA; existing staging restore tests | PARTIAL | Live Telegram retrieval unverified |
| FR-102 | Fresh-install restore from same Telegram account | Enumeration/topics/cursor/reconciliation implemented fake-tested; existing clean-DB fake scan | BLOCKED / NOT VERIFIED | Live proof unavailable; product claim must not be made yet |
| FR-103 | Rebuild archive index without old DB | Adapter enumeration and marker parsing; bounded pagination; fake tests | PARTIAL | Live Telegram reconstruction unverified |
| FR-106 | Remote deletion does not delete local file | `deleteRemote` implementation + existing explicit remote-delete service tests | PASS | Backend/fake tested; live deletion unverified |
| FR-111 | External remote deletion detected/reported | Adapter availability/404 mapping + existing reconciliation flows | PARTIAL | Live Telegram availability unverified |
| FR-119 | Safe logs without secrets/content/auth codes | TDLib log suppression, redacted error taxonomy, no raw values in status; tests | PASS | Source/fake baseline; future call-site/Phase 3 audit |

### 9.2 Updated non-functional requirements and Phase 1 exit mapping

| PRD/plan item | Intent | Evidence | Status |
|---|---|---|---|
| NFR-006 | Missing/expired session/destination recoverable | TDLib auth/state/error mapping tests | PARTIAL — live session proof absent |
| NFR-015 | Cloud connectivity/timeouts/rate limit/outage handling | TDLib timeout/transport/rate-limit mapping tests; existing retry tests | PARTIAL — live unverified |
| NFR-018 | Sessions/credentials protected at rest, out of logs/source | Random 32-byte key via AES-GCM store; zeroization; redaction; no secrets in repo; fake secret-store tests | PARTIAL — real Keystore/device unverified, Phase 3 audit pending |
| NFR-021/NFR-022 | No false E2EE/encryption claims | Architecture docs honestly describe local key/session protection and no remote hash; TDLib logs suppressed | PASS — documentation review |
| NFR-024 | minSdk/target/ABIs/devices/perf policy selected in planning | Implementation minSdk 29/target 36; TDLib AAR min 26 and ABIs arm64-v8a/armeabi-v7a/x86/x86_64 recorded; no device matrix/perf targets | PARTIAL/BLOCKED — OD-12 remains open |
| NFR-029 | Clear boundaries | 9-module graph, no TDLib leak into pure modules | PASS — source verification |
| NFR-030 | Telegram ops testable independently with doubles | Injectable transport + deterministic fake; 44 adapter tests + 12 contract tests | PASS |
| NFR-031 | Repeatable tests | 193/193 tests pass clean local build | PASS — live/device device tests still not run |
| NFR-033 | Dependencies/reused code recorded with version/licence/purpose/risk/upgrade | Inventory updated with TDLib AAR provenance/SHA/licence/supply-chain risk; Chitralaya blocked | PARTIAL — no OSV/SPDX/scanner/transitive notices |
| Phase 1 exit: Chitralaya investigation | Architecture/backend data flows/licence recommendation | Prior P1.0/P1.3 complete enough; licence unresolved; no reuse | PARTIAL — reuse blocked |
| Phase 1 exit: Telegram capability/policy | Evidence per capability; go/no-go resolved or blocking exclusions recorded | TDLib adapter source+fake tests; owner authorization; live/service/legal not proven | PARTIAL — live validation/legal risk explicitly unverified |
| Phase 1 exit: architecture/stack/deps/contracts approved | Owner-approved architecture/contracts | Owner session blanket approval recorded in report/README/architecture; docs updated | PASS (owner session authorization) — PRD file itself untouched |
| Phase 1 exit: local media/data foundations | Approved requirements + repeatable tests | Prior 149 tests + new module; local media tests unchanged/pass | PASS — backend/automated; Phase 2 UI/device pending |
| Phase 1 exit: queue/reliability/integrity tests | Persistence/state/error/retry/rate/integrity tests | Prior tests + adapter staging/confirmation/reconcile/download/delete tests | PASS — automated; live/device not run |
| Phase 1 exit: archive reconstruction/new-install | Demonstrated or explicitly blocked with owner acceptance | Fake enumeration/clean-DB reconstruction; no live proof | BLOCKED/NOT VERIFIED live — must not claim live |
| Phase 1 exit: original-file integrity/limits | Verified for selected path; no silent degradation | Exact-byte staging/hash/document send/download tests; conservative 4,000 MiB; no live limit proof | PARTIAL — live round-trip/limits unverified |
| Phase 1 exit: copy relationships/deletion semantics | Safe backend contracts | Prior tests + TDLib logout/remote delete separation tests | PASS — backend/fake |
| Phase 1 exit: baseline security/privacy | Review/tests, no hidden critical/high | Baseline controls/tests; new secret/log/path/public-channel hardening; device Keystore/Phase 3 pending | PARTIAL — no device/Phase 3 audit |
| Phase 1 exit: unit/integration/build/CI tests | Relevant tests pass; unrun marked | 193/193 tests, lint 0 errors/9 warnings, debug APK, clean-tree local build; implementation-commit CI verified and main post-merge CI verified in handoff (see §11) | PASS for automated/build with live/device explicitly unrun |
| Phase 1 exit: deliverables/report | Traceable report evidence/limits/owner decisions | This report, prior reports preserved, updated docs | PASS |
| Phase 1 exit: no Phase 2 started | Phase boundary observed | No UI/screens added; README/architecture state Phase 2 unstarted | PASS |

## 10. Implementation details

| File/module | Change | Why required | PRD/backlog IDs | Review/test evidence |
|---|---|---|---|---|
| `settings.gradle.kts`, `gradle/libs.versions.toml`, `core/telegram-tdlib/build.gradle.kts`, `consumer-rules.pro` | Added `:core:telegram-tdlib` Android library, TDLib catalog alias/dependency, consumer ProGuard keep rule | Module boundary for live TDLib gateway while keeping pure modules JVM-testable | FR-038/039/040; T08–T11 | Gradle compile/assemble, 44 module tests |
| `TdlibCredentials.kt` | Build-time credentials validation/redaction; `from` returns null fail-closed on absent/malformed | Protect credential handling; app can stay fail-closed | FR-038/NFR-018 | 4 tests |
| `TdlibClient.kt` | Internal transport abstraction; real lazy `Client` factory with suppressed logging; fake injectable for tests | Avoid native library in JVM tests; keep TDLib-specific details inside module | T08/NFR-030 | 44 tests run without JNI load; source review |
| `TdlibStorage.kt` | App-private directory config/non-secret client identity fields | Clear storage boundaries | NFR-018 | Used in tests/source |
| `TdlibSession.kt` | Client lifecycle, encrypted DB key generation/store/zeroize, parameter setup, auth projection, caches, send correlation, logout/cancel/reset, chat/topic/download helpers | Secure user-account session foundation | FR-031–035, FR-039/040, NFR-006/018 | 5 session tests + gateway auth tests |
| `TdlibCaption.kt` | Marker line + exact `FCG-TOKEN=` line building/parsing, 1024 limit | Reconcile FCG items without extra state or ambiguity | FR-067/072/078/080 | 5 tests |
| `TdlibUploadStager.kt` | Bounded staging, filename safety, declared size/hash verification, cancellation cleanup, orphan cleanup | Original-byte preservation and revocable pre-send verification | FR-073/075/078/079 | 7 tests |
| `TdlibError.kt` | Redacted TDLib error taxonomy/rate-limit/auth/file-size/destination/404 mapping; transport/timeout exceptions | Honest retry/error behavior without leaking raw TDLib details | FR-065/068/069/076, FR-118/119 | 6 tests |
| `TdlibTelegramGateway.kt` | Live gateway: auth methods, destination list/verify, upload with confirmation, token reconciliation with bounded search/history/topics, download with path containment/hash, cursor enumeration, delete, availability | Complete TDLib implementation of `TelegramGateway` | FR-029–045, FR-065–078, FR-093–106, FR-111 | 17 gateway tests |
| `app/build.gradle.kts` | `buildConfig` fields, env credential parsing/validation (paired/positive ID/hex hash), module dependency | Secure private credential injection; fail-closed default | FR-038/NFR-018 | Source inspection; no-credential build; partial-pair negative check |
| `app/src/main/kotlin/com/fcg/app/AppContainer.kt` | Select `TdlibTelegramGateway` when credentials valid; pass TDLib dirs/staging; otherwise unconfigured gateway | Wire live adapter into composition root without changing local/data contracts | FR-007/038/039/040 | App compiles; existing `AppWiringTest` fail-closed path passes |
| `app/src/main/AndroidManifest.xml` | Added `INTERNET` permission with explanation | Required for live Telegram network operations | FR-029/030 | Manifest diff/source; lint 0 errors |
| `.github/workflows/ci.yml` | Added `:core:telegram-tdlib:testDebugUnitTest` | Verify new module in CI without credential secrets | T01/NFR-031 | CI run (see §11) |
| `README.md`, `docs/architecture/phase-1-backend-foundations.md`, `docs/dependencies/dependency-inventory.md` | Updated status, module/architecture, TDLib design/limitations, credential env docs, AAR provenance/licence/supply-chain risk | Keep project documentation truthful for Phase 2 handoff | Reporting/documentation | Source/doc review |
| `core/telegram-tdlib/src/test/...` | 7 test files (fake transport/backend + 44 tests) including hardening regressions | Verify safety/behavior without native service | NFR-030/031 | All 44 pass |

**Behavior/state notes.** The adapter preserves existing `TelegramGateway` method signatures, Room schema v1, queue/domain state machines and local/remote copy separation. No UI, no hosted server, no telemetry/ads/paid SDK and no Chitralaya code were added. The credential-present app path builds successful (`:app:compileDebugKotlin`/`assembleDebug`), but no run with real credentials was executed.

## 11. Testing and build evidence

| Test/build | Exact command or workflow | Environment/device | Result | Evidence link/output | Notes |
|---|---|---|---|---|---|
| Local unit/Robolectric tests (clean-tree) | `./gradlew clean :core:model:test :core:security:test :core:telegram-api:test :core:telegram-tdlib:testDebugUnitTest :core:database:testDebugUnitTest :core:data:testDebugUnitTest :core:media:testDebugUnitTest :core:work:testDebugUnitTest :app:testDebugUnitTest lintDebug assembleDebug --console=plain --no-daemon` | Linux aarch64, JDK 21.0.13.1, Gradle 9.9.4, Android SDK 36/build-tools 36.0.0; no device | **BUILD SUCCESSFUL in 1m 26s**; **193/193 tests**, 0 failures, 0 errors, 0 skipped | `/tmp/opencode/phase1-clean-verification.log`; test XML summary in this session | Gradle build cache enabled (190 tasks executed, 156 from cache, 25 up-to-date); counts from generated XML. Breakdown: `:core:model` 41, `:core:security` 9, `:core:telegram-api` 12, `:core:telegram-tdlib` 44, `:core:database` 8, `:core:data` 52, `:core:media` 16, `:core:work` 7, `:app` 4 |
| Telegram adapter tests | `:core:telegram-tdlib:testDebugUnitTest` as part of full run | JVM/Robolectric unit tests, fake TDLib transport; no `tdjni`/device/network | **44/44 passed** | Classes: TdlibCaptionTest 5, TdlibCredentialsTest 4, TdlibErrorsTest 6, TdlibSessionTest 5, TdlibTelegramGatewayTest 17, TdlibUploadStagerTest 7 | Tests cover fail-closed credentials, key storage/reuse/zeroization, auth state projection, unsupported challenge redaction, logout/cancel local cleanup, destination filtering/public exclusion, upload original/staging/caption/size confirmation, rate limits, reconciliation search/history/topics, download path containment/hash, cursor enumeration, delete revoke semantics, availability |
| Integration/Robolectric tests (included in clean-tree row) | `:core:data:testDebugUnitTest` (52), `:core:media:testDebugUnitTest` (16), `:core:database:testDebugUnitTest` (8), `:app:testDebugUnitTest` (4) | Linux aarch64 JVM/Robolectric; no device | **Passed** (80/80 within the 193/193 total) | Test XML summary in this session | Covers Room/repository/orchestrator integration, media/Robolectric, and fail-closed app wiring; no instrumented device run |
| Live Telegram tests | None executed | No credentials/account; no network calls made | **Not run** | N/A | Must not be inferred from fake tests |
| Instrumentation/UI tests | None executed | No usable `adb`/device/emulator; Phase 1 has no UI screens | **Not run** | N/A | Phase 2 UI/instrumentation not started |
| Lint | `lintDebug` as part of full clean build | Same host/toolchain | **0 errors / 9 warnings** | SARIF under `build/reports/lint-results-debug.sarif`; parsed this session | Warnings: compileSdk 37 suggestion ×6 modules (`GradleDependency`), `OldTargetApi`, `DataExtractionRules`, `MissingApplicationIcon` — known non-fatal; new module contributes 1 compileSdk warning |
| Debug APK build | `assembleDebug` as part of full clean build | Same host/toolchain | **BUILD SUCCESSFUL**; APK **97,695,940 bytes**, SHA-256 `b09d9b3f10432a2113c3acc41060e319a1d3f8202f2312c1160da7efa9c6c04f` | `app/build/outputs/apk/debug/app-debug.apk`; `sha256sum`, `unzip -l`, `apksigner verify --print-certs` | Contains `libtdjni.so` for `arm64-v8a` (20,773,544 B), `armeabi-v7a` (17,095,520 B), `x86` (23,330,992 B), `x86_64` (24,995,808 B); signed with Android Debug cert; no release signing |
| Credential-gate negative check | `FCG_TELEGRAM_API_ID=<synthetic partial value> ./gradlew :app:generateDebugBuildConfig --console=plain --no-daemon` (expected failure; no value echoed) | Same host/toolchain; env set only for this subprocess | **Expected configuration failure** (exit 1, `BUILD FAILED in 34s`) with `FCG_TELEGRAM_API_ID and FCG_TELEGRAM_API_HASH must be provided together`; synthetic value not echoed | `/tmp/opencode/partial-credential-check.log`; `VALUE_ECHOED=no` | Confirms partial env pairing rejection; valid credentialed build/run not performed |
| GitHub Actions (branch implementation commit) | Push of `a7fde4261136645250a602c1767ae4de937e1627` to `p1.1-implementation`; workflow `.github/workflows/ci.yml` | GitHub `ubuntu-latest`, Temurin JDK 21, Android SDK 36/build-tools 36.0.0; no credential secrets | **success** — run [50981062515](https://github.com/arlina2410-hub/free-cloud-gallery/actions/runs/50981062515); artifact `fcg-debug-apk` downloaded (97,695,940 bytes) | `gh run view` showed all steps success; `gh run download` artifact `app-debug.apk` 97,695,940 bytes (SHA-256 `ff33e783c1baeb19413d0c2f80dd5aca78720baa940d4ee8ef755ac5163ff3f6`, differing from local only by debug signing) | Same 193 tests/lint/APK task set without credentials; fail-closed build |
| GitHub Actions (main post-merge) | Fast-forward merge/push of this report commit tree to `main` | Same GitHub environment | **Verified in final delivery handoff** — run ID/status and artifact check recorded there | `gh run view/download` output in final handoff | Report commit contains no source/build/workflow changes relative to the verified implementation commit; same workflow runs on `main`; artifact `fcg-debug-apk` |
| Physical-device tests | None executed | No usable adb/device/emulator | **Not run** | N/A | No instrumentation/UI, Keystore, permission, Doze/OEM, process-death or performance claims |
| Performance benchmarks | None executed | No device/targets | **Not run** | N/A | Bounded buffers are code/test properties, not measured performance |

No failed or skipped automated tests were observed. No live/device/performance test was marked passed.

## 12. Performance and reliability evidence

| Metric | Target and approval source | Test workload/device | Measured result | Status / limitation |
|---|---|---|---|---|
| Initial media discovery | No approved numeric target (OD-12 open) | No device/large library | Not measured | Not verified; prior Robolectric functional tests only |
| Large-library responsiveness | No approved numeric target | None | Not measured | Not verified |
| Memory use | No approved numeric target | No profiling; staging/download use 64 KiB streaming buffers by source | Not measured | Functional bounded-buffer design only; no memory profiling |
| Queue/retry recovery | Phase 1 automated correctness | Fake transport/Robolectric unit tests | 193/193 tests pass including retry/reconciliation/queue cases | No process-death/reboot/device test; live network unverified |
| Upload/download integrity | Preserve original bytes; no silent degradation | Fake transport tests (staging size/hash, download hash/path, caption/token) | Exact bytes/hash asserted in tests; no live round-trip | Live TDLib/native/Telegram behavior unverified; no remote content hash available |
| Archive reconstruction | Fresh-install strategy with bounded scan/cursor | Fake transport + prior clean-DB Robolectric test | Functional fake tests pass | Live Telegram reconstruction unverified; FR-102 not claimed supported |
| Cache/storage growth | No approved policy (OD-17 open) | Source cleanup tests: staging removed on outcome/orphan, TDLib dirs deleted on logout | Functional cleanup tests pass; debug APK ~97.7 MB (93.2 MiB) with 4 ABIs | No device cache measurement/eviction policy; APK size growth noted |
| Battery/network behavior | No approved targets; constraints in code | No device/network measurement | Not measured | Not verified; live TDLib network/background behavior unverified |

## 13. Security and privacy

| Finding/control | Asset/trust boundary | Evidence | Severity/status | Mitigation or follow-up |
|---|---|---|---|---|
| Build credentials absent/invalid → fail-closed | App startup / Telegram credentials | `TdlibCredentials.from`, BuildConfig validation; `AppWiringTest` no-credential test; 4 credentials tests + partial-pair negative check | Control implemented | Real credentialed build not run; keep secrets in private env/secret manager; API hash extractable from distributed APK (not a user secret) |
| TDLib session/database key protection | Stored Telegram session/database | Random 32-byte key per device via `AesGcmSecretStore` alias `tdlib_database_key_v1`, Keystore alias `fcg_secret_key_v1`, zeroized copy, key reuse tests, logout/cancel deletion tests | Baseline implemented; **device Keystore path unverified** | Validate on real Android device(s) and Phase 3 review; ensure no plaintext key logs/exports |
| Sensitive input/error/log handling | Phone/code/password/API hash/raw TDLib errors | Transient validation; `AuthStatus` safe detail; redacted `TdlibErrors`; `TdlibCredentials.toString` redacts hash; TDLib log handler no-op + empty log stream/verbosity 0 | Baseline implemented/tested | No live TDLib log test on device; Phase 3 call-site/logcat review |
| Download path containment | TDLib cache/local files | Canonical path check under app-private `filesDirectory`; regression test rejects outside path as `INTEGRITY_MISMATCH` | Implemented/tested | Real TDLib local path behavior to validate on device |
| Public-channel substitution | Destination identity/private-channel policy | `isPrivateChannel` rejects any username and fails closed when `usernames == null`; resolve re-checks destination ID/peer and member/capabilities; tests | Implemented/tested (fake) | Live TDLib username/channel metadata semantics unverified |
| Original-byte integrity and staging cleanup | Original media / upload cache | Staging verifies filename safety/size/SHA-256, rejects growth/truncation/mismatch, cancellation cleanup, orphan cleanup; receipts only after matching marker/token/size; tests | Implemented/tested (fake) | Real TDLib/native/Telegram upload preservation and limits unverified |
| Credential leakage in APK | Distributed application | API hash in BuildConfig is extractable by design; no keys/session/credentials in source/reports/CI/fixtures | Known residual risk documented | Do not treat API hash as secret; protect user session/key; owner/legal must confirm Telegram application credentials usage/terms |
| Local/remote destructive-action separation | Local media vs Telegram backup | Existing separate delete semantics unchanged; TDLib logout/delete remote tests and `revoke` behavior tests; reset only local dirs/key | Implemented/tested (fake) | Live delete/revoke/permission loss/race validation pending |
| Permissions/manifest exposure | Android platform | `INTERNET` added; no broad storage permission added; backup extraction/cleartext disabled; WorkManager inherited components already recorded | Baseline reviewed | Phase 2/3 review of permission/build flavors, exported library components and network policy |
| Supply chain / TDLib prebuilt | Native dependency/APK | AAR SHA-256, POM BSL-1.0, source commit and metadata recorded; consumer ProGuard; no OSV/SPDX scan | Risk documented | Re-verify artifact/native binaries before public distribution; consider NDK build from upstream later; run OSV/SPDX in Phase 3 |
| Telegram API Terms / specialized client | External service/platform compliance | Owner authorized TDLib path; prior P1.0 terms review recorded unresolved policy risk | **Open external/legal risk** | Obtain legal/policy review before distribution; do not claim Telegram endorsement/compliance |

**Handed to Phase 3:** comprehensive threat model/trust-boundary review; Android Keystore and session storage device tests; TDLib native/JNI attack-surface review; real auth-host/biometric lifecycle; merged manifest/component/permission audit; logcat/CI secret scan; dependency vulnerability/SPDX/transitive licence scan; certificate/pinning/network review; backup/export/deep-link/lifecycle review; TDLib update/supply-chain policy; abuse-case testing. No critical/high finding was identified in the implemented/tested scope, but live/device/Phase 3 verification is incomplete.

## 14. Open decisions and risk register

| ID | Decision/risk | Evidence and impact | Options/recommendation | Owner action | Status |
|---|---|---|---|---|---|
| OD-01 | Telegram integration method | TDLib user-account path implemented/tested with fake transport; Bot API previously rejected for Saved Messages/current needs | Continue TDLib with controlled live validation; revisit if policy/live proof fails | Owner approved TDLib path/decisions 2026-12-22; live validation acceptance still needed | **Owner-approved technical path; live proof open** |
| OD-02 | Telegram API terms/legal compliance | P1.0 review found specialised gallery/backup client obligations unresolved; TDLib does not resolve policy | Obtain authoritative clarification/legal review before distribution; document limitations; do not broaden into messenger | Owner risk acceptance for implementation; legal decision remains | **Open release/platform risk** |
| OD-03 | Saved Messages support | Adapter supports self chat via TDLib; fake tests pass; no live proof | Controlled live test on test account/device | Provide account/device or authorize live validation process | **Unverified live** |
| OD-04 | Private channel support/membership/posting | Adapter checks private usernames/member rights/capabilities; fake tests; no live proof | Controlled live test incl. admin/read-only/restricted/public channels | Provide test channel/account | **Unverified live** |
| OD-05/06/07/10/11/13–18 | Other product decisions (existing media, hidden, edit version, charging, schedule, auth timeout, full restore, local lock, album organization, cache, monetization) | Prior P1.3 register preserved; no new implementation in these areas | Resolve before corresponding Phase 2/3 work; defaults remain conservative/documented | Owner decision | **Open — prior statuses unchanged** |
| OD-12 | minSdk/target/ABI/reference devices/performance baseline | Implementation minSdk 29 / compile+target 36; TDLib AAR minSdk 26, ships arm64-v8a/armeabi-v7a/x86/x86_64; no device/perf matrix or measurements | Owner to approve support policy; evaluate ABI splits/App Bundle and test devices; owner wants broad device support — validate low-RAM/storage Android 10+ devices | Owner decision + devices | **Open — device/performance acceptance blocked** |
| Chitralaya licence/reuse | GPL-3.0 vs Apache-2.0 discrepancy | Prior P1.0/P1.3 evidence; no code copied | Keep learn-only/no-reuse; obtain legal/upstream clarification before any reuse | Owner/legal | **Open — reuse blocked** |
| TDLib supply chain | Community prebuilt AAR 0.1.6/BSL-1.0; 4 native ABIs ~86 MB; no NDK build; no OSV/SPDX scan | Artifact SHA/source commit/metadata inspected; debug APK ~97.7 MB (93.2 MiB) | Re-verify before distribution; Phase 3 scan; consider official-source NDK build and ABI splits | Owner/Phase 3 | **Recorded residual risk** |
| API hash extractability | Application API hash embedded in APK can be extracted | By design/documented; user session key protected separately | Treat as app identifier; protect session/key; confirm Telegram terms allow distribution credentials | Owner/legal | **Known residual risk** |
| Live/device validation | No credentials/account/device/emulator/NDK | Local clean tests/CI pass; live/native/device features unverified | Run controlled credentialed device test suite before claiming live backup/restore | Owner provide credentials securely + test account/device | **Explicit limitation** |
| TDLib topic/search semantics | Server tokenization/topic-mode Saved Messages behavior unverified | Bounded search + exact history/topic fallback implemented/tested fake | Live test; adjust bounds/protocol if server behavior differs | Owner/engineering validation | **Unverified live** |
| Archive scan timestamp observation (P1.3 F-02) | Existing `CONFIRMED` record timestamp not refreshed on scan match | Prior low-risk observation unchanged | Optional follow-up | Owner/Phase 3 | **Open low-risk observation** |
| Lint warnings | 9 non-fatal warnings (compileSdk37 ×6, target API, data extraction rules, missing app icon) | Lint output; no errors | Address in Phase 2/owner UI/compileSdk decision; not hidden | Owner/Phase 2/3 | **Known non-fatal** |

## 15. Backlog status

| Task ID | Description | Status | Evidence | Remaining work / blocker |
|---|---|---|---|---|
| T01 | Project/toolchain/CI baseline | **Complete (local + CI)** | 9-module Gradle build, clean-tree local 193 tests, lint 0 errors/9 warnings, debug APK; implementation CI verified and main post-merge CI verified in handoff | minSdk/target/deps policy still needs OD-12/owner formalization; debug-only evidence; lint warnings |
| T02 | Pure domain model/state machine/policy/error taxonomy | **Complete** | Prior 41 model tests unchanged/pass | Later ODs remain owner decisions |
| T03 | Permission-aware local media catalogue + metadata/SAF foundation | **Complete for Phase 1 backend / Partial overall** | Prior media 16 tests + data integration; unchanged/pass | No Phase 2 runtime permission/UI or physical-device/large-library evidence; OD-12 |
| T04 | Persistence v1/schema export/migrations/constraints | **Complete for v1** | Room v1 schema/tests 8 pass; unchanged | Future schema changes need real migrations/upgrade tests |
| T05 | Durable queue/orchestration + WorkManager pump | **Complete (automated/in-process)** | Prior data/work tests pass; adapter integrates via unchanged gateway contract | Device background/Doze/OEM and live adapter process-death unverified; restore residual limitations persist |
| T06 | Baseline security contracts/auth gate/redaction/logging | **Partial** | Security 9 tests + app wiring; new key/log/credential safeguards/tests | Real auth host/BiometricPrompt, Android Keystore/device test and Phase 3 audit pending |
| T07 | Provider-neutral TelegramGateway contract + fakes/contract harness | **Complete** | `:core:telegram-api` 12 tests unchanged/pass | Live adapter now implemented; platform policy/live validation pending |
| T08 | TDLib/native integration, auth/session lifecycle, secure storage | **Implemented / automated-tested; live/device NOT VERIFIED** | `:core:telegram-tdlib` TdlibSession/TdlibClient/TdlibCredentials/TdlibStorage + 14 tests; key lifecycle tests; AAR packaged for 4 ABIs | Live native/JNI init, real credentials/auth, Android Keystore/device and Telegram enablement pending |
| T09 | Destination verification + Saved Messages/private-channel operations | **Implemented / automated-tested; live NOT VERIFIED** | TdlibTelegramGateway destination/capability logic + tests incl. public/missing-username fail-closed | Live account/channel/posting-rights validation pending; OD-03/04 |
| T10 | Original-file upload/download/restore adapter + limits/integrity/errors | **Implemented / automated-tested; live NOT VERIFIED** | TDLib staging/caption/send/download/error tests + prior data/media tests | Live limits/round-trip/rate-limit/download/device restore proof pending; remote hash unavailable/honest |
| T11 | Archive reconstruction/reconciliation/fresh-install proof | **Implemented (fake) / live BLOCKED** | Cursor/topic/search/history fallback tests + prior clean-DB fake scan tests | Live fresh-install/reconstruction proof unavailable; FR-102 not claimed supported |
| T12 | Performance/device baseline/release evidence | **Not started / blocked** | No benchmarks/reference devices/matrix/release signing; debug APK ~97.7 MB (93.2 MiB) | OD-12, physical devices, performance targets, release signing/publication later |
| P1.1/P1.2/P1.3 | Prior implementation/report increments | **Complete for authorized historical scopes; preserved** | Commits/reports/CI preserved; prior reports unchanged | Their historical PARTIAL/BLOCKED findings remain as dated evidence; superseded live-adapter gap by this owner-directed work |
| Owner-directed Phase 1 completion | TDLib adapter + credential/session wiring + docs/CI + merge to main | **Complete for authorized implementation delivery; live/device validation NOT VERIFIED** | Implementation `a7fde4261136645250a602c1767ae4de937e1627`, report commit, clean-tree 193 tests, implementation CI verified, docs updated, main merge/post-merge CI verified in handoff | Private credentialed device/live validation + release/legal/Phase 2 handoff items listed in §16 |

## 16. Limitations and unverified areas

1. **Live Telegram behavior was not tested.** No `FCG_TELEGRAM_API_ID`/`FCG_TELEGRAM_API_HASH` values existed in the environment, no controlled Telegram test account was available, and no network call was made. Real TDLib native initialization/JNI loading, phone/code/2FA authorization (and actual challenge variants), Saved Messages/private-channel discovery, posting/membership rights, upload/download of original files, server marker/caption preservation, deletion/revocation, enumeration/topic mode, search behavior, rate limits, account-specific limits, logout and fresh-install reconstruction remain unverified. Fake-transport tests prove internal adapter logic only.
2. **No physical-device/emulator/instrumentation/Keystore evidence.** `adb` could not execute and no device/emulator was attached; no Android Keystore operation, real `AesGcmSecretStore` device behavior, real auth flow UI, lifecycle/rotation, background/Doze/OEM, process death/reboot, low storage, battery or performance measurements were run. Robolectric `AppWiringTest` exercises the no-credential fail-closed gateway and in-memory/fake secret paths, not native TDLib or Android Keystore.
3. **No credentialed build.** All local/CI builds lacked credentials and assembled the fail-closed app path (`UnconfiguredTelegramGateway`). The `BuildConfig` env injection/`TdlibTelegramGateway` selection path was compiled/source-reviewed, and `TdlibCredentials`/gateway unit tests cover parsing and behavior, but no APK with real credentials was assembled, installed or run here. The owner should perform a private credentialed build/test with `FCG_TELEGRAM_API_ID`/`FCG_TELEGRAM_API_HASH` kept outside Git/logs/reports.
4. **Telegram policy/legal compliance is not established.** TDLib being official does not prove the specialised gallery/backup user-account client complies with current Telegram API Terms/third-party obligations; this remains a release/platform/owner risk. No Telegram branding claim/approval exists; no Premium prerequisite was added.
5. **Prebuilt community TDLib supply chain.** `io.github.tdlib-android:core:0.1.6` is a Maven Central community distribution (BSL-1.0), not an official Telegram Android AAR; source commit/artifact SHA-256/metadata were inspected but not independently rebuilt, and no OSV/SPDX/transitive licence scan or dependency verification/locking was run. Native `.so` files were not executed in tests.
6. **APK size/distribution.** Debug APK is ~97.7 MB (93.2 MiB) due four uncompressed ABI libraries (~86 MB); no release/minified/split/App Bundle build, signing or publication exists. OD-12 ABIs/device/performance policy remains unapproved; minSdk 29 chosen while AAR supports minSdk 26; Android SDK 37 lint recommendations remain warnings.
7. **Chitralaya licence/reuse remains unresolved.** No Chitralaya code/assets were used; GPL-3.0 vs Apache-2.0 discrepancy and F-Droid/source provenance require owner/legal/upstream resolution before any reuse.
8. **Phase 1 backend residual limitations from P1.3 remain** where not superseded: explicit-duplicate restore process-death extra copy risk; pending MediaStore rows not adopted; lease-loss publish-before-DB untracked file risk; MediaStore row-ID reuse; SAF restore deferred; no general cache eviction/clear UI; archive scan existing-confirmed timestamp observation; denied active-destination switch retains prior active; no real local-auth host; Phase 2 UI absent. These are documented, not fixed by this task.
9. **Phase 2/Phase 3 not started.** No screens/UI/visual design, BiometricPrompt/device credential host, viewer/editor/share, dedicated security audit, penetration testing, release signing or Final Check was performed. No hidden critical/high finding is claimed to be closed by Phase 3 because Phase 3 has not run.
10. **Performance/reliability measurements.** No numeric targets approved (OD-12/OD-17) and no benchmarks/profiling run; bounded 64 KiB buffers and cursor/search limits are source/test properties, not measured device performance or network consumption.

## 17. Final status and handoff

**Status: COMPLETE for the owner-directed Phase 1 implementation and repository delivery, with live Telegram service and physical-device/Keystore/instrumentation/performance validation NOT VERIFIED.** Phase 1 is handed to the owner for Phase 2 against the documented interfaces; the remaining live/device/legal validation items must stay visibly unverified until executed.

**Why this status is justified.** The owner explicitly approved the Phase 1 decisions and directed completion and delivery to `main`. All requested code scope for the previously missing live Telegram foundation is implemented in a new tested module, wired into the fail-closed app, documented with accurate provenance/risks/limitations, covered by 193 passing automated tests on a clean-tree local build and CI for the implementation commit, and delivered by merging this report commit to `main` normally (post-merge `main` CI verified in final handoff). At the same time, the report does not convert fake-transport tests into live-service/device proof or claim policy compliance: the environment had no credentials, controlled Telegram account, device/emulator or NDK, so those checks were not run and are listed explicitly in §§7, 11, 13, 14 and 16.

**What the owner should do next.**

1. Start Phase 2 using the stable Phase 1 contracts; do not enable live Telegram backup/restore claims until private credentialed device validation is completed.
2. Configure `FCG_TELEGRAM_API_ID` and `FCG_TELEGRAM_API_HASH` only in the private build environment/secret manager (and protected CI secrets if desired); never commit/paste/log values. Run a controlled test-account/device validation covering §16 item 1–3 before relying on live behavior.
3. Obtain Telegram API Terms/legal review for the specialised gallery/backup user-account client before distribution; resolve OD-12 device/ABI/performance baseline and relevant other ODs for Phase 2.
4. Keep Chitralaya reuse blocked unless licence provenance is clarified and approved; run OSV/SPDX/dependency verification in Phase 3.
5. Decide distribution approach (ABI splits/App Bundle/release shrinking/signing) for the ~86 MB TDLib native library footprint before public builds.

**What is authorized next.** Phase 2 frontend work per the owner's stated sequence, using the documented Phase 1 backend contracts; private live/device validation as owner supplies secure credentials/account/device. Phase 3 and Final Check remain future explicit owner steps.

**What must not start yet.** Claiming live Telegram/fresh-install/physical-device success without executing those tests; Phase 3 comprehensive audit/final acceptance; release signing/publication; Chitralaya code reuse; adding hosted services, paid services, telemetry/ads or Premium prerequisites; changing `PRD.md` or historical reports.

**Phase boundary confirmation.** Phase 1 backend delivery is complete for the authorized implementation scope; Phase 2 has not been started in this task, and Phase 3 has not been started.

## Report integrity declaration

I have not fabricated source inspections, test results, build results, performance measurements, workflow links, device results, repository revisions, credentials or security findings. Claims are labelled according to evidence actually available: source inspection at recorded revisions, local JVM/Robolectric/fake-transport tests and builds actually run, and GitHub Actions runs/artifacts actually queried. Live Telegram, physical-device, Keystore, instrumentation, performance and release-signing verification were not run and are explicitly marked NOT VERIFIED/blocked. No credential values or session data were written, logged or committed. Unverified items and remaining risks are disclosed above. `PRD.md`, `AGENTS.md`, `SKILL.md`, prompts, phase plans and historical reports were preserved unchanged.
