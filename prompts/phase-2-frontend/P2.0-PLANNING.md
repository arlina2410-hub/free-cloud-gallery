FCG Phase 2 — Complete Gallery Frontend
Project: FREE CLOUD GALLERY (FCG)
Repository: https://github.com/arlina2410-hub/free-cloud-gallery
Controlling product document: PRD.md
Agent responsibilities and reference repositories: AGENTS.md
Engineering workflow: SKILL.md
Phase: 2 of 3
Purpose: Design and implement the complete, real FCG gallery interface on top of the approved Phase 1 foundations.
1. Purpose and product outcome
Phase 2 delivers the complete FCG user-facing Android gallery. It must feel and function as a genuine everyday gallery, not as a backup dashboard, a Telegram message browser, a demo, a collection of static screens, or a reskin of Chitralaya CloudGallery.
The finished Phase 2 interface must provide two clearly separated experiences:
Local Gallery: a useful, responsive gallery of media accessible on the device. It must work without Telegram login and without internet access.
Backup Gallery: a separately protected in-app library containing only remote items whose backup is confirmed by the Phase 1 data/services layer. It must support browsing, opening, playback, downloading, restoring, sharing and explicit remote deletion through FCG.
Phase 2 consumes Phase 1's approved domain, media, authentication, queue, archive and restore contracts. It must not independently reimplement the Telegram backend or create a competing source of truth.
2. Mandatory Phase 1 handoff gate
Before Phase 2 implementation begins, the product owner must have accepted the Phase 1 completion evidence and explicitly authorized Phase 2.
The Phase 2 team must inspect the actual current repository/worktree and verify:
The Phase 1 completion report exists and records an owner-accepted COMPLETE result, or the owner has explicitly approved documented exclusions and a bounded Phase 2 handoff.
The real Android application source, build configuration, dependencies, tests and approved architecture are present in the current worktree/branch.
Phase 1's UI-facing contracts are implemented and documented, including media catalogue and permission states, local/remote item relationships, backup state, authentication, destination, queue, restore, deletion and error behavior where applicable.
The actual code and tests support the claims made by the Phase 1 reports.
The PRD and relevant Phase 1 decisions are owner-approved and not silently changed.
At the time this Phase 2 document was prepared (21 December 2026), the inspected GitHub main branch at commit 563fde6f0a18ad6290d354edd6612d34830c163a contained project documentation and Phase 1 prompts but no Android application source tree or Phase 1 execution reports; the root README still described the project as being at P1.0. This is an authoring-time observation, not an assertion about a later local checkout. Re-inspect the real checkout when P2.0 runs. If the handoff evidence is still absent, P2.0 must report that the handoff is unverified and P2.1 must remain blocked. Do not fabricate a backend, invent service contracts, or silently restart Phase 1.
3. Scope
Included in Phase 2
Design and UX specification
Define navigation, screen hierarchy, information architecture, visual system, typography, color, spacing, components, gestures, transitions and adaptive behavior.
Produce screen-by-screen behavior and state specifications within the P2.0 planning report.
Present visual direction recommendations and obtain owner approval before implementation.
Design a distinctive FCG interface. Reference apps are research material, not templates.
Onboarding and media permissions
Explain FCG as a local-first gallery with optional Telegram backup.
Support full, partial, denied, revoked and changed media access as the actual Android platform and Phase 1 data layer report them.
Let users continue with Local Gallery when Telegram setup is skipped.
Request permissions contextually; do not request broad permissions just to simplify the UI.
Local Gallery
Browse accessible photos and videos in a useful date-oriented main view.
Browse albums/folders and media categories.
Provide appropriate sorting, filtering and supported search behavior.
Load content incrementally and show truthful loading, empty, partial-access, inaccessible and unsupported states.
Make selection and supported everyday actions work.
Local media viewer and actions
Full in-app photo viewer with zoom and navigation between adjacent items.
In-app video playback with functional play/pause, seek and time/progress controls.
Correct orientation, lifecycle, buffering, missing-file and unsupported-format behavior.
Sharing through Android's supported share mechanism.
Hide/unhide without deleting the local or remote copy.
Local deletion without deleting the remote backup.
Photo editing only to the exact owner-approved toolset and save/original-preservation behavior. Editing scope remains an explicit decision until approved.
Backup Gallery
Require the approved Android device-credential/biometric authentication before entry.
Keep authentication enforced across navigation, app lifecycle and applicable entry points.
Display only confirmed remote backups supplied by Phase 1 contracts.
Distinguish remote-only, locally cached/downloaded, local-and-cloud, unavailable and stale states.
Browse by date and type; include a separate way to find general backed-up files.
Provide supported metadata, search and filter behavior.
Open photos and play videos inside FCG.
Backup configuration and status
Present Telegram connection/session state and supported destination choices from the approved Phase 1 capabilities.
Support the approved manual, automatic and hybrid backup configuration.
Present approved folder/category selection and Wi-Fi/mobile-data policy.
Explain what will be included before a broad automatic rule is enabled.
Show truthful queue states, progress where actually available, pause/resume and retry actions supported by the backend.
Show actionable errors for disconnection, expired session, missing destination, unsupported/oversized files, unavailable network, permission loss and rate limiting.
Download and restore
Download a single remote item and restore selected multiple items using Phase 1 contracts.
Show real progress/status and handle cancellation, interruption, low storage and failure.
Use the owner-approved gallery-visible restore location.
Avoid duplicate local files on repeated restore unless the user explicitly chooses another copy.
Settings, accessibility and UI quality
Present only approved working settings and capabilities.
Provide useful empty, loading, offline, error, recovery, unsupported and confirmation states.
Support screen readers, meaningful labels, text scaling, adequate touch targets and non-colour-only status communication.
Meet owner-approved performance targets on the approved physical-device matrix.
Excluded
Rewriting Phase 1 backend/data/Telegram services as a shortcut to make the UI easier.
Choosing a new application stack, navigation framework, database, media library or dependency without owner approval.
Changing Telegram API method, account/destination model, archive format or backup semantics.
Reworking product scope or changing PRD requirements.
Full Phase 3 security audit and comprehensive security hardening (baseline security/privacy remains mandatory in Phase 2).
Copying a reference application's UI, brand, icons, illustrations, assets, source code or substantial design.
Fake progress, fabricated backup success, placeholder/no-op controls, production screens driven by sample data, or unsupported capability claims.
FCG-operated storage, a hosted backend, paid service/API, subscription, ads, analytics or telemetry without explicit owner approval.
4. Reference research
Use the curated references already listed in AGENTS.md, verifying the current default branch, exact commit, maintenance state, code paths and licence at execution time:
Fossify Gallery: https://github.com/FossifyOrg/Gallery — native Android gallery implementation; study media browsing, albums, permissions, actions, editing boundaries and performance. The GitHub page showed GPL-3.0 when this document was prepared. Treat this as a source-code learning reference; do not copy code/assets without exact licence review and explicit owner approval.
Aves: https://github.com/deckerst/aves — gallery and metadata-explorer behavior; its repository describes a Flutter implementation and showed BSD-3-Clause when this document was prepared. Use it for interaction and information-architecture research where useful; do not assume its implementation fits FCG's approved stack.
Now in Android: https://github.com/android/nowinandroid — native Kotlin/Jetpack Compose reference for UI state, reactive data flow, screen architecture, testing and accessibility patterns if compatible with the Phase 1-approved stack. It is not a gallery starter or a mandate to use Compose.
AndroidX Media / Media3: https://github.com/androidx/media — focused reference for media playback and related Android media capabilities. Evaluate actual fit and version compatibility; do not add it solely because a reference uses it.
Android official documentation:
Media permissions and selected photo/video access: https://developer.android.com/about/versions/14/changes/partial-photo-video-access
Photo Picker and permission minimization: https://developer.android.com/privacy-and-security/minimize-permission-requests
Media3 playback: https://developer.android.com/media/implement/playback-app
Compose UI testing (only if Compose is the approved UI stack): https://developer.android.com/develop/ui/compose/testing
Compose accessibility and semantics (only if Compose is the approved UI stack): https://developer.android.com/develop/ui/compose/accessibility
Android architecture/UI layer: https://developer.android.com/topic/architecture/ui-layer
These starting points are not guaranteed to be the best or only sources forever. P2.0 may recommend additional better-maintained or more authoritative references when there is a demonstrated need. It must explain why each is relevant and record exact revisions, paths and licence information. No reference is an approved FCG dependency.
5. Required execution sequence
Prompt
Mode
Main result
May modify app code?
P2.0-PLANNING.md
Research, handoff verification, UX/design planning
P2.0 planning report, backend-contract map, screen/state inventory, design recommendation, decision register and approved implementation backlog proposal
No
P2.1-IMPLEMENTATION.md
Approved implementation
First complete frontend implementation increment, tests and implementation report
Yes, only within approved scope
P2.2-CONTINUATION.md
Approved continuation
Remaining approved UI/frontend backlog, tests and continuation report
Yes, only for approved unfinished work
P2.3-COMPLETION.md
Verification and closure
PRD traceability, UI/functional/performance/device verification and completion report
No new feature scope
The owner authorizes each prompt separately. Completing a prompt does not authorize the next one.
6. Mandatory gates before P2.1
P2.1 must not begin unless all applicable items are explicitly satisfied:
The product owner has approved the current PRD revision. If it still says draft for owner review, planning/research may continue but implementation remains blocked.
Phase 1 has an owner-accepted completion/handoff result, supported by the real source tree, tests, build evidence, stable UI-facing contracts and a P1.3 completion report (or the owner has explicitly accepted a precise documented exception).
P2.0 planning report has been reviewed and accepted by the owner.
The owner has approved the visual direction, information architecture, navigation, important interaction patterns and screen scope.
UI-related decisions required for the chosen implementation are explicitly resolved or explicitly excluded with owner approval. This includes editing scope (OD-08), Backup Gallery re-authentication policy (OD-13), optional Local Gallery lock (OD-15), cloud archive organization (OD-16) and cache/offline-download policy (OD-17), where applicable.
The owner has approved the exact P2.1 backlog and explicitly authorized P2.1.
Phase 1 contracts exist for every integration the first P2.1 increment depends on. Missing contracts must be reported, not invented.
7. Core engineering and UX invariants
The PRD is the product source of truth. The owner controls scope and open decisions.
Local Gallery is independent of Telegram and remains useful offline.
A local item displayed in the Local Gallery is not implicitly selected for backup.
Backup Gallery shows only confirmed remote backups; queued, uploading, failed or unverified items never appear as safely backed up.
A confirmed backup must come from the Phase 1 source of truth and its persisted retrievable remote reference.
Local delete, remote delete, hide/unhide and any future combined delete are separate operations with explicit scopes.
Remote-only media requires network retrieval unless an original is already cached/downloaded.
Original media is not silently modified by viewer/editing/restore/backup actions.
Every visible control performs its stated action. No fake progress or no-op button is acceptable in a feature reported complete.
UI state must reflect backend/domain state. Do not build a second queue, backup catalogue or authentication source of truth in the presentation layer.
Use the Phase 1-approved architecture and dependency set. Any required contract change must be proposed to the owner and handled through an approved Phase 1 boundary change—not silently patched in UI code.
Baseline security, privacy, permission minimization and safe diagnostics apply throughout Phase 2.
8. Reporting
Create one separate report for every authorized prompt execution. Preserve historical reports and do not overwrite them:
reports/phase-2-frontend/P2.0-PLANNING-REPORT.md
reports/phase-2-frontend/P2.1-IMPLEMENTATION-REPORT.md
reports/phase-2-frontend/P2.2-CONTINUATION-REPORT.md
reports/phase-2-frontend/P2.3-COMPLETION-REPORT.md
Reports must follow AGENTS.md and SKILL.md. Include actual source evidence, phase authorization, PRD traceability, branch/commit, changed files, reference repositories and exact revisions/licences, tests and commands actually run, builds/CI, physical-device evidence, defects, decisions, risks and unverified areas. Never fabricate a test, build, visual inspection, benchmark, commit or device result.
9. Phase 2 exit criteria
Phase 2 may be recommended as complete only when:
All owner-approved Phase 2 screens and user journeys have real working behavior.
Local Gallery operates independently of Telegram and handles full/partial/denied/revoked media permission states correctly.
Photo viewer, zoom, navigation, supported editing, sharing, hiding/unhiding and local deletion work for the approved format/scope.
Video playback works on the approved supported formats and devices; black screen, silent failure, stuck loading or unusable controls fail acceptance.
Backup Gallery authentication is enforced and only confirmed remote backups are shown.
Cloud-only, cached/downloaded, local-and-cloud and unavailable states are truthful.
Approved backup configuration, queue/status, download and restore flows work through Phase 1 contracts.
Local and remote deletion remain independent; hide is non-destructive.
Permission, offline, loading, empty, error, recovery and destructive-confirmation states are complete.
Accessibility and approved performance targets are verified with evidence.
Automated UI/integration/instrumentation tests, build/CI checks and required physical-device checks have actual recorded results.
No critical Phase 2 regression or unresolved high-severity blocker is hidden.
P2.3 completion report contains PRD traceability, limitations, unverified items and an owner recommendation.
Phase 2 completion does not mean Phase 3 security or the separate Final Check is complete. After P2.3, stop and wait for the owner's explicit decision and authorization for Phase 3.