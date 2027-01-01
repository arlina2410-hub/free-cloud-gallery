# FREE CLOUD GALLERY (FCG) — Backend Fix Report: Hidden Caption, Real Thumbnails, and Original Download Recovery

> **Status.** Backend implementation and deterministic JVM/Robolectric tests are implemented for the three owner-reported issues. Live Telegram and physical-device verification were not available locally; frontend rendering in Backup Gallery is owned by the UI workstream and is handed off in §8. Final on-device acceptance remains **NOT VERIFIED** until the frontend integration and a configured build run on a real device.
>
> **Report location note.** No new report path was prescribed by a phase prompt for this owner-requested backend fix. This report is added alongside the existing Phase 3 reports without overwriting any historical report. No PRD, phase plan, or earlier report was modified.

## 1. Identity, scope and authority

| Field | Value |
|---|---|
| Project | FREE CLOUD GALLERY (FCG) |
| Task | Owner-requested backend fixes for (1) visible technical caption, (2) real Telegram photo thumbnails in Backup Gallery, (3) remote original download path rejection during restore |
| Date | 2027-01-01 (UTC) |
| Role | Backend/platform implementation and verification (single agent) |
| Backend repository/worktree | `arlina2410-hub/free-cloud-gallery`, branch `p3.1-implementation` |
| Base commit | `3e7eddf` (`fix(telegram): restore Saved Messages destination discovery`) |
| Source commits | `c9e3ca2710cf3537267d44e7971529c7861c6e18` (`fix(backend): hide archive caption, add photo previews, harden original download`); follow-up `5accacb9253ee78d4640230e625bc377e9250880` (`fix(backend): validate preview image bytes and recycle scaled bitmaps`) |
| Report commit | this report commit on `p3.1-implementation` |
| Product authority | Latest owner task instruction for these three fixes. `PRD.md` remains draft (`Version 1.0 — draft for owner review`); this work does not approve the PRD or close any open product decision. |
| Out of scope | UI redesign, Antigravity-owned frontend files, Telegram auth/destination discovery changes, compress/transcode/split/modify originals, remote backup deletion, schema changes, new dependencies, hosted/paid services, PRD changes |

### 1.1 Issue status summary

| Issue | Root cause confirmed | Backend fix | Backend tests | Device/live Telegram |
|---|---|---|---|---|
| 1. Visible technical caption | Yes | Spoiler entity over unchanged marker/token text | Added and passing | Not verified |
| 2. No real photo previews in Backup Gallery | Yes | Optional upload thumbnail, provider-neutral preview API, bounded app-private cache | Added and passing | Not verified; UI integration pending |
| 3. Remote original download path rejected | Yes (TDLib 1.8.72 source evidence) | Strict approved-root path policy, stale staging redownload, bounded polling, verified byte copy | Added and passing | Not verified |

## 2. Issue 1 — Technical caption hidden without breaking discovery, reconciliation or backups

### 2.1 Root cause

`TdlibTelegramGateway.uploadOriginal` sent the archive marker and `FCG-TOKEN=...` lines as ordinary visible caption text (`TdApi.InputMessageDocument(..., TdApi.FormattedText(caption, emptyArray()))`). Those two lines are required in plain text by:

- archive discovery/enumeration (`TdlibCaption.firstLine` / `markerFrom` and `ArchiveMarkerCodec.decode`),
- exact-token reconciliation and interrupted-upload recovery (`TdlibCaption.containsExactToken` / `findByClientToken`), and
- restore/verification flows that rely on the stored marker and remote reference.

TDLib 1.8.72 has no hidden caption-metadata field on `InputMessageDocument`; the caption is always text plus optional `TextEntity` formatting.

### 2.2 Fix

- Added `TdlibCaption.formatted(marker, clientToken)` which wraps the exact existing plain caption text (`build(...)`) in one `TdApi.TextEntityTypeSpoiler` entity covering the full UTF-16 range `0..caption.length`.
- `TdlibTelegramGateway.uploadOriginal` now sends the spoiler-formatted caption. The confirmed-message check still validates the exact plain marker and exact token (`document.caption?.text`), so Telegram must preserve the marker/token text.
- No discovery, parser, reconciliation, queue, repository, schema or restore logic was changed. Existing plain `.text` is identical, so existing backups and new backups remain discoverable/recoverable through the same paths.
- Only new uploads are affected. Existing Telegram messages are never edited or deleted by this change or by its tests/development.

### 2.3 Compatibility and honest limits

- The text is still present in Telegram's message caption API (and in the local TDLib database); spoiler formatting visually conceals it in clients that support spoilers and reveals it when tapped. It is not cryptographic concealment.
- Older clients may not render spoilers; the marker/token mechanism itself is unchanged for compatibility.
- Existing backups keep their existing plain captions. No migration or message edit was performed.

### 2.4 Tests

