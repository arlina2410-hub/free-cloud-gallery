FCG Phase 1 — Backend and Technical Foundations
Project: FREE CLOUD GALLERY (FCG)
Repository: https://github.com/arlina2410-hub/free-cloud-gallery
Controlling product document: PRD.md
Agent rules: AGENTS.md
Engineering workflow: SKILL.md
Phase: 1 of 3
Status: Planned; execution is controlled by the product owner.
1. Purpose
Phase 1 establishes and verifies the backend and internal technical foundations required by FCG. It must answer the difficult feasibility questions before the project commits to an architecture, and then implement only the architecture and scope that the product owner has approved.
For FCG, “backend” means the application's internal data, domain, persistence, media-access, Telegram-integration, backup/restore, catalogue, and background-work foundations. It does not mean creating an FCG-operated cloud server. No FCG-hosted storage service or other hosted dependency may be introduced without explicit owner approval.
Phase 1 must produce a reliable foundation that Phase 2 can use through clear, tested contracts. It does not build the finished gallery interface.
2. Phase 1 outcome
At the end of Phase 1, the project should have:
An evidence-based understanding of Chitralaya CloudGallery's complete source code and the parts, if any, worth learning from or considering for reuse.
A documented Telegram technical-feasibility and API-terms/compliance assessment, including a clear go/no-go recommendation and owner decision.
An owner-approved technical architecture and technology/dependency selection, with unresolved assumptions clearly identified.
Tested local media catalogue and permission-aware data-access foundations, to the extent approved for Phase 1.
An approved Telegram integration boundary and, only if permitted and approved, its account/session and destination foundations.
A robust data model for local items, remote backup records, their relationships, queue work, destinations, and recoverable status.
A persistent backup/restore orchestration foundation with honest state transitions, retry/error policy, network constraints, duplicate prevention, and process-recovery behavior.
A proven remote archive discovery/reconstruction strategy that does not depend only on the old phone's local database.
Original-file handling and documented integrity guarantees, including limits imposed by the chosen API path.
Automated tests, baseline security controls, build/CI evidence, and an evidence-backed Phase 1 completion report.
A feature is not complete simply because a class, interface, screen stub, or placeholder exists. It must meet its approved acceptance criteria and have test evidence.
3. Phase boundary
Included
Full source and architecture investigation of Chitralaya CloudGallery.
Telegram Bot API versus user-account/client API feasibility analysis.
Telegram API terms and specialised-app compliance go/no-go assessment.
Architecture and dependency selection research, then owner approval.
Local media access/catalogue foundation and Android permission behavior needed by the data layer.
Domain models and persistence for local media, remote backups, destinations, queue state, and relationships.
Telegram session/account and destination foundations, only when the integration path is approved and permitted.
Upload/download/restore orchestration, remote reference persistence, archive discovery, and recovery.
Network policy, background scheduling, interruption/retry/rate-limit handling.
Original-file and metadata handling, integrity evidence, duplicate prevention, and independent local/cloud copy semantics.
Baseline privacy/security controls from the first implementation.
Unit, integration, build, and appropriate device tests.
Technical documentation and reports needed to hand stable backend contracts to Phase 2.
Excluded
The complete Local Gallery UI or Backup Gallery UI.
A finished visual design system, navigation, screens, animations, or visual polish. These belong to Phase 2.
Copying or lightly reskinning Chitralaya's interface.
A replacement Telegram messenger or unrelated messaging/social functionality.
An FCG-operated server, private cloud, hosted database, cloud storage, paid API, paid service, or mandatory paid account tier without owner approval.
Full Phase 3 security audit and comprehensive hardening. Baseline security remains mandatory in Phase 1; the dedicated audit is Phase 3.
Unapproved product-scope changes or resolution of product-owner decisions by an agent.
A small developer-facing diagnostic or test harness is not a substitute for the Phase 2 interface and may be added only if it is genuinely needed and approved in the Phase 1 plan.
4. Required execution sequence
Phase 1 uses four separately authorized prompts. The owner chooses when to run each one.
Prompt
Mode
Main result
May modify application code?
P1.0-PLANNING.md
Research and planning only
Feasibility, source-code investigation, architecture proposal, decision register, implementation plan, planning report
No
P1.1-IMPLEMENTATION.md
Approved implementation
First approved backend implementation increment, tests, implementation report
Yes, only after all gates pass
P1.2-CONTINUATION.md
Approved continuation
Remaining approved Phase 1 backlog, tests, continuation report
Yes, only for already-approved unfinished work
P1.3-COMPLETION.md
Verification and closure
Phase 1 acceptance audit, evidence, limitations, completion report
No new feature scope
Mandatory gate before P1.1
P1.1 must not begin until all of the following are explicitly true:
The product owner has reviewed and approved the PRD. The current PRD labels itself draft for owner review; P1.0 must not treat it as approved.
The product owner has reviewed and approved the P1.0 planning report and Phase 1 implementation plan.
The product owner has decided the blocking Telegram/API feasibility and compliance questions, or has explicitly approved a bounded plan that excludes the blocked integration while evidence is escalated.
The product owner has approved the proposed architecture, technology stack, dependencies, and implementation boundaries.
The product owner has explicitly authorized P1.1.
An agent may recommend a course of action, but it cannot approve the PRD, approve its own plan, make the owner's product decisions, or interpret silence as approval.
5. Mandatory technical workstreams
5.1 Chitralaya full-source investigation
Reference: https://github.com/AKS-Labs/CloudGallery
Study the full repository rather than relying on its README, screenshots, release description, or promotional claims. Map the modules, startup/lifecycle, local media access, Telegram setup, upload and download paths, destination handling, persistence, queue/background work, retry behavior, archive discovery, restore, file metadata, security/session storage, logging, dependencies, tests, CI, release process, and UI/backend coupling.
Verify claims against source code and tests. Record the exact branch/tag and commit SHA inspected, exact files inspected, and what was not inspected.
Important licence warning: the currently observed GitHub root LICENSE says GPL-3.0, while the F-Droid listing has displayed Apache-2.0 metadata. This discrepancy must be investigated against the exact F-Droid source archive, tag/commit, build metadata, file-level notices, and upstream clarification. Until the applicable licence and obligations are established, no Chitralaya code may be copied, adapted, vendored, or incorporated. Public visibility is not permission to reuse code. The owner decides whether to reuse anything after legal/licence implications are presented.
5.2 Telegram feasibility and compliance
Primary references:
Telegram API Terms: https://core.telegram.org/api/terms
Telegram API: https://core.telegram.org/api
TDLib documentation: https://core.telegram.org/tdlib/
TDLib source: https://github.com/tdlib/td
Telegram Bot API: https://core.telegram.org/bots/api
Telegram Bots FAQ: https://core.telegram.org/bots/faq
Telegram FAQ: https://telegram.org/faq
Bot API and user-account/client API are not interchangeable. The assessment must prove the exact capabilities required by the PRD: authorization, Saved Messages, user-controlled private channels, sending, enumeration, stable remote references, download, deletion, archive reconstruction after reinstall, limits, rate limiting, session lifecycle, and background operation.
Telegram's current API terms must be examined particularly carefully. They include requirements for third-party client applications, including basic Telegram functionality and transparency rules. FCG's specialised gallery/backup purpose creates a material policy question. Do not assume that use of TDLib makes the app compliant, and do not work around a possible policy restriction by silently expanding FCG into a full messenger. If the official terms and available guidance do not resolve the question, mark it unresolved / release-blocking and recommend obtaining authoritative clarification before implementation of the affected integration.
The report must distinguish:
Technically possible.
Supported by the documented API.
Allowed under current terms/policies (based on evidence; uncertainty disclosed).
Tested in a controlled environment.
Approved by the product owner.
These are separate statuses. Never collapse them into a single “works” claim.
5.3 Android and local media foundations
Primary references:
Android architecture: https://developer.android.com/topic/architecture
Android media: https://developer.android.com/media
Android Media3: https://developer.android.com/media/media3
Android 14+ partial media access: https://developer.android.com/about/versions/14/changes/partial-photo-video-access
WorkManager: https://developer.android.com/topic/libraries/architecture/workmanager
Now in Android sample: https://github.com/android/nowinandroid
AndroidX Media / Media3 source: https://github.com/androidx/media
Evaluate the current Android permission model, including full, partial, denied, revoked, and changed media access. Evaluate media discovery, incremental indexing, metadata, stable identifiers, inaccessible files, and URI lifetime. Research background execution and scheduling constraints instead of promising exact upload times.
The Phase 1 planning report must recommend (not silently decide) the minimum Android version, target SDK policy, supported ABIs, reference device matrix, and numeric performance/reliability targets. The owner approves these before they become project commitments.
5.4 Data, archive, and queue foundations
The plan and implementation must represent at least:
Local media item and its access/permission status.
Remote backup record and stable destination/message/file references.
Local-to-remote relationship and changed/edited state.
Backup destination identity and availability.
Backup/restore queue item, provenance (manual or automatic rule), progress, retries, constraints, and last error category.
Truthful lifecycle states, including not selected, queued, waiting, preparing, uploading, verifying, confirmed, failed, paused/cancelled, remote unavailable, and local source missing.
A fresh-install archive reconstruction/reconciliation mechanism.
Do not label a file backed up until remote success is confirmed and the retrievable remote reference has been durably persisted. Do not claim byte-resumable uploads unless the chosen API actually supports that behavior. Use error-aware retries and obey service rate limits.
5.5 Original-file integrity
The selected design must preserve original file bytes and meaningful filename/type metadata to the extent the chosen API permits. It must not silently resize, recompress, transcode, strip metadata, split, truncate, or otherwise alter originals. Oversized or unsupported items remain visibly unbacked-up with an actionable explanation. Define the integrity guarantee that is actually available; use size and a content hash or equivalent verification where technically supported.
5.6 Privacy and baseline security
Security applies from the first line of Phase 1 implementation. Identify assets, actors, trust boundaries, entry points, sensitive state, and abuse cases. Protect Telegram session material and any API credentials. Do not log secrets, authentication codes, session values, file contents, or unnecessary personal metadata. Do not commit secrets. Do not add analytics, telemetry, ads, or hosted diagnostics without approval. Do not make unsupported encryption claims.
Use the relevant guidance from SKILL.md and the references in AGENTS.md. Phase 1 performs baseline design and implementation controls; it does not replace the comprehensive Phase 3 security audit.
6. Phase 1 exit criteria
Phase 1 may be marked complete only when all applicable, owner-approved criteria are met and evidence is recorded:
Chitralaya investigation is complete enough to explain the complete architecture and backend data flows, with explicit uninspected areas and a licence/reuse recommendation.
Telegram API capability and policy/compliance review is complete, with each critical capability evidenced and all go/no-go questions resolved by the owner or explicitly recorded as blocking exclusions.
The architecture, technology choices, dependencies, data boundaries, and implementation contracts are approved and documented.
Local media/data foundations satisfy the approved Phase 1 requirements and have repeatable tests.
Telegram integration foundations and operations are implemented only if the path was permitted and owner-approved.
Queue persistence, truthful state transitions, interruption recovery, error handling, network constraints, and retry/rate-limit behavior pass the approved tests.
Remote catalogue reconstruction and new-install recovery are demonstrated or the requirement is explicitly blocked with owner acceptance; it must not be claimed as supported without proof.
Original-file integrity behavior and actual file limits are verified for the selected path; no silent degradation exists.
Local and remote copy relationships and deletion semantics are represented safely in the backend contracts.
Baseline security/privacy review and relevant automated tests are complete; no critical/high issue is hidden or waved away.
Relevant unit/integration/build/CI tests pass, and unrun tests are clearly marked.
The approved deliverables for Phase 1 are documented, and a detailed completion report contains traceable evidence, limitations, and owner decisions.
Phase 2 frontend work has not been started under this phase.
A Phase 1 result may be blocked even after substantial work if Telegram policy or another critical feasibility issue prevents the product from safely delivering the PRD. Do not lower the acceptance bar to force a green status.
7. Required reports
Create one new report for each prompt execution. Never overwrite a previous report. Use the single reusable template in reports/phase-1-backend/PHASE-1-REPORT-TEMPLATE.md and save a copy using these names:
reports/phase-1-backend/P1.0-PLANNING-REPORT.md
reports/phase-1-backend/P1.1-IMPLEMENTATION-REPORT.md
reports/phase-1-backend/P1.2-CONTINUATION-REPORT.md
reports/phase-1-backend/P1.3-COMPLETION-REPORT.md
The P1.0 planning report is required before P1.1 can be authorized. Reports must separate inspected evidence from assumptions, recommendations, owner decisions, implementation, tests actually run, and unverified areas.
8. Owner control and stop conditions
Stop the affected work and report to the owner when:
Telegram's terms or technical capabilities appear incompatible with a core PRD requirement.
A required destination or fresh-install archive reconstruction cannot be proven.
Chitralaya licence provenance remains unresolved and someone proposes code reuse.
A proposed solution requires an FCG server, paid service, Premium prerequisite, new data-sharing behavior, broad Android permission, or scope change not approved by the owner.
A technology/dependency choice materially changes the product's supported devices, distribution, privacy, cost, or maintainability.
An operation risks deleting user data, changing account state, exposing credentials, altering Git history, or publishing/releasing the product.
Do not solve a stop condition by hiding it, weakening a MUST requirement, changing the PRD, or silently choosing an alternative product direction.
Phase 1 principle: establish what is permitted and technically reliable first; implement only what the owner approves; prove the result with tests and evidence; hand Phase 2 a stable backend, not a premature UI.
