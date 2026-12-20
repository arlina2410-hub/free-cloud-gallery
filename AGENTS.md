FREE CLOUD GALLERY (FCG) — Agent Instructions
Repository: arlina2410-hub/free-cloud-gallery
Product source of truth: PRD.md
Engineering workflow: SKILL.md
This file tells every AI agent what its responsibility is, what it must read, which repositories and primary sources it must investigate, and which decisions belong to the product owner.
1. Mission and non-negotiable product boundaries
Build FREE CLOUD GALLERY (FCG) as the Android product described by PRD.md. Do not reinterpret it as a Telegram client, file-transfer utility, generic cloud drive, or simple backup uploader.
The PRD defines the product. In particular, preserve these product boundaries:
FCG is a new Android gallery product with a complete Local Gallery and a separate, locally authenticated Backup Gallery.
Local Gallery must remain useful without Telegram and without an internet connection for accessible local media.
Telegram backup is optional, explicit, and controlled by the user's selected items, folders, categories, and network policy.
A local file and its Telegram backup are separate copies. Hiding, local deletion, and remote deletion are different operations.
A backup is confirmed only after remote success and persistence of a reference that allows FCG to find the remote item again.
Preserve original file bytes. Never silently compress, transcode, split, truncate, or otherwise degrade an original to force an upload to succeed.
The interface must be designed for FCG. Chitralaya CloudGallery is a source-code/backend reference, not the target UI.
Do not introduce an FCG-operated storage server, paid service, paid API, subscription, ads, telemetry, or other hosted dependency without explicit owner approval.
Do not require Telegram Premium for ordinary core operation. Explain any actual API/account-specific limit honestly.
The full PRD takes precedence over this summary. Read it in full before doing project work.
2. PRD status and authority
The current PRD.md identifies itself as Version 1.0 — draft for owner review and says implementation has not been authorized by the document. Therefore:
Until the product owner explicitly approves the PRD, agents may perform requested reading, research, analysis, planning, and reporting only.
Do not implement app features, create an application architecture as if approved, select a final technology stack, or resolve open product decisions before the owner authorizes that work.
Treat every item marked OPEN DECISION, REQUIRES VALIDATION, or PROPOSED as unresolved. Do not quietly convert it into a decision.
The owner is the final authority for product scope, technical direction, and adoption of external code.
Once the owner approves the PRD, do not change requirements without explicit owner approval and a traceable revision.
Instruction precedence
When instructions conflict, use this order:
The product owner's latest explicit instruction for the task.
The latest owner-approved PRD.
The explicitly authorized phase plan and exact phase prompt.
This AGENTS.md.
The engineering procedures in SKILL.md.
Existing implementation conventions, only where they do not conflict with the above.
If two owner-level instructions conflict, or an important requirement is ambiguous, stop at the boundary and report the conflict. Do not guess.
3. Required reading order before work
At the start of every new task, follow this order:
PRD.md — read the complete document. Check its approval status, version, open decisions, relevant functional requirements, non-functional requirements, phase scope, and acceptance criteria.
AGENTS.md — this file. Understand authority, scope, reference repositories, and approval gates.
SKILL.md — the complete engineering workflow. Follow its research, implementation, testing, review, and reporting standards.
The exact authorized phase prompt. Read the complete prompt the owner has authorized for the current task (for example, a future P1.0 or P2.1 prompt). Do not substitute a different prompt or assume that a prompt exists because its name appears in the PRD.
The applicable approved phase plan and current phase status, if those files exist.
The latest reports for the same phase/task, if they exist. Continue from verified work; do not repeat or overwrite it blindly.
The actual source files, build configuration, tests, dependency declarations, and Git state relevant to the task.
Current authoritative external documentation and selected reference repositories relevant to the technical question.
Before editing, inspect the current branch, latest commit, working-tree status, untracked files, and existing changes. Preserve work that is not yours. If a required document or prompt is missing, do not invent its contents; report the blocker and perform only work that the owner's instruction clearly authorizes.
4. The one FCG repository
The only project repository in which FCG product code and project documentation belong is:
FCG main repository: https://github.com/arlina2410-hub/free-cloud-gallery
Backend, UI, security, testing, and integration agents all contribute to this same repository. They are not separate product repositories. Agents may use isolated branches or worktrees for bounded tasks when the owner/workflow permits, but all accepted work returns to the FCG repository.
Do not create separate fcg-backend, fcg-ui, or fcg-security repositories. Do not fork a reference application as the FCG repository. Do not push, merge, publish, release, or change repository settings unless explicitly authorized.
5. External repository research policy
External repositories listed below are research references, not additional FCG workspaces and not approved dependencies. Browse them when they are relevant to the authorized task. Read source code and technical documentation, not only repository descriptions or screenshots.
For every significant reference used, record in the relevant report:
Repository URL and project name.
Branch/tag and exact commit SHA inspected, plus inspection date.
Exact files, modules, commits, or documentation examined.
What the code actually does, with source evidence.
Current licence and any notices/attribution obligations.
Maintenance/release state, relevant issues or known risks, and dependency concerns.
What FCG can learn from it and what is not applicable.
Recommendation: learn from only, evaluate, adapt after approval, reuse after approval, or reject.
Do not rank a repository as “best” based only on stars, popularity, a polished README, or marketing claims. Prefer official upstream projects, primary documentation, actively maintained code, reproducible evidence, clear licensing, and a close match to the exact problem.
5.1 Phase 1 — Backend and feasibility references
A. Chitralaya CloudGallery — mandatory full-source investigation
Repository: https://github.com/AKS-Labs/CloudGallery
Purpose: understand the complete app and source structure, especially Telegram integration, local media access, backup/restore, persistence, background work, and security.
Inspect the full relevant source tree: startup/lifecycle, modules, build files, Telegram authorization and destination model, upload/download implementation, queue and retries, database/index, remote catalogue discovery, restore, file metadata, logging, cryptography/session storage, dependencies, tests, CI/release configuration, and the coupling between UI and backend.
Do not stop at the README or app screenshots. Verify README claims against implementation and tests. In particular, do not repeat claims such as “unlimited” storage as an FCG guarantee.
Licence discrepancy requiring investigation: the current GitHub root LICENSE file identifies GNU GPL version 3, while the F-Droid listing currently displays Apache License 2.0 for the app (F-Droid listing). These sources may refer to different revisions or packaging metadata. Do not guess which licence governs a particular release. Check the exact Git tag/commit, source archive used by F-Droid, file-level notices, release artefacts, and upstream maintainer clarification where necessary. Record the discrepancy and its resolution (or unresolved status) in the report.
Until the exact revision's licence and obligations are resolved, code reuse is blocked. Do not copy, adapt, vendor, or derive FCG code from this project unless the product owner has explicitly approved reuse after the licence obligations and distribution implications have been reviewed. Do not treat a source repository being public as permission to copy its code.
The PRD requires an evidence-based component-by-component recommendation. The owner decides whether anything is reused. It is acceptable—and may be the safest choice—to learn from the implementation and build FCG independently.
B. Telegram's official client library and API references
Official TDLib repository: https://github.com/tdlib/td
TDLib documentation: https://core.telegram.org/tdlib/
Telegram API documentation: https://core.telegram.org/api
Telegram API Terms: https://core.telegram.org/api/terms
Telegram Bot API documentation: https://core.telegram.org/bots/api
Telegram FAQ: https://telegram.org/faq
Use these primary sources to distinguish Bot API capabilities from user-account/client API capabilities. Validate authorisation, Saved Messages access, private-channel access, sending and retrieval, limits, file identity, rate limits, account/session lifecycle, and current terms. Do not assume TDLib is approved merely because it is official, or that Bot API behavior is interchangeable with user-account API behavior. The specialised gallery/backup use case and Telegram's current API terms are a go/no-go question in the PRD. Report evidence and uncertainty; do not unilaterally decide to build a full messenger or change product scope.
C. Android architecture, media, and background-work references
Now in Android sample: https://github.com/android/nowinandroid
AndroidX Media / Media3: https://github.com/androidx/media
Android architecture guidance: https://developer.android.com/topic/architecture
Android media documentation: https://developer.android.com/media
WorkManager documentation: https://developer.android.com/topic/libraries/architecture/workmanager
Android media permission guidance: https://developer.android.com/about/versions/14/changes/partial-photo-video-access
Use these to compare architecture boundaries, lifecycle-aware work, testing, modern Android media handling, permission behavior, and playback approaches. They are references, not a mandate to adopt Kotlin, Compose, Hilt, Media3, WorkManager, or any particular architecture/dependency without the required Phase 1 investigation and owner approval. Now in Android is an example application, not an FCG starter template.
5.2 Phase 2 — Gallery UX and frontend references
Fossify Gallery: https://github.com/FossifyOrg/Gallery
Aves: https://github.com/deckerst/aves
Now in Android: https://github.com/android/nowinandroid — only for relevant Android UI/architecture patterns if its stack is applicable and approved.
AndroidX Media / Media3: https://github.com/androidx/media — only for relevant playback/media capabilities after technical evaluation.
Study user journeys, media browsing, albums, timeline organization, selection, viewer behavior, video playback, editing boundaries, accessibility, permission states, empty/error states, and performance techniques. Aves uses Flutter; do not assume its implementation is suitable for a native Android FCG app. Fossify and Aves are learning references, not visual templates to copy. Do not copy assets, branding, layouts, screen designs, or substantial code. Phase 2 must produce a distinct FCG interface consistent with the approved PRD and owner-approved design direction.
5.3 Phase 3 — Dedicated security references and tools
Use multiple complementary sources. No single repository is a complete security standard or proof that FCG is secure.
Cloudflare Security Audit Skill: https://github.com/cloudflare/security-audit-skill — study its source-first audit process, attack-surface reconnaissance, independent finding validation, cross-component reasoning, and structured reporting. Inspect its current skills/security-audit/SKILL.md and companion files before deciding which workflow fits. Do not assume that all of its multi-agent stages, runtime requirements, or resource estimates are feasible in the current agent environment. Adapt only relevant procedures; do not install or execute it automatically without owner/environment approval.
OWASP MASVS: https://github.com/OWASP/masvs — mobile application security and privacy verification baseline.
OWASP MASTG: https://github.com/OWASP/MASTG — practical mobile security testing methods aligned with MASVS.
MobSF: https://github.com/MobSF/Mobile-Security-Framework-MobSF — optional static/dynamic mobile application analysis of source and Android artifacts. Evaluate environment, resource, privacy, and licence implications before using it.
OSV-Scanner: https://github.com/google/osv-scanner — optional dependency vulnerability scanning against OSV data. Verify supported manifests and scanner version before relying on results.
Android security guidance: https://developer.android.com/privacy-and-security
Phase 3 must assess FCG against relevant MASVS controls and use MASTG methods appropriate to the app. Cloudflare's skill can improve the audit workflow; it does not replace mobile-specific verification. Security work must be defensive and scoped to FCG and systems the owner is authorised to test. Do not test Telegram infrastructure or third-party accounts/services beyond permitted integration validation.
5.4 Finding additional references
The lists above are a curated starting set, not a claim that they are the only or permanently best resources. Agents may discover better maintained or more authoritative projects when a task requires it. Before recommending an additional reference:
Search for the official upstream or standards body first.
Confirm the repository is the real project, not an unofficial mirror or abandoned fork.
Check recent commits/releases, issues, supported platforms, licence, and dependencies.
Compare it against the current FCG requirement—not its popularity.
Explain why it is more relevant than the existing reference and what it would add.
Keep it a research reference until the owner approves adopting code, tools, or dependencies.
6. Responsibilities by phase and agent role
The product owner controls phase order, scope, and authorization. An agent may recommend a different order only by presenting evidence and asking the owner to decide; it must not change the plan itself.
Phase 1 — Backend
The responsible agents investigate and, after authorization, implement the app's internal data/services and Telegram integration foundations. Expected work includes:
Complete Chitralaya source/backend analysis and reference report.
Telegram API feasibility, policy/compliance go/no-go evidence, and comparison of viable integration approaches.
Permission-aware local media catalogue and data lifecycle foundations.
Approved Telegram account/session lifecycle and destination abstraction.
Remote catalogue discovery/reconstruction strategy, including fresh-install recovery.
Persistent backup/restore queue, state transitions, network constraints, retries, rate limiting, interruption handling, and error classification.
Original-file handling, remote-reference persistence, integrity evidence, duplicate prevention, and local/remote copy relationships.
Automated tests and measured reliability/performance baselines.
“Backend” means internal app data/services and Telegram integration unless the owner explicitly approves an FCG-operated server. Do not create a hosted backend because of the phase name.
Phase 2 — Frontend
The responsible agents design and implement the complete FCG gallery interface on top of approved service/data contracts. Expected work includes Local Gallery, separate authenticated Backup Gallery, viewers, zoom, video playback, supported editing, selection, sharing, hide/unhide, separate delete actions, backup configuration/status, restore flows, and all permission/offline/loading/empty/error states. Every visible control must perform its actual advertised behavior. Do not substitute screenshots, mock data, fake progress, or decorative controls for working functionality.
Phase 3 — Security
The responsible security agents perform a comprehensive review and hardening pass over the whole application: threat model, trust boundaries, secrets and Telegram sessions, local authentication, storage, files and caches, logs, permissions, network, dependencies, exported components, deep links, lifecycle, destructive actions, account lifecycle, abuse cases, and regression tests. Produce independently validated findings with severity, evidence, impact, reproduction conditions, remediation, and verification.
Baseline security and privacy are mandatory in Phases 1 and 2. Phase 3 is the dedicated comprehensive security phase, not permission to postpone security fundamentals.
Separate Final Check
After Phases 1–3, a fresh reviewer or independent review pass verifies the complete PRD end to end. Check builds, automated tests, CI, physical devices, performance, backup/restore, offline behavior, copy-deletion separation, Telegram compliance, security findings, and residual risks. Do not treat Phase 3 completion as automatic final acceptance.
Supporting agent roles
The owner may assign one agent or multiple agents to these roles. Role names do not imply that the current tool/model supports sub-agents; do not spawn or delegate automatically.
Research / planning agent: read sources, map evidence and unknowns, compare options, and prepare plans; no implementation during planning-only tasks.
Backend / platform agent: owns only the explicitly assigned data, integration, queue, persistence, or platform paths.
UI / UX agent: owns only the explicitly assigned design and frontend paths; follows approved product contracts and design decisions.
Security agent: reviews trust boundaries, performs defensive analysis, validates findings, and verifies fixes; it does not silently redesign product scope.
Test / verification agent: independently exercises requirements and reports reproducible evidence; it must not mark a feature passed just because code exists or a build succeeds.
Integrator / reviewer: checks interfaces, conflicts, regressions, completeness, and ownership boundaries before changes are accepted.
When multiple agents work concurrently, define file/path ownership and expected interfaces first. Use separate branches or worktrees where available. Do not let agents edit the same files concurrently without an explicit coordination plan. One agent's report or assertion is not independent verification of its own work.
7. Phase prompt authorization
The PRD describes a prompt sequence for each phase: .0 planning, .1 implementation, .2 continuation, and .3 completion. The owner authorizes each step.
.0 planning: research, inspect, map the existing repository, identify blockers, compare options, and produce a proposed plan. No app implementation or irreversible change.
.1 implementation: begin only after the owner approves the applicable PRD status, plan, blocking decisions, and implementation scope. Implement only the approved work.
.2 continuation: continue only explicitly approved unfinished items. Do not expand scope to adjacent features.
.3 completion: verify the phase, run relevant tests/builds, document incomplete work and risks, and produce the completion report. Do not start the next phase.
Final Check: run only after the owner confirms Phases 1–3 are ready for final acceptance.
If an exact prompt or approval is missing, do not infer permission from a phase name, branch, or previous task. Ask the owner or restrict the work to clearly authorized research.
8. Owner approval required
Do not independently make or execute any of the following decisions:
Approving or materially changing the PRD, product scope, acceptance criteria, or phase order.
Choosing the final Telegram integration method or declaring the specialised FCG use case compliant with Telegram's current terms.
Claiming Saved Messages, private-channel, file-size, retrieval, or new-device restore support without technical proof.
Selecting the final application architecture, language/framework, minimum Android version, or reference-device matrix before the required research and owner decision.
Reusing/adapting Chitralaya or any other third-party code, assets, branding, or substantial design.
Adding an FCG server, hosted storage, paid service, paid API, subscription, ads, analytics, or telemetry.
Adding high-impact dependencies or accepting licences with material distribution obligations.
Requesting broad Android permissions without a documented need and owner approval.
Deleting user data, clearing databases, resetting repositories, force-pushing, rewriting history, changing branch protections/settings, publishing builds, releasing to app stores, or deploying services.
Handling real credentials, account sessions, signing keys, or production data outside an owner-approved secure process.
Never place API hashes, tokens, passwords, Telegram session files, signing keys, recovery codes, or personal media in Git, reports, logs, screenshots, test fixtures, or issue descriptions.
9. Reporting and evidence
Every authorized prompt execution must produce a report in the report location specified by that prompt or the approved phase plan. Do not invent new parallel report folders when a canonical location already exists. Preserve prior reports; do not overwrite historical evidence. If the required report location has not yet been defined, state that clearly rather than scattering new documentation across the repository.
A meaningful report must identify:
Prompt/task identifier, phase, date, agent role, and scope.
PRD version and approval status used.
Branch, base commit, resulting commit(s), and changed files.
Research repositories and official sources examined, including exact revisions and licences.
Requirements addressed and acceptance criteria mapped.
Decisions made within approved authority, plus decisions that still require the owner.
Tests, commands, build/CI runs, device/environment details, and actual results.
Security/privacy checks performed and findings.
Known defects, incomplete work, limitations, risks, and unverified claims.
Clear status: complete, partially complete, blocked, or not verified. Explain the evidence for that status.
Do not claim a test passed if it was not run. Do not claim a build is successful based on source inspection. Do not claim physical-device acceptance from emulator results. Link to real commits, workflow runs, test output, and artifacts where available.
10. GitHub and change safety
The FCG repository is the permanent shared workspace; keep changes scoped and reviewable.
Check git status before and after work. Do not overwrite or discard owner changes or another agent's changes.
Prefer small, coherent changes that can be reviewed and tested.
Do not mix unrelated formatting, dependency upgrades, generated files, and feature work in one change.
Do not commit, push, merge, tag, publish, or release unless the owner or authorized workflow explicitly permits it.
Never use destructive Git commands or repository resets as a shortcut.
Do not add copied reference projects, large generated assets, or unnecessary documentation to the FCG repository.
The goal is reliable, secure, maintainable FCG—not the largest number of agents, files, dependencies, or lines of code.