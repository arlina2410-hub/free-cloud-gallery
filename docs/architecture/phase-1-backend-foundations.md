# FCG Phase 1 Backend Foundations — Architecture and Trade-offs (P1.1)

Status: engineering record of the local P1.1 implementation (2026-12-21). This document describes
what was built for the authorized P1.1 increment. It does not approve or revise `PRD.md`, does not
close any owner decision (OD-01/OD-02/OD-12 and others remain open), and does not make the
architecture/stack/product approval gates disappear. The owner's session instruction authorized
this implementation run locally; any final adoption of stack, minSdk, or dependencies still requires
the product owner's recorded review.

## 1. Module graph

```mermaid
graph TD
    app[:app Android application<br/>composition root] --> model[:core:model<br/>pure Kotlin domain]
    app --> security[:core:security<br/>pure Kotlin]
    app --> tgapi[:core:telegram-api<br/>pure Kotlin]
    app --> database[:core:database<br/>Android Room]
    app --> data[:core:data<br/>Android services]
    app --> media[:core:media<br/>Android media I/O]
    app --> work[:core:work<br/>WorkManager integration]
    tgapi --> model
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

Dependency direction is one way. `:core:model` has no Android or third-party runtime dependency.
`:core:security` and `:core:telegram-api` are JVM modules so their contracts cannot accidentally
depend on Android framework types. `:core:media` depends only on `:core:model` (plus AndroidX Exif);
it does not touch the database. `:core:data` owns coordination and transactions; `:core:work` is a
thin WorkManager adapter around `BackupOrchestrator`; `:app` is the only composition root.

## 2. Key decisions and trade-offs

| Decision | Rationale | Trade-off / limitation |
|---|---|---|
| Kotlin multi-module Android project, no Hilt/Compose/UI framework in P1.1 | Enforces boundaries and keeps Phase 1 testable on the JVM/Robolectric without committing to a Phase 2 UI stack | Manual dependency wiring in `AppContainer`; no screens/Activity exist yet |
| Reactor-style state machine in `:core:model` (`WorkStateMachine`, `RetryStateMachine`, `LeaseRecovery`) | Confirmation invariants are testable without database or network; illegal transitions rejected | Orchestrator must persist every transition explicitly through repository methods |
| Room v1 with exported schema, explicit migration array, no destructive fallback | Durable local/remote/queue state and upgrade safety; schema checked into `core/database/schemas/` | `MIGRATIONS` is empty because v1 is initial; any future schema change must add a real migration |
| `TelegramGateway` provider-neutral interface with deterministic fake and fail-closed production placeholder | Lets orchestration, idempotency, reconstruction and restore be tested now without choosing Bot API/TDLib or assuming Telegram policy compliance | No live Telegram adapter, account lifecycle, Saved Messages/private-channel proof, or network permission exists yet |
| `UnconfiguredTelegramGateway` in `:app` | Fails closed (AUTH_REQUIRED/UNAVAILABLE) and makes no network calls while OD-01/OD-02 are unresolved | No upload or restore can succeed in the assembled app until an approved adapter is supplied |
| Original bytes are always streamed; SHA-256 + byte count verified | Preserves originals; detects changed local files, tampered receipts, corrupt downloads and ambiguous uploads | No remote hash verification is claimed unless a gateway advertises it; live API verification remains unproven |
| Upload confirmation commits remote record + `CONFIRMED` in one transaction from `VERIFYING` | Prevents showing unconfirmed work as backed up if the process dies between remote success and local persistence | Orphan remote items can remain after process death; reconciliation via client token handles the ambiguous outcome |
| Restore stages download in app cache, verifies size/hash, then inserts MediaStore item with `IS_PENDING=1` and publishes only after a second verification | Prevents partial/corrupted files appearing in the user's gallery; on retry after process death between publication and database commit, an exact size/SHA-256 matching same-name published row is adopted via `reuseVerifiedExistingFile` without duplicate bytes or rows | Startup cleanup removes orphaned `fcg-restore-*.part` files from process death while preserving active and unrelated files; low-storage preflight is a snapshot, not a guarantee; pending rows are not adopted; explicit-duplicate crash retry remains a residual cross-store risk |
| MediaStore identities `mediastore:images:<id>` / `mediastore:video:<id>` and SAF identities `saf:<documentId>` | Stable per-source identity; safe re-indexing; no raw path dependency | MediaStore row IDs can be reused after deletion/recreation by the OS; this is a known residual risk to validate further |
| Restore target reference format `mediastore:<images|video|downloads>[:relative/path]` | Persistable, validated target with no arbitrary filesystem paths; rejects traversal | Only MediaStore targets supported in P1.1; SAF restore destinations are deferred |
| Permission mapping treats Android 14+ selected-photos access as `PARTIAL`, never `FULL` | Truthful UX/data contract; partial/denied discovery never marks unseen local items `MISSING` | Full-scan completeness is only claimed when state is `FULL`; partial library coverage is intentionally incomplete |
| WorkManager on-demand initialization via `Configuration.Provider`; immediate and delayed wakeups use separate unique work names | Custom `WorkerFactory` injects the queue runner; delayed wakeup can be replaced without cancelling an in-flight pump | Constraint changes do not yet have a dedicated system callback; the worker schedules a 15-minute fallback wakeup and the future UI/lifecycle must kick immediately when conditions change |
| Fail-closed local auth provider in `:app` | The Backup Gallery starts locked and cannot unlock until a real BiometricPrompt/device-credential host exists | Users cannot unlock Backup Gallery in P1.1; real system authentication is deferred to the Phase 2 UI |
| AES-256-GCM secret envelopes with non-exportable Android Keystore key and atomic private-file backend | Provides the security boundary without storing plaintext secrets in DB/logs/backups | No Telegram secrets are written yet; Android Keystore path is not exercised by Robolectric tests and needs device verification |
| No Chitralaya code or assets used | Licence discrepancy remains unresolved; no copied/derived code | All implementation was written independently against the PRD and P1.0 evidence |
| minSdk 29 / compile+target 36 for this implementation | Matches the P1.0 engineering proposal and available SDK 36 | OD-12 is still open; this is an engineering choice for the increment, not owner-approved support policy |

## 3. Domain invariants

- `CONFIRMED` only for `UPLOAD`, and only from `VERIFYING` with evidence
  `remoteAccepted && remoteReferencePersisted && !integrityMismatch`.
- `COMPLETED` only for non-upload work and only from `VERIFYING` with operation-specific,
  non-mismatch evidence: `RESTORE` requires `localRestorePersisted`; `VERIFY_REMOTE` requires
  `remoteAvailabilityChecked`; `DELETE_REMOTE` requires `remoteDeletionConfirmed`; `RECONCILE`
  requires `reconciliationCompleted`. Upload work uses `CONFIRMED` instead, and `COMPLETED` is
  rejected for uploads.
- Active states (`PREPARING`, `UPLOADING`, `DOWNLOADING`, `VERIFYING`) are only requeued by
  `LeaseRecovery.recoverIfExpired`; manual cancellation/failure cannot fake progress.
- Each orchestrator instance uses a unique lease owner id (`fcg-worker-<uuid>`) and every
  orchestrator transition/failure/confirmation checks both worker ownership and an unexpired lease.
- `QUEUED` and `WAITING_CONSTRAINTS` can record pre-`PREPARING` failures as `FAILED` or
  `RETRY_WAIT` instead of leaving a stuck lease.
- All five `WorkOperation` kinds (`UPLOAD`, `RESTORE`, `VERIFY_REMOTE`, `DELETE_REMOTE`,
  `RECONCILE`) are classified `WorkQueueSupport.SUPPORTED`; `BackupQueueRepository` exposes
  explicit enqueue APIs and `BackupOrchestrator` owns lease-checked handlers for each. Remote
  verification, explicit deletion and reconciliation update remote status/history only and never
  delete or alter local media; a remote-delete gateway failure is accepted as completed deletion
  only when an availability check confirms `MISSING`.
- Restore preflight validates download-only destination requirements (kind, membership,
  `canDownloadOriginal`, availability) without requiring upload/posting capability.
- Upload idempotency key = destination + source identity + SHA-256 + size, with an optional explicit
  new-version nonce. Restore idempotency key = remote backup + target location, with an optional
  explicit duplicate nonce. Remote verification key = remote backup + destination and
  reconciliation key = destination, each allowing an optional deliberate follow-up `requestNonce`
  whose hash is stored in the key; remote deletion key = remote backup + destination.
- `WorkItem` validates required fields per operation: uploads need local media, destination and a
  new remote backup id; restores need remote backup, destination and target location reference;
  remote verification and deletion need remote backup and destination ids; reconciliation needs a
  destination id.
- `WorkStateMachine` permits `RETRY_WAIT -> AUTH_REQUIRED` and `RETRY_WAIT -> LOCAL_MISSING`.
- Hidden local state is independent of backup eligibility/remote state; local deletion/catalogue
  detachment and explicit remote deletion are separate operations.

## 4. Persistence (Room v1)

Exported schema: `core/database/schemas/com.fcg.core.database.FcgDatabase/1.json`.

Tables:
- `local_media` (unique `sourceKind + sourceIdentity`): MediaStore/SAF metadata, permission state,
  access state, optional hash/size, hidden flag, folder info, last indexed time.
- `local_source_states`: last permission snapshot and scan per source kind.
- `destinations`: verified capability flags, limits, availability, active-for-new-work flag.
- `remote_backups` (unique destination + peer + message id): stable remote reference, original
  metadata, integrity evidence, confirmed status, version links, optional local relation.
- `backup_rules` and `backup_rule_folders`: explicit confirmed automatic rules with folder
  include/exclude and network/charging policy.
- `work_items` (unique idempotency key): operation, provenance, state, retry/error metadata,
  progress, network/charging constraints, client token, lease owner/expiry, confirmation/completion
  timestamps, restore target ref, explicit duplicate flag.
- `restore_records`: restore history linking work, remote backup, target, and resulting local item.
- `archive_scans`: resumable page-token scan state and counters for reconstruction.
- `queue_state`: singleton global pause flag.

`FcgDatabase.builder()` installs explicit migrations and never enables destructive fallback.

## 5. Media, permissions and integrity

- `MediaPermissionMapper` maps API <=32 `READ_EXTERNAL_STORAGE`, API 33 granular
  `READ_MEDIA_IMAGES`/`READ_MEDIA_VIDEO`, and API 34+ selected visual access; selected-only access
  is always `PARTIAL`. `AndroidMediaPermissionInspector` reads runtime grants.
- `MediaStoreLocalMediaSource` queries Images and Videos only in granted categories, isolates bad
  rows, catches `SecurityException` and downgrades the reported permission snapshot accordingly.
- `SafLocalMediaSource` walks a persisted SAF tree grant with bounded depth/entry limits, cycle
  protection, read-only access, and redacted per-folder failures.
- `ExifMetadataReader` parses EXIF original/fallback capture date strings strictly as UTC and
  returns null on malformed input; it never throws into discovery.
- `AndroidLocalContentAccess` streams content URIs without modification, reports `null` for missing
  or revoked sources, stages restores in `cacheDir/fcg_restore_staging`, writes restored files into
  MediaStore with `IS_PENDING=1`, verifies size/SHA-256 while copying, only then clears pending, and
  deletes pending rows on any failure (including a publish update that affects zero rows).
  Conflicts return `Conflict` unless explicit duplicate was requested; unique naming uses
  `RestoreFileNamePolicy.uniqueName`. When restore orchestration sets `reuseVerifiedExistingFile`,
  a same-name published row is adopted only after reading its actual bytes and confirming exact
  expected size/SHA-256; pending rows (`IS_PENDING != 0`) are excluded from name/adoption matching;
  mismatched bytes still return `Conflict` without modifying the existing row. Explicit duplicate
  requests always create a uniquely named file. Startup cleanup removes only direct regular
  `fcg_restore_staging/fcg-restore-*.part` files that are not active in this process and never
  follows symlinks or touches user media.
- Upload orchestration hashes from the stream, rejects changed size/hash, rejects unsupported or
  oversize preflight cases without altering the file, and passes the same original bytes to the
  gateway.

## 6. Queue, background work and archive reconstruction

- `BackupQueueRepository` persists manual/automatic uploads, restores, remote verification,
  explicit remote deletion, reconciliation, deduplication/idempotency, pause/resume, cancel, retry,
  global queue state, and expired lease recovery.
- `BackupOrchestrator.pump(maxTransfers)` recovers expired leases, takes bounded due items, claims
  leases, rechecks network/charging constraints and gateway auth at runtime, owns all state
  transitions, performs preflight, hash verification, upload with client-token reconciliation on
  ambiguous results, integrity verification, transactional confirmation, staged restore
  verification and transactional completion. It dispatches all five operations: remote
  verification updates availability status transactionally; explicit remote deletion deletes only
  the remote copy and marks `DELETED_REMOTE` with deletion evidence; reconciliation checks all
  gateway availability outside the transaction then applies statuses and `COMPLETED` evidence in one
  lease-checked transaction. Unexpected failures are recorded redacted; a stale, foreign or expired
  lease aborts further writes, and stream hashing/transfer loops continue past legal zero-length
  reads.
- `BackupQueueRepository.operationSupport` exposes the explicit queue-support classification; all
  five defined operation kinds report supported, and future operation kinds must add explicit
  enqueue/handler/evidence support rather than being silently accepted as executable work.
- Upload duplicate prevention suppresses only against a `CONFIRMED` remote backup on the persisted
  selected destination with matching SHA-256, size and source identity; `REMOTE_UNAVAILABLE` or
  `DELETED_REMOTE` records never block a fresh upload. Upload enqueue re-reads the persisted
  destination inside the transaction and rejects missing, stale, forged or inactive selections
  before mutating work. Destination verification also rejects a gateway-returned identity that
  differs from the requested destination.
- Terminal and cancelled work re-request behavior is explicit: successful terminal work is reused
  (no duplicate implicit work), cancelled work is reissued under a deterministic generation key
  while leaving the cancelled record immutable, and retryable failures
  (`FAILED`/`LOCAL_MISSING`/`AUTH_REQUIRED`) are revived in place with attempt/progress reset while
  preserving client tokens and queue history. Explicit verify/reconcile `requestNonce` and explicit
  restore duplicate nonce still create deliberate follow-up work. A reissued upload inheriting a
  `CANCELLED` attempt keeps that attempt's client token so a remote copy created just before
  cancellation is reconciled instead of uploaded twice; replacing a `CONFIRMED` backup that became
  unavailable/deleted uses a fresh generation token so the new remote item does not collide with
  the retained historical reference.
- `DELETED_REMOTE` is a terminal remote status: model and repository mutations never revive it to
  `CONFIRMED` or overwrite it as `REMOTE_UNAVAILABLE`, preserving deletion history and local media.
- Archive scans and destination reconciliation require the destination to exist in the persisted
  destination table; missing destinations fail/return `DESTINATION_UNAVAILABLE` without gateway
  calls.
- Ambiguous uploads reconcile through `findByClientToken`; if a matching remote item exists it is
  verified and recorded instead of uploaded again. Restore downloads are verified against the
  confirmed remote record (SHA-256 and byte count where available), then published; a retry after
  publication-before-database crash adopts an exact-byte verified same-name published file without
  duplicate rows or byte changes, while mismatches fail closed as conflicts. Adoption preserves an
  existing local row's `hidden` state, and restore-record completion uses the deterministic
  per-work record id idempotently (updating a pre-existing record for that same work) instead of
  aborting on crash retry.
- `ArchiveReconstructionService` scans a destination page by page, persists progress and resumes
  from the saved page token, detects repeated page tokens and persists `FAILED` instead of looping,
  reconstructs Backup Gallery records from FCG markers, preserves cloud-only entries, and
  reconciles remote availability without deleting local media or records. Its availability check
  and mutation application are split so queue reconciliation can perform all checks outside the
  transaction and commit status updates plus work completion atomically. Reconciliation reports the
  actual successful check count on mid-run gateway failure and applies no partial mutation.
  `RemoteDeleteService` deletes remote content only when explicitly requested, requires the
  destination to advertise `canDelete`, re-reads current status inside the persistence transaction,
  and marks `DELETED_REMOTE` only after gateway success.
- `QueuePumpWorker` runs one bounded pump, schedules/cancels the next wakeup, and retries only
  unexpected infrastructure errors (bounded). `OrchestratorQueueWorkRunner` computes the next
  retry/lease/constraint wakeup delay. `BackupWorkScheduler` enqueues immediate unique work with
  `APPEND_OR_REPLACE` and delayed wakeups with `REPLACE`. `AndroidDeviceConditions` maps
  ConnectivityManager capabilities and battery charging state conservatively.

## 7. Security baseline

- `Redactor` + `SafeLogger` strip credentials, phone numbers, tokens, URIs, paths, emails and long
  opaque values; throwable stack traces are never logged.
- `BackupGalleryAuthGate` starts locked, relocks on background, supports idle timeout, rate-limits
  failures, fails closed on provider errors, and guards access with `withUnlockedAccess`.
- `AesGcmSecretStore` uses fresh 96-bit IVs, alias as AAD, authenticated-encryption tamper
  detection; `AndroidKeystoreKeyProvider` produces a non-exportable AES key; file backend stores
  only envelopes atomically in app-private storage.
- App manifest disables backup/data transfer extraction and cleartext traffic and declares narrow
  media permissions plus `ACCESS_NETWORK_STATE`; no `INTERNET` permission is declared yet. The
  merged manifest also inherits WorkManager's manifest permissions (`WAKE_LOCK`,
  `RECEIVE_BOOT_COMPLETED`, `FOREGROUND_SERVICE`) and AndroidX Core's signature-protected dynamic
  receiver permission; these library components need Phase 3 review.
- No app-owned exported components are declared (WorkManager's library `SystemJobService` and
  `DiagnosticsReceiver` are exported with platform permissions as supplied by the library). No
  secrets, personal media or credentials are present in code/tests/reports.

## 8. Deferred and unresolved

- Live Telegram path (OD-01/OD-02): TDLib/Bot API adapter, account/session lifecycle, destination
  verification against real Telegram, live upload/download/enumeration/delete/limits/rate-limit
  evidence, and any live-test authorization are not implemented and not tested.
- Chitralaya reuse is blocked by the GPL-3.0 vs Apache-2.0 discrepancy; no code was copied.
- OD-12 device/SDK/performance policy remains unconfirmed (minSdk 29 chosen for this increment).
- Phase 2 UI, real system authentication prompt, viewer/editor/share flows, and dedicated Phase 3
  security audit have not started.
- Physical-device tests, emulator UI tests, performance benchmarks and live Telegram tests were not
  run; no such verification is claimed.
- Restore retry adoption handles exact-byte published files for ordinary restores; explicit
  duplicate restores still choose a new unique name on retry, so process death between publication
  and database commit can leave an extra duplicate. Pending MediaStore rows are not adopted (they
  are hidden from FCG and may await OS/cache cleanup). These are residual cross-store atomicity
  limitations, not claims of transactional MediaStore/DB coordination.
