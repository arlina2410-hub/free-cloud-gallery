FREE CLOUD GALLERY (FCG)
Product Requirements Document
Document field
Value
Product name
FREE CLOUD GALLERY (FCG)
Document
PRD.md
Version
1.0 draft for owner review
Prepared
21 December 2026
Product platform
Android mobile application
Product status
New product; implementation has not been authorized by this document
Product owner
Repository owner
Source of truth
This file, once reviewed and approved by the product owner
Approval status: This is a detailed PRD draft prepared from the product ideas and decisions discussed so far. It is not considered final until the product owner reviews and approves it in the repository. Any item explicitly marked OPEN DECISION, REQUIRES VALIDATION, or PROPOSED must not be treated as an already-approved product decision. Once approved, this PRD is the stable product source of truth: agents must not revise requirements or scope without the product owner's explicit approval. Changes must be recorded as owner-approved, traceable revisions rather than silently rewriting decisions.
1. Executive summary
FREE CLOUD GALLERY (FCG) is a new Android gallery application that combines two things in one product:
A complete, everyday Local Gallery for photos and videos already available on the Android device.
An optional, user-controlled Telegram-powered backup system, with a separate, locally protected Backup Gallery inside FCG where users can browse, open, play, download, restore, and share media that has actually been backed up.
FCG must be a genuine gallery first. It must not be merely an uploader, a Telegram wrapper, a file-transfer utility, or a screen that displays Telegram messages. A user must be able to install FCG, grant media access, and use the Local Gallery without connecting a Telegram account, enabling backup, or having an internet connection.
Telegram is intended to provide the remote storage. FCG is not intended to operate its own cloud-storage infrastructure or require a paid FCG storage subscription. The app should connect to the user's Telegram storage through a technically valid and policy-compliant integration. The product must not require a paid FCG storage subscription or Telegram Premium for ordinary core operation; any account-tier/API-specific limit must be explained honestly. The product owner wants to evaluate the source code and backend of Chitralaya CloudGallery as a reference: understand the complete application and its source structure, assess whether its backend is reliable and secure enough to reuse, improve it if appropriate, or replace the unsuitable parts. The Chitralaya interface is not the target design. FCG's gallery interface must be redesigned as its own complete product.
The intended storage destinations are:
The user's Telegram Saved Messages space.
A private Telegram channel controlled by the user, if the selected Telegram integration supports it reliably and with the necessary permissions.
The product must not assume that all Telegram APIs provide the same capabilities. In particular, a Bot API implementation and a user-account/client API integration have different authorization, destination, file-size, and retrieval capabilities. The integration must be validated before the product commits to a specific approach.
The app has three planned delivery phases: Phase 1 — Backend, Phase 2 — Frontend, and Phase 3 — Security, followed by a separate Final Check. This sequencing does not mean security can be ignored until Phase 3. Baseline security and privacy requirements apply from the first implementation, while Phase 3 performs the dedicated comprehensive security work.
2. Product vision and principles
2.1 Vision
Give Android users a useful, complete gallery for their on-device media and a way to keep user-controlled copies in their own Telegram cloud storage, without making the user manage those backups manually inside Telegram.
2.2 Product principles
Gallery first. Local photo and video browsing must be complete and useful even when cloud backup is never configured.
Backup is optional and user-controlled. Displaying or discovering a local file must never be interpreted as permission to upload it.
Two libraries, clearly separated. Local media and Telegram-backed media are related copies, not the same object or the same deletion action.
Originals matter. Do not silently resize, recompress, transcode, or otherwise degrade an original to make a backup appear successful.
Honest backup state. A queued, uploading, failed, or unverified item must never be labelled as safely backed up.
Useful without internet. Local-gallery tasks must continue to work offline. Remote-only originals require a network connection unless already downloaded and cached.
User controls the destination. The user should be able to choose a supported Telegram destination and understand where their files are stored.
Protect the backup area. Opening the in-app Backup Gallery requires local device authentication.
No hidden dependency on FCG servers. The product concept does not include an FCG-operated cloud-storage service. Any proposed server or hosted dependency requires explicit product-owner approval.
Build independently and responsibly. References may inform implementation, but FCG must be evaluated as a complete product and must not blindly copy another application's architecture, code, or interface.
3. Problem statement
People need a reliable way to browse and manage the photos and videos already on their phones. They may also want an additional copy of important media without paying for a separate FCG storage subscription. Existing Telegram-based storage tools demonstrate a possible pattern, but a backup tool alone does not provide the experience of a complete modern gallery.
FCG addresses this by combining everyday local-gallery functionality with controlled Telegram backup and an in-app archive. The user should not need to open Telegram, locate a chat, find a message, or manually download individual files just to use the media they backed up through FCG.
FCG must also avoid a dangerous ambiguity: deleting a phone copy, hiding a photo, changing a photo, deleting a Telegram message, and deleting a cloud backup are different operations. The product must communicate and preserve those distinctions.
4. Goals and measurable outcomes
4.1 Product goals
G-01: Display the photos and videos the user has permitted FCG to access, without requiring manual import of every item.
G-02: Provide a complete, responsive and functional local gallery for ordinary photo and video use.
G-03: Allow optional manual, automatic, and hybrid/selective backup to the user's Telegram storage.
G-04: Respect the user's selected folders, media categories, and Wi-Fi/mobile-data policy.
G-05: Preserve original file content and report backup state accurately.
G-06: Provide a separate locally authenticated Backup Gallery inside FCG.
G-07: Allow remote media to be viewed, played, downloaded, restored, shared, and explicitly deleted from inside FCG.
G-08: Support restoring the archive on another device after connecting the same Telegram account, subject to Telegram's current service and API capabilities.
G-09: Keep local-gallery functions useful when offline or when Telegram is disconnected.
G-10: Evaluate Chitralaya CloudGallery's complete source and backend before deciding whether any part is suitable for reuse.
G-11: Deliver a complete gallery experience with a new FCG interface, not a copied or lightly reskinned reference interface.
4.2 Success definition
The product is successful when a user can:
Install FCG and grant the level of media access they choose.
See the accessible existing local photos and videos without importing them one by one.
Browse, open, zoom, play, edit where supported, share, hide, unhide, and delete local media.
Use those local features without Telegram being connected and without internet access.
Connect a supported Telegram destination and explicitly configure what is eligible for backup.
Perform manual backup and configure automatic backup for chosen folders/media categories.
See truthful progress and completion states, pause work, resume pending work, and retry failures.
Have an original file backed up without silent quality loss.
Open a separately protected Backup Gallery and browse actual remote backups inside FCG.
Restore cloud-only items to the device and have restored media appear in the device's normal gallery where appropriate.
Delete a local copy without accidentally deleting its cloud copy, and vice versa.
Install FCG on another compatible device, connect the same Telegram account, rediscover the archive and restore selected items.
4.3 Success metrics to establish during planning
The following metrics must be defined and measured before a phase is declared complete. Exact numeric targets must be agreed after device and workload baselines are selected; they must not be invented after testing has started.
Local media discovery completeness against the media the user has granted access to.
Time to first usable gallery screen and time to populate a representative library.
Scroll smoothness and dropped-frame rate on the agreed reference devices.
Photo open/zoom latency and video start/seek reliability.
Backup completion accuracy: successful remote confirmation versus items marked backed up.
Upload retry and recovery success under network interruption.
Duplicate-backup rate during rescans and repeated selections.
Restore completeness and original-file integrity.
Crash-free operation, memory use, battery use, and storage/cache growth.
Number and severity of unresolved security/privacy findings at release gates.
5. Product scope
5.1 In scope
Native Android application.
Local photo and video discovery and gallery browsing.
Local albums/folders and useful media organization.
In-app photo viewing, zooming, and video playback.
Common everyday media actions: selection, sharing, supported editing, hiding/unhiding, deletion.
User-selected additional folders where Android permissions and storage access allow them.
Telegram account/destination connection through a validated supported integration.
Saved Messages and private-channel destination options, subject to validation.
Manual, automatic, and hybrid/selective backup.
Wi-Fi/mobile-data upload controls, pause/resume, queue, retry and progress.
Original-file backup and metadata preservation.
Private Backup Gallery protected by device authentication.
Cloud-only browsing, retrieval, download, restore, share and explicit remote deletion.
Local/cloud copy relationship and status management.
Duplicate prevention and backup-health visibility as recommended product capabilities.
New-device restore/recovery workflow.
Appropriate local notifications and status messages for long-running work.
Accessibility and support for the Android permission/background-work model.
5.2 Out of scope unless the product owner separately approves a change
Building a replacement Telegram messenger or full Telegram chat client.
Social feeds, public profiles, comments, likes, community features, or social sharing networks.
AI photo generation, AI editing, automatic facial recognition, or cloud AI processing.
An FCG-owned cloud-storage backend or FCG-managed storage quota.
Replacing the phone's camera application.
Replacing Telegram with Google Drive, Dropbox, OneDrive, or another cloud provider.
A paid FCG storage subscription or a requirement to purchase Telegram Premium.
A dedicated music streaming/player experience. Music and audio may be supported as general files, but a music product is not a core requirement.
Silent compression, splitting, conversion, or other workarounds that change original files.
Automatic deletion of either local or remote copies as a side effect of deleting the other.
Copying Chitralaya's interface or assuming its internal design is automatically suitable.
Any feature that materially changes the product into a general-purpose cloud drive.
6. Users and primary use cases
6.1 Primary user
An Android phone owner who wants a fully functional gallery for local media and the option to back up selected or automatically selected media to their own Telegram storage.
6.2 Primary use cases
UC-01 — First local use: Install FCG, grant full or partial media access, and browse accessible existing media.
UC-02 — Everyday gallery: Open a photo, zoom, move between media, play a video, share, edit where supported, or delete a local item.
UC-03 — Hide local media: Hide a selected local item from ordinary gallery views and later find/unhide it.
UC-04 — Manual backup: Select one or more photos/videos/files and explicitly add them to the backup queue.
UC-05 — Automatic backup: Choose folders and media types; newly discovered eligible items enter the queue according to the selected network rules.
UC-06 — Selective/hybrid backup: Automatically back up selected folders while manually backing up individual items elsewhere.
UC-07 — Monitor backup: View pending, waiting, uploading, completed, failed, and paused items; pause, resume, or retry.
UC-08 — Browse cloud archive: Authenticate and open the Backup Gallery; browse and preview remote items without opening Telegram.
UC-09 — Retrieve cloud-only item: Download or restore a media item that no longer exists locally.
UC-10 — Change phone: Install FCG elsewhere, connect the same Telegram account, rediscover the archive, and restore chosen content.
UC-11 — Manage separate copies: Delete a local copy while keeping the remote backup, or delete the remote backup while retaining the local file.
UC-12 — Offline use: Use the Local Gallery and any already downloaded/cached backup items without internet; see clear explanations for remote-only actions that need internet.
7. Product terminology and library model
The following terms must be used consistently in product copy, data models, tests, and reports.
Term
Meaning
Local Gallery
Main gallery of media available to FCG from the device and permitted folders.
Local item
A photo, video, or other file stored on the device or in a user-accessible location.
Backup Gallery
Separate FCG area listing items confirmed as stored in the configured Telegram destination.
Cloud backup
The remote Telegram-stored copy of an item. It is not an FCG-hosted copy.
Cloud-only item
A remote backup whose local original is not currently available on the device.
Backup destination
Saved Messages or a selected private Telegram channel, if supported by the chosen integration.
Backup source
A local file, media selection, folder, or eligible category selected by the user for backup.
Backup queue
Persisted work waiting to be uploaded or retried.
Restore
Downloading a cloud-backed item and saving it to a local device location.
Hide
Removing an item from ordinary Local Gallery views without deleting the file or its cloud backup.
Local authentication
Android device credential/biometric verification required to enter the Backup Gallery.
Original
The actual source file bytes, not a compressed thumbnail or preview.
7.1 Two related but separate libraries
FCG must present two logically distinct libraries:
A. Local Gallery
Shows the accessible local files.
Does not require Telegram connection.
Is available offline for local content.
Can operate when backup is disabled or not configured.
Does not automatically upload everything it displays.
B. Backup Gallery
Shows only items that FCG has confirmed exist in the selected Telegram destination.
Requires local device authentication to enter.
Must work as an in-app media library, not just a list of Telegram chat messages or links.
Must support opening, playback, search/filter/browse, download, restore, sharing and explicit remote deletion.
Must distinguish cloud-only files, locally cached files, local-and-cloud copies, and remote items no longer available.
The UI must not merge local-only and remote-only states in a way that makes users believe an item is backed up when it is not.
8. Functional requirements
Priority definitions:
MUST: Required for the product's core acceptance.
SHOULD: Strongly expected; may be phased if a documented technical reason exists and the owner approves.
COULD: Useful enhancement, not a release blocker unless approved.
OPEN: Requires product-owner decision or technical/policy validation.
8.1 Installation, onboarding and permissions
FR-001 — First launch (MUST). FCG must explain its purpose as a local Android gallery with optional Telegram backup. The first-run experience must not imply that backup is enabled by simply installing the app.
FR-002 — Progressive permission requests (MUST). Request permissions when the user tries to use the relevant feature. Explain why access is needed in ordinary language.
FR-003 — Full, partial and denied access (MUST). The gallery must reflect the actual media access granted by the operating system. It must not treat partial access as an empty library or claim to display every device item when access is limited.
FR-004 — Permission changes (MUST). Re-check media permissions and refresh the visible library when the app resumes or the user changes permissions in Android Settings. Gracefully handle files that are no longer accessible.
FR-005 — Android-version behavior (MUST). Support the applicable Android storage/media permission model for the chosen minimum supported version. In particular, planning and implementation must account for Android 14+ Selected Photos Access and the READ_MEDIA_VISUAL_USER_SELECTED behavior where relevant. Use the Android system photo picker where it best fits a user-selected import/selection flow.
FR-006 — No unnecessary broad storage access (MUST). Do not request all-files access or other broad permissions unless a documented core requirement cannot be met using narrower supported access and the product owner approves the justification.
FR-007 — Telegram is optional (MUST). A user may skip account connection and continue using the Local Gallery. FCG must not block local gallery use behind Telegram authentication.
FR-008 — Explain network dependency (MUST). Clearly distinguish features that work offline from cloud operations that require an internet connection.
8.2 Local media discovery and organization
FR-009 — Discover existing media (MUST). After access is granted, discover and display existing accessible photos and videos without requiring the user to import each file manually.
FR-010 — Detect new media (MUST). Detect or refresh media added through the phone camera and other applications, subject to Android storage/indexing behavior and granted access.
FR-011 — Media updates and removals (MUST). Reflect changes to files that are added, edited, moved, deleted, or become inaccessible. Do not leave broken thumbnails or stale items indefinitely.
FR-012 — Albums/folders (MUST). Provide useful browsing by device albums/folders in addition to the main timeline/grid. Include user-selected additional folders where the Android storage-access model permits it.
FR-013 — Date organization (MUST). Provide date-based browsing or grouping. Prefer the media's available capture date for photos/videos; do not confuse Telegram upload time with capture time.
FR-014 — Media categories (MUST). At minimum, distinguish photos and videos. General file backups must be discoverable in a separate file-oriented view or filter.
FR-015 — Sorting (SHOULD). Provide intuitive sorting such as newest/oldest and relevant grouping. Exact available sort options may be finalized during Phase 2 UX work.
FR-016 — File metadata (SHOULD). Where available, preserve/display filename, media type, file size, dimensions/duration, capture date and relevant metadata. Missing or malformed metadata must not crash the gallery.
FR-017 — Unsupported content (MUST). Unsupported or unreadable media must fail gracefully with an understandable placeholder/error; it must not crash the entire gallery.
8.3 Local photo and video experience
FR-018 — Photo viewer (MUST). Open local photos in a dedicated viewer and allow zooming in/out and moving to adjacent items.
FR-019 — Video playback (MUST). Play local videos inside FCG with working playback controls. A black screen, silent failure, permanently stuck loading state, or unusable playback is a release-blocking defect for supported files.
FR-020 — Video controls (MUST). Provide core controls such as play/pause, seek, and playback position/time. Handle orientation and lifecycle changes without losing the user's place unnecessarily.
FR-021 — Editing (MUST, supported scope). Provide useful photo-editing functionality supported by the agreed product scope. The exact editing toolset is an OPEN DECISION; it must not be represented as complete until each visible control works and edits have a defined save/undo/original-preservation behavior.
FR-022 — Non-destructive edit behavior (SHOULD). Prefer a safe editing flow that does not silently destroy the only original. Clearly communicate whether an edit creates a new file, replaces a file, or can be reverted.
FR-023 — Sharing (MUST). Share local photos/videos through Android's normal share mechanism. Shared content must be readable by the receiving app and the share action must handle unavailable files.
FR-024 — Single and multi-selection (MUST). Allow selecting one or multiple items for supported actions including backup, share, delete and hide.
FR-025 — Local deletion (MUST). Allow the user to delete local items with clear confirmation/permission handling where Android requires it. Do not silently delete the remote Telegram backup.
FR-026 — Hide local items (MUST). Allow selected local media to be hidden from ordinary gallery views without deleting it or automatically changing its remote-backup state.
FR-027 — Manage hidden items (MUST). Provide a way to find, view, unhide and manage hidden items. Hidden must not mean deleted, backed up, or encrypted unless a separate approved feature explicitly provides those properties.
FR-028 — Optional Local Gallery lock (OPEN/COULD). The ordinary Local Gallery does not require an app lock by default. An optional lock may be considered, but it must not interfere with the mandatory Backup Gallery lock.
8.4 Telegram connection and account lifecycle
FR-029 — Direct, understandable setup (MUST). The user must be guided through the supported Telegram integration setup without manually forwarding each file through the Telegram app.
FR-030 — Telegram app need not remain open (MUST, subject to API capability). Once setup is complete, FCG should perform its permitted backup and retrieval operations without requiring the Telegram application to stay open. This must be validated against the selected integration.
FR-031 — Authentication state handling (MUST). The connection flow must handle all states returned by the selected Telegram integration, such as phone-number entry, verification code, two-step verification password, re-authentication, cancellation and logout. Do not assume verification codes always arrive by SMS; follow the actual documented Telegram authorization flow.
FR-032 — Account status (MUST). Show whether Telegram is connected, disconnected, waiting for authentication, unavailable, or requires re-authentication.
FR-033 — Session protection (MUST). Protect authentication/session material using an appropriately secure Android storage design. Do not place credentials, tokens, session keys or private values in source control, logs, crash reports or plain-text configuration files.
FR-034 — Disconnect/logout (MUST). Allow the user to disconnect FCG from Telegram. Explain what happens to local app data, cached files, queued work and remote backups. Disconnecting must not delete remote content by default.
FR-035 — Reconnect (MUST). Allow a user to reconnect or re-authorize and resume access to their previously configured backup destination where it remains available.
FR-036 — Telegram API transparency (MUST). Clearly disclose inside the app and, if distributed through an app store, in the store description that FCG uses the Telegram API and is part of the Telegram ecosystem, subject to Telegram's current terms.
FR-037 — Telegram branding restrictions (MUST). Product branding must comply with Telegram API terms. The app title must not include “Telegram” unless Telegram's stated “Unofficial” exception is followed; do not use Telegram's official logo. FCG's own name is FREE CLOUD GALLERY.
FR-038 — API credentials (MUST). The app's Telegram API integration must use an API ID obtained for the application as required by Telegram. The process for obtaining, configuring, protecting and distributing required values must be documented without committing secrets.
8.5 Backup destinations
FR-039 — Saved Messages destination (OPEN/MUST IF VALIDATED). Support the user's Telegram Saved Messages as a destination if the selected user-account integration is permitted and can reliably create, enumerate, identify, retrieve and delete the FCG-managed backup items.
FR-040 — Private channel destination (OPEN/MUST IF VALIDATED). Support a private Telegram channel controlled by the user if the selected integration supports it. Verify the connected account's channel membership and posting permissions before enabling backup.
FR-041 — No public-channel substitution (MUST). Never silently substitute a public channel or another person's destination for the user's selected private destination.
FR-042 — Destination selection (OPEN). The setup flow for choosing Saved Messages or a private channel must be defined after integration validation. Do not assume the user can select a destination that the API cannot access.
FR-043 — Destination identity (MUST). Store enough non-secret destination identity and message/file reference information to link each FCG backup record to its actual Telegram remote item.
FR-044 — Destination change (MUST). If the user changes destinations, previously backed-up items must not silently disappear from the Backup Gallery. The product must retain the ability to show old-destination content and identify where future backups will go, or provide an owner-approved migration flow.
FR-045 — Missing destination (MUST). If the user deletes, leaves, loses access to, or changes permissions for a destination, explain that remote backup operations may no longer work. Do not continue to claim that an unavailable destination is healthy.
8.6 Backup selection and policy
FR-046 — Manual backup (MUST). Allow explicit selection of one or more media items/files for backup. No local item is uploaded only because it appears in the gallery.
FR-047 — Automatic backup (MUST). Allow the user to enable automatic backup for explicitly selected folders and/or media categories. Newly detected eligible items enter the backup queue automatically.
FR-048 — Hybrid backup (MUST). Allow automatic backup for selected folders while preserving manual backup for individual items outside those rules.
FR-049 — Source-folder configuration (MUST). Let the user add/remove folders from automatic-backup eligibility wherever Android permissions allow. Gallery visibility and backup eligibility must be separate controls.
FR-050 — Category controls (SHOULD). Allow automatic backup to be limited to selected media categories, at least photos and videos.
FR-051 — Exclusion filters (COULD). Consider filters for folders or categories the user does not want backed up, such as screenshots or downloads. A filter must not silently override a direct manual selection.
FR-052 — Existing-media first backup (OPEN). Decide whether enabling automatic backup offers a one-time selection/queue of existing media in chosen folders or applies only to new media from that point onward. The app must clearly explain the selected behavior before creating a large initial queue.
FR-053 — Hidden items and backup (OPEN). Decide whether hidden local items are excluded from automatic backup by default, included, or controlled by a separate setting. Never silently assume hidden means selected for backup.
FR-054 — Backup confirmation (MUST). Before enabling a broad automatic-backup rule, show the user which folders/categories are included and the current network policy. Make the scope understandable.
8.7 Network policy and backup scheduling
FR-055 — Wi-Fi only (MUST). Provide a Wi-Fi-only policy for automatic uploads.
FR-056 — Wi-Fi and mobile data (MUST). Provide a policy allowing uploads on Wi-Fi and mobile data.
FR-057 — Mobile data disabled (MUST). Provide a policy that prevents backup uploads over mobile data.
FR-058 — Respect restrictions (MUST). If the network policy does not allow the current connection, keep work queued/waiting. Never silently use mobile data when the user chose Wi-Fi only.
FR-059 — Pause/resume (MUST). The user can pause and resume the backup queue. Pausing must not mark unfinished uploads as successful.
FR-060 — Persistent pending work (MUST). Retain pending backup work across app process death and device restart as far as Android and the selected background execution model permit.
FR-061 — Realistic background expectation (MUST). Communicate that Android may defer background work because of battery, network, system scheduling, app standby or manufacturer restrictions. Do not promise instantaneous or uninterrupted backup in all circumstances.
FR-062 — Charging-only option (OPEN/COULD). A user-controlled charging-only condition may be offered as an optional setting. It is not mandatory until approved.
FR-063 — Notifications (SHOULD). Provide appropriate notifications for meaningful long-running backup events, failures or completion. Respect Android notification permission and user notification settings. Notifications must not reveal sensitive media content unnecessarily.
FR-064 — Scheduling (OPEN). Decide whether the product needs a schedule/time-window control or whether network constraints and Android background scheduling are sufficient for the first release.
8.8 Queue, upload integrity and error handling
FR-065 — Explicit item states (MUST). Each selected backup item must expose a truthful state. At minimum, distinguish:
Not selected/not backed up.
Queued/pending.
Waiting for an allowed network or system condition.
Preparing/checking.
Uploading.
Verifying/recording remote reference.
Backed up/confirmed.
Failed/retry required.
Paused or cancelled.
Remote copy unavailable/deleted.
Local original missing or inaccessible.
FR-066 — Accurate completion (MUST). Mark an item as backed up only after the Telegram integration confirms upload success and FCG has persisted the reference needed to locate the remote copy again.
FR-067 — Interrupted uploads (MUST). Handle interrupted or process-terminated uploads without falsely marking them complete. Retry or resume only through mechanisms supported by the integration; do not pretend that every Telegram upload is byte-resumable if the API does not provide that capability.
FR-068 — Retry (MUST). Allow failed items to be retried individually and/or in a controlled batch. Use sensible error-specific retry handling rather than endlessly repeating permanent failures.
FR-069 — Error explanation (MUST). Explain actionable causes such as no internet, disallowed mobile data, permission revoked, Telegram session expired, destination unavailable, file too large, unsupported file, storage shortage or Telegram rate limiting.
FR-070 — Queue persistence (MUST). Preserve queue records and enough state to recover after app restart. Do not lose all queued work merely because the app process is killed.
FR-071 — Batch control (SHOULD). Support pausing, resuming and retrying multiple items without forcing users to restart the entire archive.
FR-072 — Duplicate prevention (SHOULD). Avoid creating unnecessary duplicate remote copies when the same local item is rediscovered, selected repeatedly, or encountered through more than one selected folder. Define a stable matching strategy and allow intentional duplicate uploads only if the user explicitly asks for them.
FR-073 — Upload verification (MUST). Where technically supported, verify file size and a content hash or equivalent integrity signal against the original. If the remote API does not allow full verification, document the exact guarantee available and do not overstate integrity.
FR-074 — File-size preflight (MUST). Check the selected integration's current upload limits before attempting a large file. Explain when a file cannot be backed up under the user's account/API path.
FR-075 — No silent degradation (MUST). If a file exceeds a limit, fails, or is unsupported, leave it visibly unbacked-up. Do not silently compress, truncate, convert, split, or discard content to force success.
FR-076 — Rate limiting (MUST). Handle Telegram rate-limit responses and temporary service errors safely. Queue and retry in accordance with the API's returned constraints; do not repeatedly flood the service.
FR-077 — Backup summary (SHOULD). Provide a health/status summary of confirmed backups, pending/waiting items, failures, and items not selected for backup.
8.9 Original quality and metadata
FR-078 — Preserve original bytes (MUST). Backup the original file as a file/document or equivalent uncompressed mechanism supported by the validated API. Do not use a compressed photo-send path when it changes the original.
FR-079 — No automatic conversion (MUST). Do not silently transcode video, resize images, strip metadata, alter file extensions, or split files. Any future conversion/splitting option requires a separately approved specification and must preserve a recoverable exact original if described as backup.
FR-080 — Filename and type (MUST). Preserve the original filename and meaningful media/file type when the API permits it. If the service changes or omits metadata, keep the original metadata in FCG's index where possible.
FR-081 — Capture metadata (SHOULD). Preserve available capture date/time and relevant photo/video metadata. Use capture date for chronological presentation where available; also retain upload time separately.
FR-082 — Large-file handling (MUST). Show the actual limit that applies to the user's selected API method and account tier. Do not describe a per-file limit as a total storage quota.
8.10 Backup Gallery access and browsing
FR-083 — Mandatory local authentication (MUST). Entry to the Backup Gallery must require successful local authentication using an accepted Android device credential or supported biometric method.
FR-084 — No insecure fallback (MUST). If the device cannot provide an acceptable authentication method, explain what the user must configure. Do not silently remove the Backup Gallery lock or replace it with a weak default PIN without owner approval.
FR-085 — Re-authentication policy (OPEN). Define when the app must ask for authentication again (for example, after leaving the app, screen lock, or a configurable timeout). The lock must not be bypassed by navigation, notifications, deep links or app lifecycle changes.
FR-086 — Backup-only content (MUST). List only confirmed remote backups in the Backup Gallery. Queued and failed local items may appear in backup status screens, but must not be mixed into the confirmed backup library.
FR-087 — Browse and filter (MUST). Allow browsing backed-up photos/videos by date and media type, with access to general backed-up files.
FR-088 — Search (SHOULD). Provide search for supported metadata such as filename and date. Do not imply full-content indexing of arbitrary documents unless implemented and approved.
FR-089 — Full in-app photo viewing (MUST). Open backed-up photos from inside FCG. Use a cached local original or retrieve it from Telegram as required. Provide zooming and adjacent-item navigation where applicable.
FR-090 — Full in-app video playback (MUST). Play backed-up videos inside FCG after retrieving or using a local/cache copy. Handle buffering, offline state and unsupported formats clearly.
FR-091 — In-app file details (SHOULD). Show useful file information including filename, size, type, backup state, upload date and original capture date when known.
FR-092 — Remote-only indicator (MUST). Clearly distinguish remote-only items from locally available/cached items. Explain when an internet connection is needed to fetch the original.
FR-093 — No Telegram handoff requirement (MUST). Normal Backup Gallery browsing, previewing, downloading, restoring and deletion management must be performed within FCG. Opening Telegram must not be required for ordinary archive use.
8.11 Download, cache and restore
FR-094 — Download single item (MUST). Download an individual backed-up item to the device.
FR-095 — Restore selected items (MUST). Allow selecting multiple remote items and restoring them in a controlled batch.
FR-096 — Restore location (MUST). Save restored photos/videos to a gallery-visible location where the user expects them to appear in the device gallery. Let the owner-approved UX define an appropriate destination and explain it to users.
FR-097 — Original-file restoration (MUST). Restore the original file bytes and filename where Telegram/API capabilities permit. Do not restore only a thumbnail or lower-quality preview while labelling it the original.
FR-098 — Metadata restoration (SHOULD). Preserve capture date and available metadata. Where Android or the source file prevents restoration of a metadata field, document and handle it without corrupting the media.
FR-099 — Restore queue/status (MUST). Show restore progress, wait conditions, errors, and completion. Handle interruptions and avoid duplicate local files when the same item is restored repeatedly unless the user explicitly requests another copy.
FR-100 — Cache management (SHOULD). Cache thumbnails and recently opened/downloaded files as needed. Provide predictable cache behavior and avoid filling device storage silently. The user must be able to understand and clear app-managed cache without deleting remote backups.
FR-101 — Offline archive behavior (MUST). While offline, show cached metadata/thumbnails and allow already downloaded content to open. Clearly explain that a remote-only original cannot be retrieved without internet.
FR-102 — Restore on another device (MUST). After connecting the same Telegram account on a fresh FCG installation, the app must be able to rediscover the user's FCG backups in the configured destination and restore chosen items, subject to service/API availability.
FR-103 — Rebuild archive index (MUST). The product must not depend exclusively on the old phone's local database to locate remote backups. A recovery/discovery strategy must be designed and validated so a new installation can reconstruct the backup catalogue from Telegram and/or an owner-approved backup manifest mechanism.
FR-104 — Full restore (OPEN/COULD). Selective restore is required. A one-action full-library restore may be added if it can be made safe, resumable and user-controlled.
8.12 Local/cloud relationship and deletion semantics
FR-105 — Independent deletion (MUST). Deleting a local item must not automatically delete its Telegram backup.
FR-106 — Independent remote deletion (MUST). Deleting a Telegram backup from FCG must not automatically delete the local file.
FR-107 — Explicit combined deletion (COULD). If a future action deletes both copies, its confirmation must state clearly that both the local file and the remote backup will be deleted.
FR-108 — Hide is not delete (MUST). Hiding a local item must not delete it, remove its remote backup, or mark it as unbacked-up.
FR-109 — Edited local item (MUST). If a local file changes after a backup, FCG must detect or otherwise represent that the local item may differ from the remote copy. It must not imply that the remote backup automatically updates.
FR-110 — Backup version choice (OPEN). Decide whether a changed item creates a new remote version, replaces the previous backup after explicit confirmation, or asks the user how to proceed. The default must not silently destroy the only known previous remote version.
FR-111 — Remote deletion outside FCG (MUST). If a user deletes or changes a backed-up Telegram message outside FCG, the next relevant refresh must detect or report the remote item as unavailable. FCG must not continue presenting a known-deleted item as a healthy restorable backup.
FR-112 — Remote deletion confirmation (MUST). Remote deletion must clearly name its scope and warn that the Telegram copy will be removed. It must not delete the local original unless the user separately requests that action.
FR-113 — Account deletion/remote loss disclosure (MUST). Explain that FCG does not own or control Telegram's infrastructure. If the Telegram account or relevant Telegram messages/destination are deleted or become inaccessible, FCG cannot guarantee remote backup availability.
8.13 Other supported files
FR-114 — General file backup (MUST). Allow the user to select non-photo/video files for backup, including common documents and general file types, subject to accessible storage permissions and Telegram limits.
FR-115 — General file catalogue (SHOULD). Provide a simple way to find backed-up non-photo/video files in the Backup Gallery.
FR-116 — No implied document editor (MUST). FCG is not required to become a document editor or dedicated music player. It may open/share files through compatible Android applications where appropriate.
8.14 Settings, diagnostics and support
FR-117 — Backup settings (MUST). Provide understandable controls for account connection, destination, automatic/manual policy, selected folders/categories, allowed networks, pause/resume and relevant cache settings.
FR-118 — Status and diagnostics (SHOULD). Provide enough diagnostic information for the user to understand common failures without exposing credentials, session data or private media content.
FR-119 — Safe logs (MUST). Logs and crash diagnostics must not contain Telegram credentials, private tokens, file contents, authentication codes, or unnecessary sensitive media metadata.
FR-120 — Data export/recovery information (SHOULD). Document what local catalogue/settings data can be exported or reconstructed. Do not misrepresent an export of the app's metadata as an export of the actual Telegram-backed media files.
9. Key user journeys and expected behavior
9.1 First launch and Local Gallery
User installs and opens FCG.
FCG briefly explains the local gallery and optional Telegram backup.
FCG requests relevant media access at the time it is needed.
The user may grant full access, selected access, or deny access.
FCG displays accessible media or a useful explanation and action when access is limited/denied.
FCG indexes media progressively and presents a usable gallery as soon as practical; it must not require an internet connection.
Telegram setup is offered as optional and may be completed later.
Acceptance: A user who never connects Telegram can still browse and use permitted local photos/videos offline.
9.2 Configure Telegram backup
User opens backup setup.
FCG explains that Telegram is the external storage provider and that backup is optional.
FCG performs the supported Telegram authorization process.
FCG verifies which destinations the selected integration can access.
User chooses Saved Messages or an eligible private channel if both options are supported; otherwise only validated options are shown.
User chooses manual, automatic, or hybrid behavior.
User selects eligible folders/categories and upload network policy.
Before enabling broad automatic backup, FCG summarizes what will be uploaded and asks for clear confirmation.
FCG shows the queue and status.
Acceptance: No media is uploaded before the user has selected a backup action or confirmed an automatic-backup rule.
9.3 Manual backup
User selects one or more local items.
User chooses Back Up.
FCG checks access, file type, file size, destination and network policy.
FCG queues or begins eligible work.
FCG reports progress and any wait/failure state.
FCG marks the item confirmed only when upload and remote-reference persistence succeed.
The item becomes available in the Backup Gallery.
9.4 Automatic backup
User has an active automatic-backup rule.
New eligible media appears in a selected source folder.
FCG detects it and adds it to the persisted queue.
If the network is not allowed, the item remains waiting.
When Android scheduling and the allowed network conditions permit, FCG performs the upload.
FCG records and exposes the confirmed state or a useful failure.
Acceptance: Repeated scans and app restarts do not silently create unnecessary duplicate cloud copies or lose pending queue entries.
9.5 Open a cloud-only photo or video
User authenticates to enter the Backup Gallery.
User opens a remote-only item.
If a valid local cache/original exists, FCG uses it.
Otherwise FCG explains that the original must be downloaded and checks network availability.
FCG retrieves the file, displays progress, and opens the item within FCG.
If retrieval fails or the remote item no longer exists, FCG displays a truthful error and updates the item's state.
9.6 Restore to the phone
User selects one or more items in the Backup Gallery.
User chooses Download/Restore.
FCG checks available device storage and retrieves the files.
FCG writes restored files to the selected/defined gallery-visible location.
FCG updates the Local Gallery and keeps the cloud-backup association.
FCG avoids duplicate local files on repeated restore unless explicitly requested.
9.7 Delete and hide
Every destructive action must identify its target:
Delete from device: removes the local file, leaving remote backup untouched.
Delete cloud backup: removes the Telegram copy, leaving local file untouched.
Hide: removes item from ordinary local-gallery views without deleting either copy.
Delete both: only if implemented, clearly identifies both copies and requires explicit confirmation.
9.8 Offline use
When internet is unavailable:
Local browsing, local viewing, supported editing, sharing, hiding and deletion continue to work for accessible local files.
The user may select items for a future backup and queue them.
Cached backup thumbnails and metadata may remain visible.
Previously downloaded backup files may open.
Remote refresh, new uploads and cloud-only original downloads wait until network access is restored.
10. Data and content lifecycle requirements
This section defines product-level information that must be represented. It does not prescribe the final database schema or technology.
10.1 Local media record
A local media record should track, where available:
Local stable identifier/URI and current accessibility.
Original filename, MIME/type, size and file location/folder.
Photo dimensions or video duration/resolution where available.
Capture/creation date and modification date where available.
Hidden status.
Whether the item is selected/eligible for backup.
Current backup relationship and whether the local item is newer/different from its remote copy.
10.2 Remote backup record
A remote backup record should track, where available:
Stable FCG record identifier.
Telegram account/destination identity without exposing credentials.
Remote message/file identifiers or equivalent retrievable references.
Original filename, type and size.
Original capture date and Telegram upload date as separate values.
Upload/confirmation state.
Integrity information that the selected API supports.
Local counterpart association, if one exists.
Remote availability/last verification state.
Version relationship if a local file changes and another backup is created.
10.3 Queue record
A queue record should survive process death and track:
Source item and source location.
Destination.
User-selected or automatic rule that created the task.
Current state, progress when available, retry count and last error category.
Network/charging constraints applicable to the task.
Whether the remote upload was confirmed and its reference persisted.
10.4 Catalogue reconstruction
A new installation must not require the old device's private database to rediscover remote backups. During Phase 1, the team must prove a robust archive-discovery strategy for the selected destination. This may require enumerating destination messages, identifying FCG-managed records, and/or a documented manifest/index approach. The strategy must be resilient to local database loss and explain how it detects missing or externally deleted messages.
If the selected Telegram API/destination cannot support reliable discovery and retrieval after reinstall, the product must not claim that complete device migration/restore is supported until the design is changed and approved.
10.5 Data-copy relationship
One local item may have zero, one or more backup records over its lifetime. The UI must communicate the current relationship clearly. A remote backup can outlive its local file; a local file can exist without a backup; a changed local file may differ from an older remote backup.
11. Product-level non-functional requirements
11.1 Reliability
NFR-001: Local Gallery must not depend on Telegram availability.
NFR-002: A recoverable upload failure must not corrupt or discard the original local file.
NFR-003: Queue state must survive ordinary app process death and device restart to the extent supported by Android scheduling.
NFR-004: FCG must not report completion without evidence of remote success and a persisted retrieval reference.
NFR-005: A single unreadable media item must not crash or block the whole gallery.
NFR-006: A missing/expired session or inaccessible destination must produce a clear recoverable state.
11.2 Performance and resource use
NFR-007: The Local Gallery must remain responsive while thumbnails load, media are indexed, and backup operations run.
NFR-008: Large libraries must be loaded incrementally; avoid loading every full-resolution file into memory at once.
NFR-009: Scrolling must remain smooth on the agreed low/mid-range reference devices. Phase 1 planning must define the reference device set and numeric acceptance thresholds before performance implementation is considered complete.
NFR-010: Photo viewing and video playback must not block the main UI thread during file I/O, decoding or network retrieval.
NFR-011: Background backup must have bounded resource usage and follow Android background execution constraints.
NFR-012: Cache and restored-file storage use must be visible/understandable and must not silently consume unlimited device storage.
NFR-013: Battery/data use must be considered, especially for initial backup and large videos.
11.3 Offline and network resilience
NFR-014: Local features must function offline for accessible local media.
NFR-015: Cloud tasks must handle loss of connectivity, connection changes, timeouts, rate limits and service unavailability.
NFR-016: The app must not assume that a background job runs at an exact time. Android's persistent work systems schedule work when constraints are met, but can defer execution; user-facing language must be honest about this.
11.4 Privacy and security
NFR-017: Backup Gallery access must be protected by local device authentication.
NFR-018: Telegram sessions, credentials, tokens and other sensitive integration material must be protected at rest and excluded from logs/source control.
NFR-019: FCG must not upload files outside the user's selected backup policy.
NFR-020: No media content, authentication code, session material or unnecessary sensitive metadata may be sent to analytics or diagnostics.
NFR-021: The app must explain that a local app lock protects entry to FCG's Backup Gallery; it does not automatically make Telegram Saved Messages/private-channel content end-to-end encrypted or invisible to Telegram.
NFR-022: The product must not claim that Telegram-backed content is encrypted with a security model that has not been implemented and verified.
NFR-023: Security/privacy requirements apply in every phase; Phase 3 provides the dedicated comprehensive hardening and audit.
11.5 Compatibility and accessibility
NFR-024: Minimum Android version, target SDK policy, supported CPU ABIs, and reference devices must be selected and recorded in Phase 1 planning. Do not promise support for every Android phone before defining the support matrix.
NFR-025: Respect Android's current media permission behavior, including partial photo/video access and permission changes.
NFR-026: Handle common device lifecycle conditions including rotation, background/foreground transitions, process death, low storage and battery restrictions.
NFR-027: Core flows must be usable with system text scaling and screen readers; controls must have meaningful labels and adequate touch targets.
NFR-028: Color and status indicators must not be the only way to communicate backup state.
11.6 Maintainability and testability
NFR-029: The product must have clear boundaries between local media, Telegram integration, queue/orchestration, catalogue/index, and UI responsibilities.
NFR-030: Telegram operations must be testable independently from the gallery UI, using controlled test doubles where appropriate.
NFR-031: Destructive actions, backup-state transitions, permission edge cases, account lifecycle and restore behavior must have repeatable automated tests.
NFR-032: Critical functionality must be testable on physical Android devices, not only emulators.
NFR-033: External dependencies and reused source code must be recorded with version, license, purpose, known risks and upgrade approach.
12. Telegram integration feasibility, constraints and compliance gate
This is a critical product risk. Telegram is an external platform; FCG does not control its storage, API limits, account policy, service availability or retention behavior.
12.1 The integration choices are not interchangeable
At least two approaches have been discussed/researched:
A. Telegram Bot API approach
Chitralaya CloudGallery's public F-Droid description and source repository describe a Bot API setup using a bot token and chat ID.
The standard hosted Bot API documentation currently describes uploads up to 50 MB for general files and bot downloads up to 20 MB through the documented file retrieval path.
A bot-based destination workflow does not automatically provide access to the user's personal Saved Messages. It generally requires a chat/group/channel that the bot can access and is allowed to post to.
This may be useful for private-channel/private-chat backup patterns, but it must be proven against FCG's full archive, retrieval, restore and destination requirements.
B. Telegram user-account/client API approach
Telegram's client API and TDLib are intended for building Telegram client applications and support user authorization and file operations.
Telegram's FAQ currently states that users can share files up to 2 GB each, or 4 GB each with Telegram Premium. These are Telegram file-sharing limits, not a guarantee that every API method or third-party integration automatically gets those exact capabilities.
TDLib supplies Java/JNI bindings and is a possible Android integration candidate, but its native build/dependency/ABI impact and compliance implications must be tested.
A user-account approach is the likely path to investigate for Saved Messages, but access and behavior must be proven using the actual API methods and current terms.
The product owner has not yet approved the final integration approach. Do not select one solely because it is easier to implement. FCG must not make Telegram Premium a prerequisite for ordinary core backup; Premium may only affect the maximum per-file size available under Telegram's current rules.
12.2 File-size and original-quality implications
At the time this PRD was prepared, Telegram's official FAQ describes a maximum file size of 2 GB per file for ordinary accounts and 4 GB with Premium. The Bot API's standard hosted upload path documents lower limits (50 MB for general files), and its standard download path documents a 20 MB maximum. These are per-file/API-method constraints, not the user's total storage quota.
Telegram's FAQ explains that ordinary photo sending can compress an image, while sending it as a file preserves the original photo without compression. Therefore:
FCG must use an original-file-preserving path for backups.
FCG must check the actual limits for the exact API path and account tier.
FCG must not claim that a Bot API implementation supports 2 GB/4 GB user-account uploads merely because Telegram's FAQ lists those account-level file-sharing limits.
FCG must not silently fall back to a compressed photo or lower-quality video.
Oversized files remain visibly unbacked-up with an explanation.
Any file splitting/reassembly behavior is outside scope until explicitly approved and fully specified.
12.3 Telegram API terms are a release gate
Telegram's current API Terms of Service require third-party applications to comply with privacy/security requirements, obtain their own API ID, clearly disclose that the app uses the Telegram API and is part of the Telegram ecosystem, and follow restrictions on the app title and official Telegram logo. The terms also state requirements concerning expected basic Telegram client functionality. This creates a material feasibility question for an app whose intended scope is a specialised gallery/backup product rather than a general Telegram messenger.
REQUIRES VALIDATION / GO-NO-GO: Before committing to a user-account API architecture or releasing Telegram integration, the project must assess whether FCG's specialised use case can comply with Telegram's current API Terms. Do not assume compliance. Do not expand FCG into a full messaging client to solve this without explicit owner approval. If the required integration is not permitted or cannot reliably support the promised product behavior, stop and present the evidence and alternatives to the product owner before changing product scope.
12.4 Telegram account and content risks
Telegram may change file limits, API behavior, authorization rules or rate limits.
Users can delete messages, channels or accounts, potentially removing access to remote backups.
Telegram may impose service-side restrictions, throttling or temporary failures.
The app cannot promise an independent storage SLA or permanent cloud retention.
A local FCG lock does not protect remote content from someone who can access the same Telegram account or destination.
The app must clearly explain that Telegram is the storage provider and that the user remains responsible for their Telegram account and destination access.
12.5 Mandatory technical proof before product commitment
During Phase 1 planning, produce an evidence-based integration proof covering:
Authorization and re-authentication flow.
API terms/compliance assessment.
Whether Saved Messages can be written, listed, searched/enumerated and retrieved.
Whether private channels can be selected, permission-checked, written to and enumerated.
Upload/download limits for the actual method used.
Original-file preservation.
Reliable remote item identifiers and catalogue reconstruction after reinstall.
External deletion detection or practical reconciliation.
Rate limits, retry behavior, network interruption and background constraints.
Session storage and logout behavior.
Whether the proposed design requires any FCG-operated server or paid service. If so, explain why and obtain owner approval before adopting it.
13. Reference application and source-code evaluation requirements
13.1 Chitralaya CloudGallery
Reference listing: Chitralaya CloudGallery on F-Droid
Source repository: AKS-Labs/CloudGallery on GitHub
The product owner specifically wants to understand the whole application and the full source-code structure, with special attention to the backend and Telegram backup implementation. The purpose is to decide whether reliable parts can be retained/adapted, whether security or reliability must be improved, or whether parts should be replaced.
The evaluation must not stop at the README, screenshots, app description or a superficial build. Review, as applicable:
Project/module structure and build configuration.
Application startup, navigation and lifecycle.
Local media access and permission handling.
Telegram authorization/configuration and destination model.
Upload/download code and file-size behavior.
Background work, scheduling, wake locks and notification behavior.
Queue persistence, retries, interruption handling and duplicate behavior.
Local database/index design and recovery/export behavior.
Credential/token/session storage and cryptographic use.
Logging, crash handling, network transport and error handling.
File metadata/original-quality handling.
Restore and remote catalogue discovery.
Dependency inventory, update status, licenses and known vulnerabilities.
Automated tests, reproducible builds and release workflow.
How its user interface is coupled to its backend and whether those boundaries can be separated safely.
No blind adoption: The source is a reference, not an approved base. Every reused component must pass a code-level review for correctness, security, reliability, maintainability, compatibility, licence obligations and fit with FCG's requirements. The exact source revision and license must be verified before code is copied or adapted. If no component passes, FCG should use the research findings but implement an independent solution.
Interface direction: FCG's gallery interface must be designed as a new experience. Do not copy Chitralaya's screens, layouts, colors, branding or interaction patterns merely because its backend is useful.
13.2 UnLim reference
Reference listing: UnLim — Unlimited cloud storage
UnLim was discussed as a reference for the general user experience of a standalone application using Telegram storage. Its visible behavior can inform research into backup setup, selected folders, automatic backup and Telegram-backed file access. Its public listing is not proof of its internal architecture. Do not assume its private implementation is known or copy it blindly.
13.3 Reference-evaluation report
The reference investigation must result in a report containing:
Sources and exact revisions inspected.
Architecture map and key data flows.
What is understood, what remains unknown, and how conclusions were verified.
Strong components worth considering.
Bugs, weaknesses, security concerns and technical debt.
Telegram API compatibility and actual upload/download limits.
License and attribution analysis.
Component-by-component recommendation: reuse, adapt, replace, learn from only, or reject.
Risks and tests required before any adoption.
The product owner makes the final reuse/adoption decision. An agent must not silently replace FCG's plan with a fork of a reference app.
14. Interface and experience requirements
This PRD defines product behavior, not a final visual design system. Detailed interface design belongs in the Phase 2 UI/UX specification and related design documentation.
The following product-level UX requirements are approved by the idea:
FCG must look and behave like a complete gallery, not like a technical backup dashboard with thumbnails attached.
Local Gallery and Backup Gallery must be easy to distinguish.
Backup setup must be understandable to a normal Android user; API terminology such as chat IDs, bot tokens or message IDs must not leak into the normal experience unless that setup approach is explicitly selected and unavoidable.
Every important control must perform a real action. No decorative buttons, fake progress indicators or placeholder interactions may be presented as finished functionality.
Backup status, cloud-only state, local availability and destructive-action scope must be clear.
Permission-denied, partial-access, offline, empty-library, no-backup, session-expired, failed-upload and missing-remote-item states must have useful screens/messages.
The Backup Gallery must always be protected by local authentication.
The Local Gallery must not require Telegram setup.
The entire gallery interface is to be designed specifically for FCG; do not inherit the reference app's interface as the design target.
OPEN DESIGN DECISIONS: Exact visual language, navigation, layout, gestures, typography, color system, animation, editing tools, and detailed screen composition are to be decided in the Phase 2 design specification. This PRD does not preselect a visual style.
15. Privacy, trust and user communication
Explain that Telegram is the remote storage provider and FCG is the app used to manage the local/backup gallery.
Explain that backup is optional and is governed by the user's selected rules.
Explain which folders/categories are eligible before automatic backup starts.
Explain Wi-Fi/mobile-data restrictions and that Android may defer background work.
Explain that remote-only originals need internet unless already downloaded.
Explain that deleting a Telegram backup and deleting a local file are separate actions.
Explain that a local app lock protects the Backup Gallery entry point, not the Telegram account itself.
Explain Telegram's external limits and account dependence without advertising guaranteed unlimited permanent storage.
Do not claim end-to-end encryption for ordinary Saved Messages/private-channel backups unless the actual storage path provides it and this has been verified.
Do not send media or credentials to an FCG server. Any proposed exception must be separately approved and documented.
Do not add invasive analytics, trackers or ads as assumed requirements. Any telemetry/monetization decision requires explicit approval and transparent disclosure.
16. Risks and mitigations
Risk
Impact
Required response
Telegram API terms may not permit or may constrain the specialised FCG use case
Could block the intended integration
Complete a policy/technical go-no-go review before committing to the API design or release.
Bot API limits may be much lower than user-account file-sharing limits
Large media cannot be backed up/retrieved as expected
Test the exact method; do not promise 2 GB/4 GB support based on Bot API documentation.
Saved Messages may not be reachable through a bot-based flow
A key destination requirement may fail
Prove Saved Messages support with the selected API before treating it as available.
Telegram changes service behavior or limits
Existing backup/retrieval behavior may change
Isolate Telegram integration, handle errors, revalidate current docs and maintain compatibility tests.
Telegram message/account/channel is deleted or inaccessible
Cloud backup may be lost
Show remote availability truthfully; warn that FCG cannot control Telegram retention.
Android background execution is deferred or restricted
Automatic backup may not run immediately
Persist queue state, use supported scheduling, communicate that timing is system-controlled.
Partial media permission is misunderstood
Missing media or privacy issue
Handle full/partial/denied states and permission changes correctly.
Local and cloud copies are confused
Accidental data loss
Keep independent actions and explicit confirmation scopes.
Chitralaya backend has hidden weaknesses or incompatible assumptions
Reuse could introduce defects/security risks
Review complete source and dependencies; reuse only after evidence-based approval.
Chitralaya source licensing is misunderstood
Legal/attribution issue
Verify exact upstream revision's license and obligations before code reuse.
Reinstall cannot reconstruct remote catalogue
Restore promise fails
Prove remote discovery/index design in Phase 1 before calling migration supported.
Large media causes lag, memory pressure or storage exhaustion
Poor user experience or crashes
Incremental loading, bounded caching, background I/O and reference-device performance testing.
17. Open product decisions requiring owner approval
These are not silently decided in this draft. The PRD authoring process must preserve them as explicit decisions until the owner approves a resolution.
ID
Open decision
Why it matters
Required evidence/owner action
OD-01
Telegram integration: Bot API, user-account/client API (such as TDLib), or another permitted mechanism
Determines Saved Messages access, file limits, login, restore and compliance
Technical proof plus Telegram terms review; owner approves one direction.
OD-02
Does Telegram permit FCG's specialised gallery-only use case under the current API terms?
Could be a release-blocking issue
Written assessment of current terms and API behavior before integration commitment.
OD-03
Should Saved Messages be the default destination, or should the user choose during setup?
Changes onboarding and storage organization
Validate Saved Messages access; owner chooses.
OD-04
How should private-channel selection/creation work?
Depends on API support and permissions
Prove channel listing, posting and discovery; owner chooses.
OD-05
First backup behavior for pre-existing media
Could create a very large unexpected queue
Choose opt-in initial backlog, new-media-only behavior, or an explicit one-time selection.
OD-06
Should hidden local items be eligible for automatic backup?
Hiding and backup selection must not conflict
Choose safe default and whether a separate setting is needed.
OD-07
What happens when a backed-up local file is edited?
Determines versioning and data safety
Choose new version, explicit replacement, or ask-per-item behavior.
OD-08
Which photo editing tools are required at first release?
“Edit” can mean a small or large feature set
Define the essential editing scope and save/original behavior.
OD-09
Is music only a general file type or does it need a dedicated library?
A dedicated player expands scope
Current recommendation: general file support only; owner confirms if needed.
OD-10
Should automatic backup support charging-only conditions?
Affects scheduling and settings
Decide during requirements/design after testing battery use.
OD-11
Is a schedule/time window needed?
Adds complexity beyond network constraints
Decide whether first release needs it.
OD-12
What is the minimum Android version and reference device matrix?
Determines compatibility, permission and performance targets
Research device reach and choose before implementation is locked.
OD-13
What is the exact Backup Gallery re-authentication timeout?
Affects privacy and convenience
Decide lock behavior for app switching, screen lock and idle timeout.
OD-14
Should FCG offer one-action full-library restore?
Could use substantial bandwidth/storage
Selective restore is required; owner decides whether full restore is also needed.
OD-15
Is optional Local Gallery locking wanted?
Separate from mandatory Backup Gallery protection
Default remains unlocked; owner may approve optional lock.
OD-16
Should cloud backups support album/folder organization in Telegram or only an FCG-side logical organization?
Telegram destinations may not map cleanly to folders
Prove destination capabilities and choose a user-facing model.
OD-17
Cache retention and offline-download policy
Affects device storage and offline behavior
Define cache limits, user-managed downloads and cleanup behavior.
OD-18
Monetization/telemetry policy
Affects privacy and store disclosures
Do not assume ads, tracking or paid tiers; owner must approve any such plan.
17.1 Decisions that are not open
The following are already part of the product idea and must not be weakened without the owner's approval:
FCG is a new Android gallery product.
Local Gallery must work without Telegram and offline for local media.
The product has both a Local Gallery and a separate in-app Backup Gallery.
Telegram is the intended cloud storage provider.
Backup is user-controlled and supports manual plus automatic/selective behavior.
Wi-Fi/mobile-data backup preferences are required.
Backup Gallery must require local authentication.
Backed-up media must be viewable/restorable from inside FCG, without having to open Telegram for normal use.
Local deletion and cloud deletion are separate.
The gallery interface will be redesigned completely for FCG rather than copied from Chitralaya.
Chitralaya's complete source/backend will be evaluated before any reuse decision.
The project uses three delivery phases followed by a separate final check.
18. Delivery phases and project governance context
This section records the product owner's intended delivery order. The detailed agent workflow, code ownership, branch strategy and prompt rules belong in AGENTS.md, SKILL.md and the phase prompts; they must not be improvised by coding agents.
Phase 1 — Backend
Purpose: complete and validate the internal application foundations and backend behavior before the full gallery interface is implemented.
Expected product/technical scope includes:
Source-code/reference investigation for Chitralaya and other approved references.
Telegram API feasibility and compliance proof.
Local media catalogue/data layer and permission-aware data access foundation.
Telegram integration abstraction and account/session lifecycle, only after approval of the integration path.
Destination management and remote catalogue discovery.
Backup/restore queue, persistence, error states, retry behavior and network policy.
Original-file handling and integrity evidence.
Local/remote item relationships, deletion semantics and migration/discovery proof.
Unit/integration testing and an evidence-based report.
Important: “Backend” means the app's internal data/services and Telegram integration unless the owner explicitly approves an FCG-operated server. Do not create a hosted backend simply because the phase is called Backend.
Phase 2 — Frontend
Purpose: build the complete, real and polished FCG gallery experience on top of approved backend contracts.
Expected scope includes:
New FCG visual/interface design, not a copy of Chitralaya.
Full Local Gallery experience and working interactions.
Separate authenticated Backup Gallery.
Photo viewer, zoom, video player, supported editing, selection, share, hide/unhide and delete.
Backup configuration, queue/status, cloud-only indicators and restore flows.
Permission, offline, empty, loading, failure and recovery states.
Accessibility, responsiveness and physical-device performance testing.
No screen or control should be declared complete while its advertised behavior is missing or simulated.
Phase 3 — Security
Purpose: perform the dedicated security implementation/hardening and verification across the whole application.
Expected scope includes:
Threat modelling and security architecture review.
Telegram credential/session protection.
Backup Gallery authentication and lock bypass testing.
Sensitive data/log/cache review.
Local data storage and file access review.
Network/API security and dependency review.
Permission and privacy review.
Abuse/misuse cases, destructive action and account lifecycle review.
Remediation and regression testing.
Security must still be built into Phases 1 and 2. Phase 3 is not permission to postpone basic security until the end.
Separate Final Check — after Phase 3
The final check is not a fourth numbered phase. It is a separate acceptance gate after Phases 1–3.
It must include:
Full end-to-end recheck against this approved PRD.
Comprehensive security review and closure/explicit acceptance of remaining findings.
Expert engineering workflow and architecture inspection.
Full build/test/CI verification.
Real physical-device testing across the agreed device matrix.
Local gallery, Telegram backup, remote browse, playback, restore, delete and offline acceptance.
Performance, memory, battery, storage and reliability results.
Final report describing how the app works, what was tested, evidence, known limitations and any unresolved risks.
Prompt and report discipline
The repository plan uses separate prompt files for each phase. The intended pattern is one planning prompt (P1.0, P2.0, P3.0) followed by implementation, continuation and completion prompts (.1, .2, .3). Each prompt must have a clear scope and acceptance criteria.
After each prompt, the responsible agent must create a detailed report in the matching phase report directory. Preserve historical prompt reports rather than deleting or overwriting evidence from earlier work. Maintain a current phase status summary separately. Never claim completion without links/evidence for code changes, tests, builds and known limitations.
Shared repository and agent rules
The GitHub repository is the permanent shared project workspace and source of truth.
OpenCode is the primary coding environment discussed by the owner; other approved agents/tools (including Codex or other coding agents selected by the owner) may also contribute.
Every agent must read the PRD and the applicable repository instructions before making changes.
Agents must not change the product idea, approved requirements or phase scope on their own.
Multi-agent work must use clear ownership and safe integration boundaries; agents must not blindly overwrite each other's work.
Destructive or high-risk actions, publishing, secrets, system configuration and irreversible data operations require explicit owner control as defined in the agent instructions.
GitHub Actions are intended to build/test the Android app and provide APK artifacts. Workflow failures must be investigated and corrected or reported with clear evidence; zero failures cannot be guaranteed in advance. Keep the delivery workflow free/zero-cost where practical; do not introduce a paid CI service, hosted backend, paid API, subscription or runtime service without explicit owner approval.
Do not commit signing keys, Telegram credentials, API secrets or other private values. Release signing must use an approved secure process.
19. Acceptance criteria and release gates
The product must not be considered complete merely because it compiles or displays screenshots. At minimum, the following acceptance groups must pass.
19.1 Local Gallery acceptance
A clean installation with media access discovers and displays the permitted existing media.
Full, partial and denied permission states are handled correctly.
New media and removed media are reflected correctly after relevant refresh/lifecycle events.
Local photo viewing and zoom work on the agreed supported formats.
Local video playback works on the agreed supported formats; black screen or non-functional playback is a failure.
Share, selection, supported editing, hide/unhide and local deletion perform real actions.
Local Gallery remains usable with Telegram disconnected and internet disabled.
Large-library scrolling and media loading meet agreed performance thresholds on reference devices.
19.2 Backup acceptance
Manual backup only uploads explicitly selected items.
Automatic backup only uploads items matching confirmed folders/categories and policy.
Wi-Fi-only rules never silently use mobile data.
Queue survives app restart and recoverable interruption.
Failed, pending, waiting and uploading items are never shown as confirmed backups.
Successful remote uploads have persisted identifiers sufficient to retrieve them again.
Original file data is preserved according to the validated API's capabilities.
File-size/API limit failures are explained, not silently degraded.
Duplicate prevention behaves correctly across rescans/reselection.
19.3 Backup Gallery and restore acceptance
Backup Gallery cannot be entered without the required local authentication.
Only confirmed remote backups are shown as backed up.
User can browse and open remote photos/videos within FCG.
Cloud-only items clearly show the need for internet when not cached.
Download/restore saves the original content to the approved device location.
Restored media appears in the Local Gallery where expected.
A fresh installation can rediscover remote content after connecting the same account, without relying on the old device's local database.
Remote deletion and external removal are reflected accurately.
19.4 Copy separation and data safety acceptance
Deleting local media does not delete its cloud backup.
Deleting cloud backup does not delete local media.
Hiding does not delete or upload an item.
Editing after backup creates a clearly represented local/remote difference.
Destructive actions clearly identify their target and scope.
19.5 Security/privacy acceptance
Backup Gallery lock is enforced across navigation, lifecycle, app switching and notification/deep-link entry points.
Credentials/session material are not found in logs, source control or unprotected local storage.
Permission handling follows Android's current behavior.
No unselected media is uploaded.
No undocumented FCG server receives user media.
Telegram API terms and branding/transparency requirements are reviewed and satisfied before release.
All critical/high security findings are fixed or explicitly accepted by the owner with documented risk; no severe issue may be hidden or marked complete without evidence.
19.6 Release evidence
A release candidate must have:
Successful build records and APK artifact details.
Test results and failures/resolutions.
Physical-device test matrix and results.
Performance observations against agreed targets.
Telegram integration compatibility and terms review.
Security findings, fixes and residual-risk report.
Known limitations and unsupported media/API cases.
A final explanation of the app's architecture and user-visible behavior.
20. Research sources and verification notes
These links support current platform constraints and reference-app investigation. They are not permanent guarantees; re-check official documentation during implementation and before releases.
Telegram
Telegram FAQ — current account file-sharing limits, Saved Messages, and original-photo sending as a file.
Telegram Premium FAQ — Premium-related file-size information.
Telegram API Terms of Service — third-party app requirements, privacy/security, API ID, disclosure and branding restrictions.
Obtaining a Telegram API ID — application API ID/hash creation process.
Telegram TDLib — official client library, supported languages and Java/JNI support.
TDLib Java API — Java interface and authorization-state details.
Telegram Bot API — official bot upload/download methods and current limits.
Telegram Bots FAQ — bot file upload/download constraints.
Telegram API: Files — user/client API upload and download documentation.
Android
Android 14 Selected Photos Access — partial image/video access and permission handling.
Android WorkManager API reference — persistent work and execution constraints.
Reference applications
Chitralaya CloudGallery — F-Droid — user-provided reference application listing.
Chitralaya CloudGallery source repository — source-code investigation target.
UnLim — Google Play — additional user-discussed product-pattern reference.
Research date and caution
Public documentation and listings were checked on 21 December 2026. The Telegram file limits currently described by the FAQ are 2 GB per file for ordinary accounts and 4 GB per file with Premium. The standard hosted Bot API currently documents up to 50 MB upload for general files and a 20 MB download limit through its standard file endpoint. These limits apply to particular Telegram products/API paths and may change. They must be validated against the exact integration method FCG chooses. They are not total storage quotas and do not establish an FCG storage guarantee.
21. Final product definition
FCG is a new Android gallery application with two distinct but connected libraries:
A complete local gallery for media on the phone, usable without Telegram and offline.
A separately authenticated in-app gallery for confirmed backups stored in the user's Telegram destination.
The user chooses what is backed up, where it is stored (among validated Telegram destinations), and under which network conditions. FCG must preserve original files, report backup states honestly, allow restoration from a new device, and keep local and cloud deletion separate. The product's full gallery interface will be newly designed. Chitralaya CloudGallery will be investigated as a complete source-code/backend reference, but no part of it is approved for automatic adoption. Telegram integration feasibility, file limits, destination support and terms compliance must be proven before the architecture is locked.
The product owner remains the final authority for every open decision and any change to this product scope.