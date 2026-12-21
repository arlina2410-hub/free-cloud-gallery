FCG Phase 3 — Comprehensive Security Review, Hardening and Verification
Project: FREE CLOUD GALLERY (FCG)
Repository: https://github.com/arlina2410-hub/free-cloud-gallery
Product source of truth: PRD.md
Agent responsibilities and research references: AGENTS.md
Engineering workflow: SKILL.md
Phase: 3 of 3
Status: Planned; every execution step is controlled by the product owner.
1. Purpose
Phase 3 performs the dedicated, comprehensive security review and hardening of the complete FCG application after the backend and frontend phases. It must establish what the application actually protects, identify and validate security/privacy weaknesses, remediate the owner-approved findings, and independently verify the fixes.
This is an Android application security phase. FCG is a local-first gallery with a separately authenticated Backup Gallery and optional Telegram-powered backup. The security review must cover the actual implementation and its real trust boundaries—not just generic Android checklist items.
Phase 3 is not a new feature phase, a visual redesign, a replacement architecture exercise, or permission to change the FCG product. Keep the PRD's product boundaries intact. In particular, preserve Local Gallery independence from Telegram, optional/user-controlled backup, local/remote copy separation, truthful backup states, original media integrity, the Backup Gallery authentication requirement, and the prohibition on unapproved FCG-hosted storage, paid services, telemetry, ads or other hosted dependencies.
Baseline security and privacy work was already required in Phases 1 and 2. Phase 3 verifies that baseline across the integrated application and addresses the deeper cross-component risks that cannot be adequately assessed one feature at a time.
2. Mandatory prerequisites and authority
Phase 3 follows Phase 1 — Backend and Phase 2 — Frontend. Before beginning the full Phase 3 assessment, the agent must verify that:
The product owner has explicitly accepted the Phase 1 outcome, including its P1.3 completion report or a clearly documented owner-approved exception.
The product owner has explicitly accepted the Phase 2 outcome, including its P2.3 completion report or a clearly documented owner-approved exception.
The actual integrated application source, tests, dependency manifests, build configuration, CI workflows and relevant APK/build artifacts are present and accessible in the FCG repository.
The current PRD revision is approved by the product owner. If it still identifies itself as a draft for owner review, security planning may document the status and risks, but implementation/release gates remain unresolved.
The owner has authorized the specific P3.0 planning run.
If a prerequisite is missing, do not claim Phases 1 or 2 are complete merely because phase documents or prompts exist. P3.0 may produce a bounded readiness/gap report only if that planning run is authorized; it must clearly mark Phase 3 as BLOCKED or NOT READY and must not proceed into remediation. P3.1 must not begin until the P3.0 report, remediation backlog, test scope and implementation boundaries are reviewed and explicitly approved by the owner.
The owner controls risk acceptance, scope, test accounts, devices, credentials, destructive tests, code changes, merge/push/release actions and any third-party testing. Agents investigate and recommend; they do not approve their own security findings or accept risk on the owner's behalf.
3. Phase 3 outcomes
By the end of Phase 3, FCG should have:
A source-backed threat model and application attack-surface map that reflect the final integrated product.
A security/privacy assessment mapped to applicable current OWASP MASVS controls, MASWE weakness categories and MASTG test methods.
An inventory of sensitive assets, actors, trust boundaries, entry points, data flows, external dependencies and security assumptions.
A complete, evidence-based finding register with stable IDs, severity, affected components, security impact, attack preconditions, reproduction method, confidence and validation status.
Independent validation of material findings so scanner output, speculative concerns and unverified hypotheses are not incorrectly reported as confirmed vulnerabilities.
An owner-approved, risk-prioritized remediation plan.
Minimal, reviewable code/configuration fixes for the explicitly approved findings, with regression tests.
Verification of authentication, session/credential protection, local storage/cache, privacy boundaries, Android permissions/components, media/file handling, network behavior, dependencies, build/CI/signing and release artifacts.
Re-tested fixes, documented residual risks, explicit unverified areas and an evidence-backed Phase 3 completion report.
A clear handoff to the separate Final Check. Phase 3 completion is not automatic product release approval or final end-to-end acceptance.
A scanner report, a green build, a clean dependency scan, or the absence of obvious issues is not proof that FCG is secure.
4. Scope
Included
4.1 Threat model and application architecture
Map FCG modules, entry points, data flows, trust boundaries and security-sensitive state.
Identify assets, actors, attacker capabilities, attack surfaces, assumptions and abuse cases.
Review local-only flows and cloud/Telegram-connected flows separately.
Review the integrated boundaries between UI, domain logic, local media access, persistence, queue/background work, Telegram integration, archive catalogue, cache and Android platform services.
Review third-party SDKs/libraries, native components and cross-module trust relationships.
4.2 Identity, authentication and session lifecycle
Backup Gallery local authentication and re-authentication enforcement.
Biometric/device-credential configuration and fallback behavior.
Lock bypass through navigation, process recreation, app switching, task/recents previews, notifications, deep links, intents, activity lifecycle or stale authentication state.
Telegram authorization, session storage, session renewal, disconnect/logout, revocation and account switching.
Separation between local app authentication and Telegram account authentication.
Protection of API IDs/hashes, tokens and other integration secrets under the actual distribution/build model.
4.3 Local data, files, storage and privacy
App-private data, database files, preferences, backups, cache, thumbnails, temporary files, downloads and restored media.
Android Keystore/key management and cryptographic use where implemented.
Sensitive media/metadata exposure through logs, notifications, screenshots, clipboard, task previews, crash reports, diagnostics, export/backup or support flows.
FileProvider/content URI grants, MediaStore/SAF access, path handling and storage permission boundaries.
Local/remote deletion and hide/unhide semantics; ensure a security fix does not collapse separate copy operations.
Cache clearing, logout and local-data retention behavior.
4.4 Android platform attack surface
Manifest configuration, exported activities/services/receivers/providers, intent filters, permissions and signature-level controls.
Deep links, app links, URI parsing, intent extras, pending intents and inter-app communication.
Content providers, FileProvider paths, URI permission grants and file access.
WebView use if present, JavaScript bridges and navigation controls if applicable.
Network security configuration, cleartext traffic, TLS validation and certificate handling.
Background workers, services, notifications, receivers and lifecycle behavior.
Debuggable/test flags, backup/restore flags, cleartext settings and release-vs-debug differences.
OS-version-specific security behavior across the approved Android support matrix.
4.5 Media, parser and external-input handling
Untrusted/malformed media, image/video/document metadata and decoding paths.
File names, MIME types, extensions, sizes, URI values, archive/message metadata and remote references.
Path traversal, unsafe file destinations, decompression/resource exhaustion and parser/library vulnerabilities where relevant.
Thumbnail generation, media preview, playback, editing, import/export, share intents and restore flows.
External Telegram responses and errors; remote message/file identifiers and catalogue records must not be trusted as authorization by themselves.
4.6 Network, Telegram and data-boundary security
Actual selected Telegram integration, session lifecycle and endpoint usage.
TLS and certificate validation, request/response validation, sensitive-data transmission and error handling.
No unintended FCG-hosted data collection or remote dependency.
Destination identity and authorization checks; prevent destination substitution and cross-account data confusion.
Remote item references, remote deletion, restore, reconciliation, retry and queue state tampering.
Ensure no unselected media is uploaded and that Wi-Fi/mobile-data preferences remain enforced.
Verify no unsupported claim of end-to-end encryption, guaranteed retention or FCG control over Telegram storage.
Do not attack Telegram infrastructure, enumerate unrelated users, test other people's channels/accounts, bypass Telegram's service protections, or run uncontrolled requests against external production services. Only validate the approved FCG integration using documentation, code inspection, mocks, local test harnesses and an owner-authorized controlled test account when needed.
4.7 Dependencies, supply chain, CI and release integrity
Direct/transitive dependency inventory, licences, maintenance status, advisories and reachable vulnerable code.
Native libraries/ABIs and bundled binaries, including the selected Telegram client library if present.
Gradle/plugin repositories, dependency resolution, lockfiles/verification metadata where used, build scripts and wrapper integrity.
GitHub Actions workflows, third-party actions, workflow permissions, untrusted pull-request handling, artifact exposure and secret handling.
Signing configuration, release APK/AAB contents, debug symbols, manifest/configuration differences and provenance.
Secrets in current source, Git history, generated artifacts, workflow logs, reports and test fixtures.
Build reproducibility and whether security checks execute on the actual release path.
Excluded
New product features, unrelated refactoring, UI redesign or changes to the PRD.
Adding an FCG backend/server, telemetry, ads, subscriptions, paid APIs or hosted services.
Security testing against third-party Telegram infrastructure or accounts not controlled/authorized by the owner.
Destructive operations on real user media, real Telegram archives or production accounts.
Publishing/releasing the app, modifying repository settings, changing branch protection, rotating production credentials or changing account state without explicit owner authorization.
Treating Phase 3 as the Final Check. The separate Final Check happens only after Phase 3.
5. Primary open-source references and tools
These are research and verification references, not automatically approved dependencies or mandatory tools. Agents must inspect their current upstream state, exact revision, licence, relevant files, maintenance, environment requirements and fit for FCG before use.
Core mobile-security standards
OWASP MASVS: https://github.com/OWASP/masvs — baseline mobile application security and privacy requirements. Use the current official MASVS release and map only applicable controls; do not assume a control is relevant without reference to the FCG threat model.
OWASP MASTG: https://github.com/OWASP/MASTG — practical Android testing procedures for verifying applicable controls. Record exact test IDs/methods and adapt them safely to the FCG environment.
OWASP MASWE: https://github.com/OWASP/maswe — mobile security/privacy weakness taxonomy to improve finding classification and coverage.
Official OWASP Mobile Application Security portal: https://mas.owasp.org/
Source-first security-audit workflow
Cloudflare Security Audit Skill: https://github.com/cloudflare/security-audit-skill
Inspect the current skills/security-audit/SKILL.md and only the companion material relevant to FCG.
Learn from its source-first reconnaissance, trust-boundary reasoning, coverage tracking, structured findings, independent candidate validation and independent record verification.
Choose an audit mode based on what the environment can actually support. The Cloudflare guidance distinguishes its default read-only unit-review workflow from its more involved six-phase workflow. Do not launch an expensive multi-agent audit workflow automatically or claim coverage that the current environment cannot provide.
Important boundary: the Cloudflare audit workflow describes findings and recommends fixes; it does not itself modify FCG source. FCG remediation belongs to owner-approved P3.1/P3.2 work and must be tested separately.
Do not install or execute the skill automatically. First inspect its scripts, dependencies, licence, data handling, environment requirements and execution behavior; obtain approval before installation/execution if it introduces new tooling or accesses data outside the FCG checkout.
Optional analysis tools
MobSF: https://github.com/MobSF/Mobile-Security-Framework-MobSF — optional static and dynamic Android application analysis. It may inspect source archives and APK artifacts, but its environment can be resource-intensive. Evaluate the Docker/runtime requirements, privacy implications, licence, data handling and device needs before use. Do not upload private FCG artifacts to an online service without owner approval. Treat output as leads for manual validation, not confirmed vulnerabilities.
OSV-Scanner: https://github.com/google/osv-scanner — optional open-source dependency vulnerability scanning against OSV data. Confirm the current version supports the actual Gradle/lockfile/native dependency formats in the repository. A clean result does not cover unsupported or unrepresented dependencies.
Android Security Samples: https://github.com/android/security-samples — targeted examples for Android security APIs such as biometric authentication and Direct Boot. Inspect the current sample status and each sample's maintenance warning before relying on it; do not copy sample code blindly.
Official Android security guidance
Android security best practices: https://developer.android.com/privacy-and-security/security-best-practices
Android security tips/checklist: https://developer.android.com/privacy-and-security/security-tips
Android Keystore: https://developer.android.com/privacy-and-security/keystore
Android data security: https://developer.android.com/topic/security/data
Android biometric authentication: https://developer.android.com/identity/sign-in/biometric-auth
Android network security configuration: https://developer.android.com/privacy-and-security/security-config
Re-check these sources at execution time. Record the access date and relevant release/version. Do not substitute stale blog posts, unofficial forks or scanner marketing for authoritative documentation.
6. Required execution sequence
Prompt
Mode
Main result
May modify application code?
P3.0-PLANNING.md
Read-only investigation and planning
Readiness gate, threat model, attack-surface map, MASVS/MASTG coverage plan, validated finding baseline, prioritized remediation backlog and planning report
No
P3.1-IMPLEMENTATION.md
Owner-approved remediation
Minimal fixes for approved finding IDs, regression tests, implementation report
Yes, only for approved findings/tasks
P3.2-CONTINUATION.md
Owner-approved continuation
Remaining approved remediation, retesting and continuation report
Yes, only for listed unfinished approved work
P3.3-COMPLETION.md
Independent verification and closure
Reassessment, regression results, residual risk register and Phase 3 completion report
No new feature work; only a narrowly authorized correction if explicitly permitted
Every prompt must be separately authorized. Completion of P3.0 does not authorize P3.1. Completion of P3.1 does not authorize P3.2. Completion of Phase 3 does not authorize publication or Final Check.
7. Required reports
Create one report for each authorized prompt execution. Preserve each report as a historical record; never overwrite an earlier report.
reports/phase-3-security/P3.0-PLANNING-REPORT.md
reports/phase-3-security/P3.1-IMPLEMENTATION-REPORT.md
reports/phase-3-security/P3.2-CONTINUATION-REPORT.md
reports/phase-3-security/P3.3-COMPLETION-REPORT.md
Keep the core finding register and applicable MASVS coverage matrix inside the report(s) or use an already-approved canonical location if the owner has designated one. Do not create unnecessary parallel report folders, generic templates or multiple overlapping security documents. Preserve stable finding IDs across reports and phases.
Every report must record at least:
Prompt ID, date, agent role and authorized scope.
PRD revision and approval status; Phase 1/2 acceptance evidence.
Repository, branch, reviewed commit SHA and worktree state.
Application version/build variant and artifact hash when applicable.
Tools, versions, commands, environment and exact source/artifact inspected.
Relevant external repositories, exact revision/commit, files examined and licence.
Confirmed findings, needs-validation candidates, rejected candidates and rationale.
MASVS controls, MASWE categories and MASTG test IDs assessed, with applicability and status.
Fixes, regression tests, test commands/results and independent reviewer evidence.
Physical-device details and results, or explicit not-run/not-verified status.
Remaining risks, limitations, exclusions, unresolved owner decisions and next authorized action.
8. Finding quality and severity
A security finding must identify a real affected FCG asset, principal or trust boundary and a concrete security/privacy outcome. For every confirmed finding record:
Stable finding ID and concise title.
Severity: Critical, High, Medium, Low or Informational, with an explanation of impact and likelihood. A standard scoring method may supplement but must not replace the contextual explanation.
Affected component, source path, symbol and line/commit reference where available.
Attacker/actor capability and required preconditions.
Untrusted input or action, intended control, crossed trust boundary and concrete outcome.
Reproducible, bounded validation steps and safe evidence.
Confidence and independent-validation status.
Smallest effective remediation and regression-test expectation.
Fix/verification status and any owner risk-acceptance record.
Use distinct statuses:
CONFIRMED: source path and meaningful impact have been validated with sufficient evidence.
NEEDS_VALIDATION: a specific concern exists, but a required fact or reproduction is unavailable; do not assign a definitive severity as if confirmed.
REJECTED: the candidate was disproved or does not demonstrate a security/privacy weakness; record why.
FIXED_PENDING_VERIFICATION: a change exists but independent verification is not complete.
VERIFIED_FIXED: the correction and regression behavior were independently verified.
RISK_ACCEPTED_BY_OWNER: the owner explicitly accepts a described residual risk; this is not equivalent to fixed.
NOT_ASSESSED / NOT_APPLICABLE: explain why.
Do not report a generic best-practice absence, scanner pattern or theoretical possibility as a confirmed vulnerability without establishing a real boundary and outcome. Do not suppress a weakness because it is difficult to reproduce; mark its evidence status accurately.
9. Phase 3 exit criteria
Phase 3 can be marked COMPLETE only when:
P3.0 prerequisites and actual integrated source revision are recorded.
The security assessment covers the agreed whole-app attack surface, with explicit exclusions and coverage gaps.
Applicable MASVS controls and relevant MASTG tests are mapped to actual code, artifacts or runtime behavior.
Material findings have been independently validated or accurately remain in NEEDS_VALIDATION status.
Every owner-approved Critical/High remediation has been fixed and verified, or the owner has explicitly accepted a clearly documented residual risk. Any such acceptance remains a release decision and must not be described as a fix.
Medium/Low items have been fixed, deferred or accepted through an explicit owner-visible rationale and backlog status.
Authentication/session, storage, privacy, permissions, exported components/IPC, network, media/file handling, backup/restore boundaries, dependencies, CI/signing and release artifact checks have evidence appropriate to FCG's actual architecture.
Regression tests and applicable security tests have been run; failures and unavailable tests are disclosed.
Build/CI evidence and physical-device results are recorded where required. Emulator or static-analysis output is not described as physical-device verification.
No secrets, personal media, authentication codes or production session data were added to source, logs, reports, screenshots, test fixtures or CI artifacts.
The P3.3 report states all residual risks, limitations, not-assessed surfaces, owner acceptances and the remaining Final Check work.
The agent has not silently changed the PRD, product scope, external service policy or release requirements.
A Phase 3 result may be PARTIALLY COMPLETE, BLOCKED or NOT VERIFIED. Do not lower the acceptance bar to force a green status.
10. Separate Final Check boundary
The Final Check happens after Phases 1, 2 and 3. It is a separate, independently authorized end-to-end acceptance activity. Phase 3 must hand forward:
The final threat model and security coverage summary.
Verified finding and remediation register.
Remaining accepted/unresolved risks.
Security test/build/artifact evidence.
Any required release-time security checks and operational cautions.
Do not call the app production-ready, fully secure, release-approved or finally accepted solely because P3.3 is complete.