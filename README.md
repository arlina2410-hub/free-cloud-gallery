# FREE CLOUD GALLERY (FCG)
FREE CLOUD GALLERY (FCG) is a planned Android gallery application built around two clearly separated libraries:
Local Gallery — browse and manage media available on the device, including when Telegram is not connected and the device is offline.
Backup Gallery — browse and retrieve media that FCG has verified as backed up to a supported Telegram destination. Access to this area is intended to require local device authentication.
Telegram backup is optional and user-controlled. FCG is intended to preserve original file content and must never report an item as backed up until remote success has been confirmed and a usable retrieval reference has been saved. Local copies and remote backups are separate; deleting one must not silently delete the other.
FCG is a new gallery product. Reference projects may be studied for engineering ideas, but their code, architecture, licensing and suitability must be evaluated before reuse. The FCG interface is to be designed independently.
Project status
Current stage: Phase 2 — the P2.1 local-first frontend increment (branch `p2.1-implementation`) and the P2.2 continuation increment (branch `p2.2-implementation`, 2026-12-30) are implemented; physical-device validation and live Telegram validation remain NOT VERIFIED. The Phase 1 backend foundations remain in place.
The repository contains the tested Phase 1 backend: permission-aware local media catalogue, Room v1 persistence, durable backup/restore/reconciliation/deletion queue and orchestration, resumable archive reconstruction, baseline security/logging/auth-gate contracts, WorkManager integration, a provider-neutral Telegram gateway contract, and a live TDLib adapter in `:core:telegram-tdlib`.
The product owner's 2026-12-22 instruction approved the Phase 1 engineering decisions and directed completion and delivery to `main`. `PRD.md` remains unmodified at Version 1.0 draft for owner review; requirements or decisions marked OPEN DECISION, REQUIRES VALIDATION, or PROPOSED remain open product decisions. Telegram API terms compliance for a specialised gallery/backup user-account client remains a release/platform risk to resolve before distribution.
The live TDLib adapter is selected only when a private build supplies both `FCG_TELEGRAM_API_ID` and `FCG_TELEGRAM_API_HASH` through the build environment. When they are absent, the app builds fail-closed and makes no Telegram network calls. Credential values must never be committed, logged or pasted into reports; an API hash embedded in a distributed APK is extractable and is not a user secret. The TDLib database key and user session are protected with the Android Keystore-backed secret store.
Live Telegram authorization/destination/transfer/reconstruction tests and physical-device/emulator/instrumentation validation were not executed in the Phase 1 environment (no credentials, controlled Telegram test account, device or NDK were available). The adapter is covered by JVM tests using a fake TDLib transport; see `reports/phase-1-backend/` for exact evidence, limitations and unverified areas.
The planned delivery sequence is:
Phase 1 — Backend: investigate feasibility and references, agree the architecture, and build the approved backend and data foundations.
Phase 2 — Frontend: build the complete FCG gallery interface as its own product.
Phase 3 — Security: perform the dedicated security review, hardening, remediation and verification. Baseline security and privacy work is required in every phase, not postponed until Phase 3.
Separate Final Check: verify end-to-end PRD acceptance, security, engineering quality, builds, CI and real-device behavior after all three phases.
Phase 2 P2.2 (Backup Gallery, Telegram setup, backup rules/manual backup, queue, restore, remote viewer/cache, archive recovery, settings cache controls) is implemented on branch `p2.2-implementation`; local automated verification passed (347 tests, lint 0 errors, debug APK assembled), while physical-device validation, live Telegram validation, GitHub Actions CI and owner review remain pending; P2.3, Phase 3 and the Final Check have not been started and require explicit owner authorization.
Start here
Read the controlling documents before doing project work:
PRD.md — product requirements and acceptance criteria; product source of truth once approved.
AGENTS.md — agent responsibilities, required reading order, reference-repository research and owner-approval boundaries.
SKILL.md — professional engineering workflow and quality standards.
docs/phases/PHASE-1-BACKEND.md — Phase 1 scope, workstreams and exit criteria.
The specific authorized prompt under prompts/phase-1-backend/.
Phase 1 prompts
Run prompts in order, and stop for owner review and authorization at each approval gate:
P1.0 — Planning and research — research, feasibility, source investigation, architecture proposals and planning report only. No application implementation.
P1.1 — Implementation — implement only the approved Phase 1 scope.
P1.2 — Continuation — complete approved unfinished work without expanding scope.
P1.3 — Completion and verification — verify Phase 1 against its acceptance criteria and produce the completion report. Do not start Phase 2.
Owner-directed Phase 1 completion (2026-12-22) — add the TDLib adapter, secure session lifecycle and credential wiring; verify tests/build/CI and deliver Phase 1 to `main`.
Reports
Phase 1 reports belong in reports/phase-1-backend/. Use PHASE-1-REPORT-TEMPLATE.md as the reporting structure.
Keep each prompt's report as a separate historical record. Reports must distinguish verified facts from assumptions and recommendations, include links or file references for research, record owner decisions, and provide test/build evidence. Never claim a test, build, audit or device check passed unless it was actually run and its result is recorded.
The owner-directed Phase 1 completion evidence is recorded in `reports/phase-1-backend/PHASE-1-TDLIB-COMPLETION-REPORT.md`; historical P1.0–P1.3 reports are preserved unchanged.
Working rules
The PRD defines the product; do not silently change its requirements or scope.
The product owner makes product and scope decisions. Agents investigate, recommend and explain trade-offs; they do not approve their own proposals.
Use the single FCG repository as the project workspace. External repositories are research references, not separate FCG workspaces.
Verify current Android and Telegram documentation when platform behavior, API capabilities, limits or policy matter.
Do not assume Telegram Bot API and Telegram user-account/client API integrations are interchangeable. Validate technical feasibility and policy compliance before selecting an approach.
Do not add an FCG-operated storage service, paid dependency, subscription, ads, telemetry or hosted service without explicit owner approval.
Do not copy third-party code without checking its exact license, provenance, obligations and compatibility.
Protect credentials, Telegram session data and user media. Never commit secrets or real user data.
Prefer evidence, focused changes, tests and clear reports over unnecessary documentation or complexity.
Repository
This repository is the single project workspace for FREE CLOUD GALLERY. Keep project documentation and implementation aligned with the approved PRD and the currently authorized phase. Do not create separate backend, UI or security project repositories unless the product owner explicitly approves that change.