- `TdlibCaptionTest`: spoiler entity exact text/offset/length/type, UTF-16 supplementary-character coverage, exact-token/marker/decode still working, invalid marker/token rejection identical to `build`.
- `TdlibTelegramGatewayTest`: upload sends spoiler-formatted caption while preserving original bytes and separate preview staging; stored spoiler-caption message is discoverable via enumeration, reconcilable by exact token (and not by a superstring token), returns the same remote reference and restores exact original bytes.
- Existing reconciliation/interruption coverage remains passing: `CoreDataIntegrationTest.lostUploadResponseReconcilesByClientTokenWithoutDuplicateRemoteCopy`, `transientUploadFailureRetriesAndThenConfirms`, `reconcileQueueOperationUpdatesAvailabilityWithoutDeletingLocalMedia`, and `cancelledRestoreAndDeleteAreReissuedWhileLocalAndRemoteCopiesStayIndependent`; TDLib gateway reconciliation/history-scan/interrupted-upload tests also pass. The data-layer queue tests use the in-memory gateway for queue mechanics, while the TDLib spoiler test exercises exact-token remote recovery against TDLib message/caption shapes.

## 3. Issue 2 — Real Telegram photo thumbnails/previews for Backup Gallery

### 3.1 Root cause

- Upload sent `TdApi.InputDocument(InputFileLocal, thumbnail = null, false)` and never supplied a preview, so Telegram had no FCG preview to return for ordinary document backups.
- The provider abstraction (`TelegramGateway`) had no thumbnail upload/download contract, archive enumeration exposed no preview metadata, and `BackupOrchestrator` had no preview generation step.
- `RemoteMediaCache` is an on-demand cache for full original files; using it for gallery previews would download full originals. Backup Gallery therefore only displayed category icons/text.

### 3.2 Fix

**Provider-neutral contracts (`core:model`, `core:telegram-api`)**

