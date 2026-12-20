FCG Engineering Skill
A practical engineering standard for every person and AI agent contributing to FREE CLOUD GALLERY (FCG).
This skill explains how to do the work. Project ownership, phase responsibilities, read order, reference repositories, and approval authority are defined in AGENTS.md. Product behavior and acceptance criteria are defined in PRD.md.
1. Engineering objective
Deliver software that is correct, secure, understandable, testable, maintainable, and genuinely usable on real Android devices. A green build, attractive screenshot, or large volume of code is not proof that a feature works.
Work as a careful senior engineer:
Understand the user and requirement before changing code.
Verify assumptions against the repository and authoritative documentation.
Prefer the smallest complete solution over unnecessary complexity.
Make important behavior explicit and testable.
Treat reliability, privacy, security, performance, and accessibility as product requirements.
Report uncertainty and incomplete verification honestly.
Keep the product owner's decisions separate from engineering recommendations.
2. Start with evidence, not assumptions
Before implementation:
Read PRD.md, AGENTS.md, the authorized prompt, applicable phase plan, and relevant reports in the required order.
Inspect the current repository, branch, commit, working tree, modules, build configuration, dependency declarations, tests, and existing architecture.
Trace the real execution path for the feature. Do not infer behavior from class names, comments, screenshots, or README claims alone.
Re-check current official Android and Telegram documentation when APIs, limits, policies, permissions, or platform behavior matter.
Inspect a reference repository at source level before recommending its approach. Record exact revisions and licences.
Separate observed facts, hypotheses, recommendations, and owner decisions.
If evidence is missing, identify what would prove or disprove the assumption. Do not make the code hide uncertainty.
3. Plan before changing code
For an authorized implementation task, write a short internal task plan that identifies:
The exact PRD requirements and acceptance criteria in scope.
Relevant current modules and execution/data flows.
Files likely to change and the purpose of each change.
Interfaces and boundaries affected.
Failure modes, permission/lifecycle cases, security impact, and data-migration risk.
Tests needed to prove the behavior.
Any decision or dependency that requires owner approval.
Keep planning proportional to risk. A small isolated change does not need a large architecture document. A cross-cutting data, authentication, backup, or security change requires explicit design and review before implementation.
Do not begin implementation when the current task is planning-only, a required decision is unresolved, or the owner has not authorized the phase.
4. Architecture and code quality
Use the approved project stack and existing conventions. Do not choose a language, UI framework, dependency-injection system, database, networking library, or architecture merely because a reference app uses it.
Design principles
Clear boundaries: separate presentation, domain behavior, local media access, Telegram integration, persistence, backup/restore orchestration, and platform-specific concerns.
Single responsibility: each component should have a clear purpose and a manageable change surface.
Explicit contracts: represent inputs, outputs, errors, state transitions, and ownership of resources clearly.
Dependency direction: business rules should not become tightly coupled to Android UI classes, Telegram SDK details, or storage implementation details without a justified reason.
Testability: important logic should be testable without a live Telegram account, network service, or full UI runtime where practical.
Simplicity: avoid speculative abstraction, premature generalisation, unnecessary modules, duplicate state, and framework-heavy patterns that do not solve a demonstrated problem.
Compatibility: maintain compatibility with the approved Android support matrix and the existing project unless a change is approved.
Do not build a general-purpose framework inside FCG. Do not create layers that only forward calls without providing a meaningful boundary. Do not duplicate a source of truth across multiple stores without a documented consistency strategy.
Code expectations
Use clear names that describe product concepts and behavior.
Keep functions and classes cohesive and reasonably small.
Handle nullability, malformed metadata, missing files, I/O failures, cancellation, and unexpected external responses deliberately.
Avoid blocking the Android main thread with file I/O, decoding, database work, or network calls.
Make concurrency, cancellation, retries, state ownership, and lifecycle behavior explicit.
Close streams, cursors, descriptors, database resources, and other acquired resources correctly.
Avoid unbounded memory use, unbounded queues, unbounded retries, and unbounded caches.
Remove dead code and temporary debugging artifacts introduced by the task.
Do not leave visible TODOs, placeholder actions, fake data paths, no-op buttons, or simulated completion in features declared complete.
5. FCG-specific engineering rules
5.1 Local-first gallery behavior
Local Gallery must not depend on Telegram login, Telegram availability, or internet access.
Read only the media and folders the user has granted access to. Correctly represent full, partial, denied, revoked, and changed permissions.
Account for Android 14+ selected-photo/video access and re-check permissions when the app resumes or access changes.
Do not request broad/all-files access when narrower Android APIs can satisfy the requirement. A broader permission requires a documented product need and owner approval.
Discover media incrementally. Avoid loading every full-resolution image or video into memory at once.
Use bounded thumbnail/image caches and cancel obsolete work when the user scrolls, navigates, or leaves a screen.
A corrupt, unsupported, moved, or inaccessible item must not crash or block the whole gallery.
Preserve useful metadata where available, but tolerate missing, malformed, or inconsistent metadata.
Verify browsing, opening, zooming, playback, selection, sharing, hiding, editing, and deletion as real user actions—not just UI states.
5.2 Photo and video handling
Treat originals and previews/thumbnails as different data. Never back up a thumbnail as if it were the original.
Keep file reads and decoding off the main thread and bound memory use for large images and videos.
Handle rotation, lifecycle changes, playback release, seeking, buffering, unsupported formats, missing files, and interruptions.
Test on physical Android devices and representative media. A black screen, silent failure, permanently stuck loading state, or non-responsive playback is a failure for supported media.
Evaluate AndroidX Media3 and other playback options using current official documentation and the approved stack; do not assume a dependency is mandatory.
5.3 Telegram integration and cloud archive
Treat Telegram as an external platform with its own API terms, authorization model, file limits, rate limits, and availability. FCG cannot promise permanent or unlimited storage.
Before committing to an integration design, prove the relevant details for the exact API path:
Whether the proposed specialised FCG use case is permitted under current Telegram API terms.
Which authorization flow is required and how session renewal, logout, revocation, and re-authentication work.
Whether Saved Messages can be written, enumerated, identified, retrieved, and deleted as required.
Whether a user-controlled private channel can be selected and used with the required permissions.
Actual upload/download limits, account-tier differences, original-file behavior, and supported file types.
How stable remote references are persisted and how a fresh installation reconstructs the archive.
How external deletion, missing messages, rate limits, timeouts, and network interruptions are detected and represented.
Do not confuse the Telegram Bot API with Telegram's user-account/client API. Do not select TDLib solely because it is official or select Bot API solely because it is easier. This is a technical and policy decision that requires evidence and owner approval under the PRD.
Backup truthfulness is mandatory:
A selected, queued, waiting, uploading, interrupted, failed, or unverified file is not a confirmed backup.
Confirm a backup only after the integration reports remote success and FCG has durably stored the identifiers needed to find it again.
Persist queue state and relevant retry/error information across ordinary process death and device restart as supported by Android.
Apply the user's Wi-Fi/mobile-data policy exactly. Never silently use mobile data when the user selected Wi-Fi only.
Respect rate-limit instructions and use bounded, error-aware retries. Do not hammer the remote service or retry permanent errors forever.
Do not claim that an upload is byte-resumable unless the selected API actually supports it.
Verify size and a cryptographic hash or equivalent integrity signal where the API and implementation allow it. If full remote verification is unavailable, state the exact guarantee and limitation.
Do not automatically resize, recompress, transcode, strip metadata, split, truncate, or replace an original to fit a limit.
A failed/oversized/unsupported file remains visibly unbacked-up.
5.4 Separate local and remote copies
Model the local item, remote backup, and their relationship as distinct concepts. One may exist without the other. A changed local file may no longer match an older remote backup.
Local deletion must not delete the remote backup.
Remote deletion must not delete the local file.
Hiding must not delete either copy or silently make an upload decision.
A remote item may become unavailable outside FCG; reconcile and report that state honestly.
A fresh installation must not rely only on the previous device's private database to discover remote backups.
Destructive actions must identify exactly which copy or copies will be affected and require the appropriate confirmation.
5.5 Privacy and user trust
Never upload media merely because it appears in Local Gallery.
Apply manual selection and confirmed automatic-backup rules exactly.
Keep media content, authentication codes, Telegram sessions, credentials, tokens, and unnecessary sensitive metadata out of logs, diagnostics, crash reports, test fixtures, and source control.
Do not add telemetry, analytics, advertising, or remote diagnostics without owner approval and transparent disclosure.
Do not send user media or credentials to an FCG server. Any exception requires a separately approved product change.
Do not claim that a local app lock encrypts Telegram cloud content or protects the Telegram account itself.
Do not claim end-to-end encryption for Saved Messages or private-channel storage unless that exact security property is technically provided and verified.
6. Security engineering in every phase
Security is a continuous engineering responsibility. Phase 3 is the dedicated comprehensive audit and hardening phase, not the first time security is considered.
For every feature/change:
Identify assets, actors, trust boundaries, entry points, sensitive data, and security-relevant state.
Apply least privilege and collect only the permissions/data necessary for the approved behavior.
Validate untrusted input and external responses; do not trust filenames, MIME types, file metadata, remote IDs, message content, or server errors.
Protect credentials and session material using an appropriate Android-supported secure-storage design. Do not invent cryptography or roll your own encryption protocol.
Avoid secrets in logs, exceptions, URLs, build output, source control, or screenshots.
Treat file parsing, media decoding, archive extraction, deep links, exported components, IPC, notifications, and backup/restore as security-sensitive surfaces where relevant.
Keep dependencies minimal and review their maintenance, licences, transitive dependencies, known vulnerabilities, and update path.
Add tests for authorization, authentication, privacy boundaries, destructive operations, error handling, and state transitions.
Review the change for regression paths and bypasses, not only the happy path.
During the dedicated security phase, use OWASP MASVS as a verification baseline and OWASP MASTG for applicable test methods. Cloudflare's security-audit skill may inform source-first reconnaissance, independent validation, and structured findings. Optional tools such as MobSF and OSV-Scanner can supplement manual review; their output is evidence to triage, not an automatic pass/fail verdict.
A security finding is not confirmed merely because a scanner reports a pattern. Establish the affected asset/principal, reachable path, missing control, security impact, and reproducible evidence. Conversely, a clean scanner report does not prove the absence of vulnerabilities.
7. Dependency and open-source review
Before adding or upgrading a dependency, establish:
The exact problem it solves and why existing platform/project capabilities are insufficient.
Current upstream repository, release/version, maintenance activity, supported Android versions/ABIs, and known issues.
Direct and transitive dependencies, size/build impact, permissions, network behavior, and runtime resource cost.
Licence and attribution obligations, including implications for redistribution and source availability.
Known security advisories and practical reachability of affected code.
Test strategy, failure behavior, upgrade path, and a reasonable exit strategy.
Use official upstream sources where possible. Pin or constrain versions consistently with the approved build system. Do not add a dependency just because a reference repository uses it. Do not copy source code or assets before checking the exact licence and obtaining required approval.
Special caution: the current Chitralaya GitHub root LICENSE file identifies GPL-3.0, while its F-Droid listing displays Apache-2.0. Treat this as an unresolved provenance/licence discrepancy, not as permission to choose whichever licence is more convenient. Compare the exact tag/commit, release source archive, file-level notices, F-Droid build metadata, and maintainer clarification where needed. Do not copy or adapt Chitralaya code into FCG unless the exact applicable licence and obligations have been resolved and the product owner has explicitly approved reuse.
8. Testing strategy
Tests must verify behavior and product requirements, not merely implementation details. Choose test layers based on risk and keep tests deterministic.
Unit tests
Cover pure domain logic, state transitions, backup selection policy, network policy, file-size preflight, duplicate detection, retry classification, integrity calculations, local/remote relationships, and error mapping.
Integration tests
Cover database persistence/migrations, media access adapters, Telegram adapters behind controlled test doubles, queue recovery, remote-reference persistence, catalogue reconstruction logic, file I/O, and cache behavior. Do not require a real user account for ordinary automated tests.
Android instrumentation and UI tests
Cover permission states, lifecycle transitions, Backup Gallery authentication entry points, navigation, selection, destructive confirmations, viewers, playback, restore, and recovery. Verify that visible controls trigger real behavior.
Failure and resilience tests
Include, where applicable:
Internet unavailable, slow, switching, or disconnected mid-operation.
Wi-Fi-only policy while on mobile data.
Telegram session expired, revoked, or disconnected.
Destination missing, permission denied, or deleted externally.
Rate limiting, server errors, timeouts, and repeated retry.
Process death, device restart, background restriction, and app upgrade.
Permission reduced/revoked while FCG is running.
File moved, deleted, unreadable, unsupported, very large, or with malformed metadata.
Low device storage, cache eviction, duplicate scan, and repeated restore.
An edited local item that differs from the backed-up copy.
Physical-device verification
Use the owner-approved reference-device matrix. Record actual device model, Android version, build variant, test media, steps, results, and relevant logs. Emulator success does not replace required physical-device testing. Do not invent performance targets; define them during the approved planning work before measuring acceptance.
Test integrity
Run relevant tests after each coherent change and the broader suite before reporting completion.
Do not delete, weaken, skip, or rewrite a failing test just to obtain a green result.
When a test is flaky, investigate and document the cause; do not silently ignore it.
Report exact commands and actual outcomes.
If a required test cannot run in the available environment, mark it not run / not verified and explain the limitation.
9. Performance, accessibility, and robustness
Performance must be measured on representative real devices, including the agreed low/mid-range target hardware.
Render the first useful gallery view without waiting for the entire library to index.
Load media and thumbnails incrementally; avoid decoding full-resolution media for grid cells.
Keep main-thread work bounded and avoid unnecessary recomposition/re-rendering or repeated database scans.
Bound caches, parallel work, queued requests, file handles, and background resource use.
Handle cancellation when items leave the viewport or tasks are superseded.
Measure scrolling, first-content time, image open latency, video start/seek, memory, battery, cache growth, and large-library behavior against targets agreed in planning.
Make state understandable without relying on color alone. Support system text scaling, screen readers, meaningful control labels, and practical touch targets.
Provide useful permission-denied, partial-access, empty, offline, loading, failure, and recovery states.
Do not claim the app is smooth, fast, accessible, or low-battery solely from code review. Record measurements and device evidence.
10. Implementation and Git discipline
Make the smallest coherent change that fully satisfies the authorized requirement.
Keep unrelated refactors and formatting changes out of feature work unless needed and approved.
Preserve existing owner/agent changes. Inspect git status before edits and review the diff after edits.
Do not run destructive cleanup commands, reset the repository, discard unknown changes, rewrite history, force-push, or alter GitHub settings.
Do not commit, push, merge, tag, publish, or deploy unless the owner or authorized workflow permits it.
Do not add generated build output, local machine paths, credentials, device data, or reference-repository copies to source control.
Keep tests, build scripts, and CI aligned with the actual approved project stack. GitHub Actions are the expected build/test path in the PRD; investigate failures with evidence and do not promise a permanently error-free pipeline.
11. Review every change before delivery
Before describing work as complete, perform a deliberate self-review:
Does it meet the exact authorized requirements and preserve all PRD invariants?
Does the implementation match the actual behavior claimed by the UI and reports?
Are error, permission, offline, lifecycle, concurrency, and recovery cases handled?
Are local and remote copies still independent?
Is original media content preserved?
Are secrets, private data, broad permissions, or unnecessary network calls introduced?
Are tests meaningful, passing, and sufficient for the risk?
Did the change introduce regressions, dead code, unnecessary dependencies, or unrelated files?
Is the diff understandable and limited to the task?
Are remaining risks and unverified areas disclosed?
For high-risk security, account/session, database migration, backup deletion, and remote-catalogue changes, require an independent review or a second verification pass where the environment permits. The author agent's own conclusion is not independent evidence.
12. Definition of done
A task is done only when all applicable items below are true:
The owner authorized the task and its scope.
The exact PRD requirements and acceptance criteria are identified.
The implementation is complete for the approved scope; there are no fake controls or placeholder success states.
Relevant tests were added or updated and run.
Required build/CI checks were run and their results recorded.
Security, privacy, lifecycle, permission, error, and failure paths were reviewed.
The code diff and dependencies were reviewed for scope, maintainability, licence, and regression risk.
Physical-device verification was performed where required—or clearly marked not verified.
The task report was written to the approved report location and includes evidence, changed files, test results, limitations, and remaining decisions.
No unresolved critical/high issue is hidden or described as fixed without verification.
If any applicable item is missing, report the task as partially complete, blocked, or not verified—not complete.
13. Professional reporting standard
Use precise language:
Implemented means the code change exists.
Built means the stated build command completed successfully.
Tested means the named tests were actually executed.
Verified on device means the stated behavior was exercised on the identified physical device.
Security finding confirmed means the path and impact were validated with evidence.
Fixed means a corrective change exists and a regression test or appropriate verification demonstrates the issue is resolved.
A report should include a concise summary, task/phase identifier, PRD version/status, branch and commit, files changed, decisions, reference sources/revisions, test and build commands/results, physical-device matrix, security observations, known limitations, unresolved owner decisions, and explicit completion status.
Never fabricate logs, test counts, screenshots, benchmark results, commit identifiers, workflow links, repository findings, or security conclusions. Distinguish what was inspected from what was executed.
Quality standard: FCG is complete only when it behaves as a real, reliable, secure, and usable gallery—not when the code merely compiles or the documentation says it is complete.