- `Previews.kt`: `PreviewThumbnail` (JPEG/WEBP, 1..320 px dimension bound, 1..200 KiB−1 bytes matching TDLib's `MAX_THUMBNAIL_SIZE`), `PreviewThumbnailGenerator` port, `NoPreviewThumbnailGenerator` fallback, and `RemoteThumbnailInfo` metadata (`width`, `height`, `mimeType`, `sizeBytes`, `downloadable`, `hasInlinePreview`).
- `RemoteUploadRequest.thumbnail: PreviewThumbnail?` optional, so previews never replace or alter original bytes.
- `TelegramGateway.downloadThumbnail(reference, sink, onProgress)` returns `ThumbnailReceipt` (bytes written, image MIME type, dimensions, SHA-256). Provider failures map to existing categories; missing/deleted remote items map to `REMOTE_UNAVAILABLE`, unavailable previews to `UNSUPPORTED_OR_MISSING_TYPE`. `InMemoryTelegramGateway` implements equivalent semantics for tests; `UnconfiguredTelegramGateway` fails closed as not configured.

**Upload path**

- `BackupOrchestrator` injects `PreviewThumbnailGenerator` (wired in `AppContainer` to `AndroidPreviewThumbnailGenerator`). Before upload, it asks the generator to read the original stream and return a bounded JPEG preview. Any generator failure, cancellation (re-thrown), non-image or malformed content returns null and uploads the original without a preview; it never blocks or alters the original upload or verification.
- `AndroidPreviewThumbnailGenerator` uses Android `BitmapFactory` with bounds/sample sizing, EXIF orientation handling, max 320 px dimension, JPEG quality steps and downscale fallback to keep bytes under the TDLib thumbnail cap, recycles all intermediate bitmaps, and reads the original stream only (no file mutation). It catches OOM/errors and returns null. The original stream is reopened for the original upload, which still verifies declared size and SHA-256.
- `TdlibUploadStager.stageThumbnail` writes the preview to a uniquely named `fcg-preview-<uuid>.<ext>` file inside the same per-upload staging directory, so a colliding original filename cannot be overwritten or confused with the preview. `cleanup` removes the whole staged directory (original + preview).
- `TdlibTelegramGateway.uploadOriginal` sends `TdApi.InputThumbnail(InputFileLocal(staged preview), width, height)` on `TdApi.InputDocument`, while the document itself remains the staged original with declared size/SHA-256. Confirmation still validates remote size and marker/token; the preview is never used as original evidence.

**Enumeration and preview download**

- Archive enumeration maps existing `document.thumbnail`/`document.minithumbnail` into `ArchiveRemoteItem.thumbnail` without calling `GetFile` or `DownloadFile`; it never downloads originals during enumeration.
- `TdlibTelegramGateway.downloadThumbnail` resolves the remote message, requires the stored remote file reference to match the message's original document file id (preserving reference integrity), and then:
  - rejects if the thumbnail file id equals the original file id (a preview can never resolve to the original),
  - caps preview downloads at `MAX_THUMBNAIL_DOWNLOAD_BYTES` (512 KiB, a bounded preview limit; generated upload previews are separately capped at TDLib's 200 KiB−1 `MAX_THUMBNAIL_SIZE`),
  - downloads only `document.thumbnail.file.id` via `TdlibSession.downloadFile` (never the original file id),
  - validates the returned path through the same strict approved-root policy as originals, verifies completed state and local/remote size metadata, sniffs the actual image magic bytes and rejects non-image payloads before streaming to the sink, then streams the preview while enforcing the size cap and computing SHA-256; any byte-count/size mismatch fails, and the receipt carries the sniffed image MIME type/dimensions/checksum,
  - if no downloadable thumbnail exists, returns an inline `document.minithumbnail` payload when present and valid (no TDLib file download), sniffing the image MIME type and rejecting non-image bytes and oversized payloads; otherwise returns `UNSUPPORTED_OR_MISSING_TYPE`,
  - maps deleted/missing messages to `REMOTE_UNAVAILABLE`, oversized/unsupported previews to `UNSUPPORTED_OR_MISSING_TYPE`, and rejects mismatched file references/sizes as `INTEGRITY_MISMATCH`.

**Bounded app-private cache (`RemoteThumbnailCache`)**

- Separate from `RemoteMediaCache` and restored/local files, under `cacheDir/remote-thumbnail-cache` in `AppContainer`; defaults 32 MiB total, 512 KiB per entry, LRU eviction, atomic same-directory commit after verification, and metadata files with Base64 identifiers (no original filenames/bytes).
- Cache identity hashes destination id, peer id, message id, and remote file reference, so different remote references cannot collide.
- Cache hits are served offline only after re-verifying existing regular file + length + SHA-256. Corrupt/same-length/truncated files and orphan temp/meta/thumb files are removed; cleanup never touches unrelated files (including unrelated `.tmp` files).
- `clear()` / `evict()` / `cleanup()` remove only cache-owned files; they never delete remote backups, local media, restored originals, or original-media cache entries. A cache epoch prevents a fetch cancelled by `clear()` from committing late bytes or stale state.
- `AppContainer` creates the cache, calls `cleanup()` on startup, and `clearThumbnailCaches()` now also clears this cache on logout (in addition to existing Coil memory/disk caches).
- No database schema or persisted backup metadata was changed; preview state is transient cache/UI state.

### 3.3 Tests

- `AndroidPreviewThumbnailGeneratorTest` (Robolectric): generates bounded JPEG from image stream and leaves original bytes unchanged; non-image/malformed/null stream returns null; cancellation propagates; EXIF orientation dimension plan swaps dimensions for quarter turns/transposes.
- `TdlibUploadStagerTest`: preview staged beside original with unique name (collision-safe), exact preview bytes, cleaned with staging directory.
- `TdlibTelegramGatewayTest`: upload sends separate `InputThumbnail` without altering original; enumeration exposes downloadable/inline metadata without `GetFile`/`DownloadFile`; thumbnail download fetches only preview file id (including database-directory path); missing/deleted/unsupported/oversized/same-id/missing-preview cases handled; inline minithumbnail fallback; non-image downloaded and inline preview bytes rejected without writing to the sink; thumbnail-only path never downloads original.
- `RemoteThumbnailCacheTest`: fetch downloads only provider preview (never full original) and verifies bytes/metadata/checksum; verified offline cache hit; missing/deleted/unsupported/failure states leave no partial files; entry/total size bounds and LRU eviction; same-length corruption and truncation rejected and replaced; cleanup removes owned orphans only and preserves unrelated files including `.tmp`; clear keeps remote/local data intact; failed/bad-checksum/non-image receipt rejected without partial files; clear during in-flight fetch cannot commit late bytes.
- `CoreDataIntegrationTest`: upload with injected preview confirms separate preview stored, original bytes identical, archive marker/reference/thumbnail metadata present; generator failure/non-image still confirms original upload with no preview and no original alteration.
- Inline/unconfigured gateways compile and implement the new contract; `RemoteThumbnailCacheTest` uses the in-memory gateway preview semantics.

### 3.4 Limits

- Existing backups created before this change have no FCG-supplied thumbnail. They only have a preview if Telegram independently generated one; otherwise `downloadThumbnail` returns `UNSUPPORTED_OR_MISSING_TYPE` and the UI must show a graceful fallback (category icon/placeholder).
- Preview generation depends on Android's platform image decoder; images it cannot decode simply have no preview while the original backup proceeds normally.
- Previews are derived thumbnails, never originals, and are not backup truth: losing/clearing the cache affects display only.

## 4. Issue 3 — Remote original download path rejection on device

### 4.1 Root cause (confirmed against TDLib 1.8.72 source)

1. FCG uploads stage originals under `cacheDir/telegram-upload-staging/<uuid>/<name>` and pass that path to TDLib as `InputFileLocal`, then delete the staging directory after send (`TdlibUploadStager.cleanup`).
2. In TDLib 1.8.72 `FileManager::get_input_file_id` (`td/telegram/files/FileManager.cpp`), an `inputFileLocal` is registered as `FullLocalFileLocation` using that staging path at upload time. `FileManager::get_file_object` sets `local.isDownloadingCompleted = (local_.type() == Full)`, so later `GetFile` can report a completed local file pointing at the already-deleted staging path.
3. TDLib's `FileManager::download_file`/`download` only schedules `check_local_location_async` (which can drop the stale local location and redownload) when the file is not treated as already empty/complete by the caller. FCG's previous `TdlibSession.downloadFile` returned immediately on `isDownloadingCompleted == true` without validating the path or requesting `DownloadFile`; the previous gateway then rejected any path outside `storage.filesDirectory`, including the stale staging path (and valid files in TDLib's `databaseDirectory`). Result: an original already on the device was rejected before FCG could recover or read it.
4. TDLib's download pipeline may legitimately complete files in either `filesDirectory` or `databaseDirectory` (for example secure/thumbnail types or database-managed files); the previous single-root check was too narrow.

### 4.2 Fix

- Added `TdlibApprovedFileRoots` (`TdlibDownloadPaths.kt`) with approved canonical roots: `storage.filesDirectory` and `storage.databaseDirectory`. Staging root (`storage.stagingDirectory`) is passed only as a stale-directory marker, never as an approved read root.
- Strict validation rejects:
  - null/blank, NUL bytes, relative paths,
  - `.` / `..` traversal components or escape normalization,
  - paths outside approved canonical roots,
  - symlinked components, symlink files, special/irregular files (directories, devices, etc.),
  - missing files.
  Approved results always point at the canonical regular file. Rejections carry only safe enum tokens; paths are never included in logs.
- `TdlibSession.downloadFile` now validates any initially reported completed path before returning it. A recoverable rejected path (blank, missing, or stale staging-root path) triggers `TdApi.DownloadFile` and bounded polling until a valid approved path appears or the timeout expires. Non-recoverable paths (outside root, traversal, symlink, not-regular, relative) return immediately to the gateway for rejection without reading. `withTimeoutOrNull` bounds polling without treating timeout as outer coroutine cancellation; timeout throws `TdlibTimeoutException` (mapped to transient service), or returns a still-recoverable rejected completed file for gateway rejection if one was observed (its bytes are never read).
- Download timeout/poll interval are constructor-injectable for tests (production defaults 60 minutes / 500 ms; tests use 600 ms / 10 ms).
- `TdlibTelegramGateway.downloadOriginal` validates completed state, resolves the strict approved path, verifies local file length, Telegram document sizes and downloaded byte counts, streams only approved regular-file bytes to the sink while computing SHA-256, and returns the receipt hash. On failure it returns an error; `BackupOrchestrator.processRestore` still writes only to a staging file, verifies size/SHA-256 against the confirmed remote record and receipt, and only then publishes/records `COMPLETED`; failures delete unpublished staging and never mark restore successful.
- `TdlibDiagnostics.download(logger, stage, outcome, reason)` logs only sanitized caller tokens (e.g. `stage=download_original outcome=path_rejected reason=OUTSIDE_APP_STORAGE`), never paths, filenames, IDs, tokens, media, phone numbers, credentials or session data.
- Telegram auth, destination discovery, origin file staging/upload semantics, remote deletion and local/remote copy separation were not changed.

### 4.3 Tests

- `TdlibDownloadPathsTest`: canonical regular files accepted under both files/database roots; blank/relative/NUL/traversal rejected; outside existing files rejected; missing files/directories rejected; symlink files and symlinked directories rejected; approved result canonical; stale staging path classified only for redownload and never approved.
- `TdlibSession`/gateway tests: valid completed original from `filesDirectory`; alternate approved `databaseDirectory` path; stale upload staging path triggers redownload and refreshed approved path; incomplete download polled until completed/approved; traversal/symlink/directory/missing/size-mismatch rejected without writing any bytes; stored/reported size mismatches rejected; safe diagnostics contain no paths/IDs/filenames. An incomplete-download timeout test is included in the final verification run (see §6).
- `CoreDataIntegrationTest`: restore stages, verifies, publishes and links cloud-only backup; corrupted download (SHA mismatch against confirmed record) fails without publishing, no completed restore record, staging deleted, remote/local copies unchanged; exact-byte/SHA-256 success recorded.

## 5. Changed files

### 5.1 Production

| File | Change |
|---|---|
| `core/model/src/main/kotlin/com/fcg/core/model/Previews.kt` (new) | `PreviewThumbnail`, `PreviewThumbnailGenerator`, `NoPreviewThumbnailGenerator`, `RemoteThumbnailInfo` |
| `core/telegram-api/src/main/kotlin/com/fcg/core/telegramapi/TelegramGateway.kt` | Optional upload thumbnail; `ThumbnailReceipt`; archive thumbnail metadata; `downloadThumbnail` |
| `core/telegram-api/src/main/kotlin/com/fcg/core/telegramapi/InMemoryTelegramGateway.kt` | In-memory preview upload/download/delete semantics and counters for tests |
| `core/telegram-api/src/main/kotlin/com/fcg/core/telegramapi/UnconfiguredTelegramGateway.kt` | Fail-closed `downloadThumbnail` |
| `core/telegram-tdlib/src/main/kotlin/com/fcg/core/telegramtdlib/TdlibCaption.kt` | Spoiler-formatted caption preserving exact plain marker/token |
| `core/telegram-tdlib/src/main/kotlin/com/fcg/core/telegramtdlib/TdlibTelegramGateway.kt` | Spoiler upload caption, thumbnail upload/download with inline fallback, strict original/thumbnail path resolution, safe diagnostics |
| `core/telegram-tdlib/src/main/kotlin/com/fcg/core/telegramtdlib/TdlibDownloadPaths.kt` (new) | Approved roots, strict path policy, stale staging classification |
| `core/telegram-tdlib/src/main/kotlin/com/fcg/core/telegramtdlib/TdlibSession.kt` | Validated download completion, redownload/polling, bounded timeout, approved roots |
| `core/telegram-tdlib/src/main/kotlin/com/fcg/core/telegramtdlib/TdlibDiagnostics.kt` | Safe download-stage diagnostic tokens |
| `core/telegram-tdlib/src/main/kotlin/com/fcg/core/telegramtdlib/TdlibUploadStager.kt` | Unique preview staging beside original, cleaned with staging directory |
| `core/media/src/main/kotlin/com/fcg/core/media/AndroidPreviewThumbnailGenerator.kt` (new) | Platform JPEG preview generator with bounds/quality/EXIF handling |
| `core/data/src/main/kotlin/com/fcg/core/data/BackupOrchestrator.kt` | Injected preview generation; optional thumbnail passed to gateway; failures never block original |
| `core/data/src/main/kotlin/com/fcg/core/data/RemoteThumbnailCache.kt` (new) | Bounded app-private preview cache, checksum verification, LRU, atomic commit, safe cleanup/clear |
| `app/src/main/kotlin/com/fcg/app/AppContainer.kt` | Wires preview generator and remote thumbnail cache; clears preview cache with thumbnail caches |

### 5.2 Tests (new/modified)

| File | Coverage |
|---|---|
| `core/telegram-tdlib/src/test/kotlin/com/fcg/core/telegramtdlib/TdlibCaptionTest.kt` | Spoiler caption formatting/exact text/UTF-16/rejection |
| `core/telegram-tdlib/src/test/kotlin/com/fcg/core/telegramtdlib/TdlibTelegramGatewayTest.kt` | Caption upload/discovery/reconciliation/restore; preview upload/download/enumeration/fallback/non-image rejection; path recovery/rejection/timeout/diagnostics |
| `core/telegram-tdlib/src/test/kotlin/com/fcg/core/telegramtdlib/TdlibDownloadPathsTest.kt` (new) | Canonical roots, traversal, symlink, stale staging policy |
| `core/telegram-tdlib/src/test/kotlin/com/fcg/core/telegramtdlib/TdlibUploadStagerTest.kt` | Preview staging collision safety and cleanup |
| `core/telegram-tdlib/src/test/kotlin/com/fcg/core/telegramtdlib/TdlibTestSupport.kt` | Test harness preview fields, thumbnail support, short download timeout/poll |
| `core/data/src/test/kotlin/com/fcg/core/data/RemoteThumbnailCacheTest.kt` (new) | Offline cache, missing/unsupported/deleted, bounds/LRU, corruption/truncation, cleanup/clear isolation, receipt checks, clear race |
| `core/data/src/test/kotlin/com/fcg/core/data/CoreDataIntegrationTest.kt` | Preview upload/failure integration; existing restore/corruption checks |
| `core/data/src/test/kotlin/com/fcg/core/data/DataTestSupport.kt` | In-memory gateway preview storage helper |
| `core/media/src/test/kotlin/com/fcg/core/media/AndroidPreviewThumbnailGeneratorTest.kt` (new) | JPEG bounds/original unchanged, EXIF orientation plan, malformed/non-image/cancellation |
| `reports/phase-3-security/BACKEND-CAPTION-PREVIEW-DOWNLOAD-FIX-REPORT.md` (new) | This report |

No schema/migration, database model, Gradle dependency, manifest, resource, Telegram auth/destination, CI workflow, PRD, or Antigravity UI file was changed. No existing Telegram messages or remote backups were edited/deleted.

## 6. Local verification

### 6.1 Commands and results

Environment: Linux, JDK 21, Android SDK `/root/android-sdk`, Gradle wrapper 9.9.4, offline mode, no Telegram build credentials locally.

Full CI-equivalent command (same module tasks as `.github/workflows/ci.yml`, plus lint/assemble):

```
./gradlew :core:model:test :core:security:test :core:telegram-api:test \
  :core:telegram-tdlib:testDebugUnitTest :core:database:testDebugUnitTest \
  :core:data:testDebugUnitTest :core:media:testDebugUnitTest :core:work:testDebugUnitTest \
  :app:testDebugUnitTest lintDebug assembleDebug --no-daemon --offline
```

Result: `BUILD SUCCESSFUL in 7m 13s` on the final source tree (`5accacb`), with `lintDebug` and `assembleDebug` passing. No compiler warnings were emitted for any changed/added file (pre-existing warnings remain in untouched files such as deprecated test APIs and modal bottom sheet APIs). An earlier full run on `c9e3ca2` also passed (`14m 43s`, 460 tests before the hardening commit added one gateway test).

Per-module test counts (from JUnit XML, 0 failures / 0 errors / 0 skipped in all):

| Module | Tests | Suites |
|---|---:|---:|
| `core:model` | 41 | 3 |
| `core:security` | 17 | 2 |
| `core:telegram-api` | 16 | 1 |
| `core:telegram-tdlib` | 95 | 7 |
| `core:database` | 8 | 1 |
| `core:data` | 99 | 5 |
| `core:media` | 27 | 4 |
| `core:work` | 7 | 1 |
| `app` | 151 | 24 |
| **Total** | **461** | **48** |

New/affected suites in the final run:

- `TdlibTelegramGatewayTest`: 50 tests (including the incomplete-download timeout test and non-image preview rejection test).
- `TdlibDownloadPathsTest`: 7 tests; `TdlibCaptionTest`: 7 tests; `TdlibUploadStagerTest`: 9 tests.
- `RemoteThumbnailCacheTest`: 7 tests; `CoreDataIntegrationTest`: 56 tests.
- `AndroidPreviewThumbnailGeneratorTest`: 4 tests.

Lint: `lintDebug` succeeded with 0 errors; 23 pre-existing/non-blocking findings (22 warnings, 1 hint) across modules, none introducing errors in the changed files. `assembleDebug` produced the debug APK below.

Notable targeted runs during development:

- `:core:telegram-tdlib:testDebugUnitTest` passed 91 tests before adding the timeout and non-image-preview rejection tests; the final full run above includes all 95 tests (50 gateway tests).
- `:core:data:testDebugUnitTest` passed 99 tests after fixing the cache cleanup test ownership filter (the helper now counts only cache-owned `fcg-thumb-*` / `fcg-thumb-tmp-*` files, preserving unrelated `.tmp` files).
- `:core:media:testDebugUnitTest` passed 4 tests using Robolectric SDK 34 after replacing the environment-failing native Typeface/EXIF orientation integration assertion with a pure orientation-dimension test (see §6.2).

### 6.2 Test environment notes

- Robolectric 4.18.1 native graphics on this host failed during a `Bitmap.createBitmap` orientation test because of a host native library initialization error (`ShadowNativeTypeface` → `UnsatisfiedLinkError`); the EXIF orientation dimension mapping is now tested as a pure helper and the remaining Bitmap JPEG generation tests run on Robolectric SDK 34 with native graphics. The production `orientAndScale` path still uses the same `targetDimensions` logic. Device image rendering remains `NOT VERIFIED`.
- An initial full run hit a stale Gradle KSP incremental snapshot in the generated `core/database/build/kspCaches` directory (no source change); clearing that generated cache and rerunning with `--no-build-cache` succeeded.
- No live Telegram account, credentials, session files or production media were used. All tests use synthetic fixtures and in-memory fakes.

### 6.3 Local debug APK

- Path: `app/build/outputs/apk/debug/app-debug.apk` (local, for inspection; the configured GitHub Actions artifact is reported in §7)
- Size: `135,410,420` bytes (about 129.1 MiB)
- SHA-256: `d7ee19c58fd57b14d50e19c4feb08f5b7db108c0774502c9f5c7372cfaaef8a0`
- Local build lacks repository Actions Secrets, so the app remains fail-closed for Telegram in the local APK. The CI-built artifact is configured and reported in §7.

## 7. GitHub Actions and delivered build

- **Branch pushed:** `p3.1-implementation` → `origin/p3.1-implementation` (base `3e7eddf`; source commits `c9e3ca2`, final source commit `5accacb9253ee78d4640230e625bc377e9250880`).
- **Workflow:** `FCG CI` (`.github/workflows/ci.yml`), unmodified. Runs the same module tests, `lintDebug`, `assembleDebug`, APK contents/configuration verification.
- **Final source commit push run:** https://github.com/arlina2410-hub/free-cloud-gallery/actions/runs/53158728319 — **success** (`5accacb`, 2027-01-01; workflow build step `BUILD SUCCESSFUL in 3m 8s`). The credential check reported: `Telegram build credentials are available to this run; values are not logged.` The verification step reported: `Verified debug APK contains TDLib native libraries for all ABIs and the configured Telegram gateway.`
- **Final source commit pull-request run:** https://github.com/arlina2410-hub/free-cloud-gallery/actions/runs/53158734327 — **success** (`5accacb`).
- **Fresh debug APK artifact (downloaded from the push run):**
  - Artifact: `fcg-debug-apk` (artifact ID `18408469483`, 56,918,224-byte zip)
  - Path collected for delivery: `/tmp/opencode/fcg-apk-check/app-debug.apk`
  - Size: `135,168,772` bytes (about 128.9 MiB)
  - SHA-256: `9cf324cd957992da10cb6fe1141ebf9c58f64e0a97863b91d7197b3211d0ecf9`
  - Independently checked after download: contains `lib/arm64-v8a/libtdjni.so`, `lib/armeabi-v7a/libtdjni.so`, `lib/x86/libtdjni.so`, `lib/x86_64/libtdjni.so`; contains no `td.binlog`, TDLib database, or `fcg.db` files.
  - This CI APK is built with repository Actions Secrets and is configured for Telegram (unlike the local fail-closed APK). The artifact itself was not installed on a physical device in this environment.
- **Honest status:** CI build/test/lint and configured APK artifact succeeded; physical-device verification of the three end-to-end fixes (spoiler caption on Telegram, real preview rendering in Backup Gallery, and restore of a previously backed-up original) remains **NOT VERIFIED** here because no device/emulator or live Telegram account was available.

## 8. Frontend handoff (Antigravity-owned UI)

The backend branch deliberately does not edit `BackupGalleryScreen.kt`, `BackupRemoteViewerScreen.kt`, `BackupUiState.kt`, `BackupViewModel.kt` or any other Antigravity-owned UI file. Backend APIs are ready in the merged core modules:

### 8.1 Cache/API available

`AppContainer.remoteThumbnailCache: RemoteThumbnailCache` (also see `AppContainer.previewThumbnailGenerator` and existing `clearThumbnailCaches()` wiring; merge the new property/cleanup/clear addition in `AppContainer.kt`).

Public methods/types in `com.fcg.core.data`:

- `suspend fun fetch(record: RemoteBackupRecord): ThumbnailFetchResult`
- `suspend fun fetch(reference: RemoteReference): ThumbnailFetchResult`
- `val state: StateFlow<Map<RemoteReference, ThumbnailEntryState>>`
- `fun observeState(reference: RemoteReference): Flow<ThumbnailEntryState>`
- `fun currentState(reference: RemoteReference): ThumbnailEntryState`
- `fun usage(): ThumbnailCacheUsage` (`totalBytes`, `maxBytes`, `entryCount`)
- `fun evict(reference: RemoteReference)`
- `fun clear(): ThumbnailCacheClearResult`
- `fun cleanup(): ThumbnailCacheClearResult`

Result/state types:

- `ThumbnailFetchResult.Ready(reference, file, mimeType, width, height, sizeBytes, sha256, fromCache)` — verified local cache file ready for UI rendering; `fromCache == true` means served without gateway (works offline).
- `ThumbnailFetchResult.Failed(category, detail)` — safe/redacted detail; categories include `UNSUPPORTED_OR_MISSING_TYPE` (old/unsupported/no preview), `REMOTE_UNAVAILABLE` (deleted/missing remote), `INTEGRITY_MISMATCH`, `TRANSIENT_SERVICE`, `NETWORK_UNAVAILABLE`, `AUTH_REQUIRED`, `STORAGE_LOW`.
- `ThumbnailFetchResult.Cancelled` — cache was cleared/epoch changed while in flight.
- `ThumbnailEntryState.NotCached / Loading / Cached(file, mimeType, width, height, sizeBytes, sha256, cachedAtMillis, lastAccessedAtMillis) / Failed(category, detail)`.

### 8.2 Recommended integration

1. Inject `RemoteThumbnailCache` into `BackupViewModel` alongside `remoteMediaCache` (factory wiring near existing `remoteMediaCache = container.remoteMediaCache` in `BackupViewModel.kt`). Keep all fetches inside unlocked Backup state and cancel/clear transient UI state on lock, using the same `protectedGeneration`/`isGalleryUnlocked` rules already applied to protected state.
2. Add a `thumbnailStates: Map<RemoteBackupId, ThumbnailEntryState>` (or map by `RemoteReference`) to `BackupUiState`; collect `remoteThumbnailCache.state` only while unlocked and publish only keys for confirmed backups. Clear the transient map on lock/clear-protected-state; on logout ensure the existing `clearThumbnailCaches()` lambda also clears the app-private thumbnail cache (backend `AppContainer.clearThumbnailCaches()` already does this once merged).
3. Request previews on demand for visible confirmed items via a callback such as `requestThumbnail(backupId)` → find record in confirmed list → `remoteThumbnailCache.fetch(record)`; do not fetch for locked/unconfirmed/deleted records. `fetch` is idempotent for already-cached verified entries and returns `Ready(fromCache=true)` offline.
4. In `BackupGalleryRow`, render `ThumbnailEntryState.Cached.file` (for example via existing Coil `AsyncImage`/`SubcomposeAsyncImage` or a bounded bitmap loader) in place of the category icon when a preview exists; keep category icon/text as loading/not-cached/failed fallback. Never request the full original (`RemoteMediaCache.fetch` / `downloadOriginal`) for gallery previews. Show a small neutral fallback/“No preview” in details if desired; do not surface raw paths or error details beyond safe category text.
5. Viewer/detail screens can show the cached preview from the same cache keyed by `record.remoteReference` while the original remains a separate explicit action through `RemoteMediaCache`/restore. Clicking the preview must not imply the original is cached or downloaded.
6. On remote delete/cache clear/lock/logout: call `evict(reference)` or clear the transient state map as appropriate; `clear()` only removes preview cache files and never touches remote backups or local/restored originals. If `ThumbnailEntryState.Failed` is already recorded for an old backup without preview, avoid a request loop; show fallback and allow a manual retry only on user action.

### 8.3 What Antigravity needs to verify visually

- Actual backed-up photo preview renders in Backup Gallery from Telegram preview bytes (not a full-original download).
- Loading/offline/missing/deleted/unsupported preview states render gracefully; unrelated local media and remote backups are unaffected.
- Opening original and restoring still use existing `RemoteMediaCache`/restore flow and report exact restored size/SHA-256.
- Tapping spoiler-concealed caption in Telegram (if inspected on device) reveals marker/token but does not affect FCG discovery/reconciliation.

## 9. External reference evidence and licence notes

| Source | Version/revision inspected | Files examined | Licence | Use/decision |
|---|---|---|---|---|
| Telegram TDLib upstream (`https://github.com/tdlib/td`) source snapshot for TDLib 1.8.72 | `CMakeLists.txt` declares `project(TDLib VERSION 1.8.72 LANGUAGES CXX C)`. Local snapshot has no `.git` directory, so exact upstream commit SHA was not independently verified locally. P3.0 report records the existing Gradle dependency `io.github.tdlib-android:core:0.1.6` AAR provenance commit `1d278035ae7c49688a6db9dcdb6d027af4617bb`. | `td/telegram/files/FileManager.cpp` (`get_input_file_id`, `get_file_object`, `download_file`, `download`, `check_local_location`, `on_failed_check_local_location`), `td/telegram/files/FileLoaderUtils.cpp` (`MAX_THUMBNAIL_SIZE = 200 KiB - 1`) | Boost Software License 1.0 (`LICENSE_1_0.txt`) | Read-only upstream source evidence for root cause and limits. No code copied or adapted from external repositories. Existing TDLib dependency unchanged; no new dependency added. |

Other references: repository `AGENTS.md` and existing Phase 3 reports for status/format context. No new external repository code was reused. No Telegram live infrastructure or third-party account was probed.

## 10. Limitations, limitations of verification, and open items

- **Device/live Telegram not verified:** no physical device/emulator or configured Telegram credentials were available locally; real-device upload preview rendering, real Telegram server caption entity persistence, actual path returned by the native TDLib AAR on Android, and end-to-end restore success remain `NOT VERIFIED` until tested with a configured build.
- **Frontend not integrated on this backend branch:** Backup Gallery still needs the handoff in §8; visual acceptance cannot be claimed from backend tests.
- **Old backups:** no retroactive thumbnail; no Telegram message edits performed. UI must degrade to category/placeholder.
- **Spoiler semantics:** spoilers hide visually, not cryptographically; clients without spoiler support may show text. Exact marker/token remains discoverable/reconcilable.
- **TDLib AAR provenance:** source analysis used the 1.8.72 source snapshot; the packaged community AAR `0.1.6` commit relation is as recorded in P3.0, not reproven here. Native runtime behavior on device remains unverified.
- **Test environment:** Robolectric graphics caveat noted in §6.2; no instrumentation tests.
- **No Telegram auth/destination edits, no schema change, no new permissions/dependencies, no paid/hosted infrastructure.** PRD open decisions and Phase 3 findings not in this task scope remain as previously recorded.
