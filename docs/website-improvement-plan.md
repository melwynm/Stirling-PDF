# Website Improvement Plan

Planning date: 2026-09-12

Implementation started: 2026-09-13. Signing reference: `C:\Github\ekyc`.

Objective: make Stirling PDF dependable, coherent, precise, accessible, and fast across its
document workflows. Deliver working improvements in small, independently verifiable increments.

## Starting Point and Status

- Checked 2026-10-23: local `main` and `origin/main` are both at `8d350dfe9`. The three
  2026-09-13 increments (`831801482`, `b90965824`, `8d350dfe9`) are pushed. No increment has landed since.
- The completed signing work is already in `main`: the 2026-08-12 series from `9cd779981` to
  `032af038d` adds PAdES long-term profiles, trust-store management, managed provider adapters,
  signed-revision recovery, reusable and bulk templates, text anchors, MCP/n8n parity, workflow
  migrations, and streaming uploads. No further unmerged signing revision is known, so Phase 0 is a
  verification of that series against this backlog, not a search for it.
- This is a proposed implementation backlog, not a declaration that every listed capability is absent.
- Existing foundations include FileContext/IndexedDB persistence, operation undo and cancellation,
  recipient-aware draggable fields, workflow dashboards, templates, signing adapters, MCP tools, and
  a webhook outbox with scheduled retry processing.
- The 2026-09-13 targeted backend run completed 33 tests: 30 passed and three failed because the
  PAdES test certificate had expired. `831801482` repaired `PadesLtvServiceTest` by generating its
  certificate at runtime, and `951a79271` did the same for the remaining signing tests, so no
  committed certificate fixture remains in the test tree.
- `testing/.failed_tests` (dated 2026-05-18) records five failed Docker variants from the full suite,
  including Ultra-Lite and Security-Fat. That run predates the signing series and has not been
  reproduced; treat it as unverified until Phase 0 re-runs the suite.
- Browser appearance, real provider behavior, concurrency, and large-file operation remain to be
  measured against `8d350dfe9`.

Status legend: `[ ]` pending; `[x]` completed with evidence. Record active work, implementation
revision, test result, and remaining limitations in the delivery ledger at the end of this document.

## Phase 0: Establish the Correct Baseline

- [x] Locate the completed signing revision. It is the 2026-08-12 series `9cd779981`..`032af038d`,
  merged and pushed on `main`; verified by commit history on 2026-10-23.
- [x] Map each backlog task to present, partial, absent, or needs verification against `8d350dfe9`.
  Preserve existing work; do not reimplement capabilities the merged series already supplies.
  Done 2026-10-23: see [`docs/signing-gap-list.md`](signing-gap-list.md), which also records the first
  run of the relevant checks.
- [ ] Read applicable repository instructions and identify changes to APIs, metadata, and UI flows.
- [ ] Run the relevant existing checks and record exact commands, environment, revision, and failures.
  Separate fixture/environment failures from application failures through reproduction.
- [ ] Exercise three representative journeys: edit/export a PDF, prepare/send a signing request,
  and complete a recipient response on mobile.
- [ ] Establish reproducible measurements using a versioned synthetic PDF corpus, fixed hardware,
  known network conditions, and small/medium/large workflow datasets.
- [ ] Record the supported deployment topology: single instance, multiple instances, shared storage,
  reverse proxy, browser targets, configured signing providers, and retention expectations.

Exit criterion: an evidence-backed gap list against `8d350dfe9` and effort estimates per workstream.
Workstream 4 outcomes and the email step-up shipped before this phase closed; further signing
increments should cite the gap list rather than wait on it, and the ledger records what shipped early.

## eKYC Reference Mapping

The reference uses review/intent/consent, email OTP, server-side OTP verification, n8n/AWS KMS
signing, and a separate result/audit check. Adapt these contracts to Stirling's existing backend,
FileContext, notification providers, and PAdES implementation. Do not copy deployment credentials,
Supabase tenant assumptions, or client-supplied document hashes as authoritative values.

Completed, with evidence in the delivery ledger:

- [x] Read eKYC signing UI, API bridge, and operator documentation.
- [x] Add request-bound, expiring step-up verification with replay and resend protection (`8d350dfe9`).

Remaining eKYC-derived work is tracked once, in the workstream items below, so that this section,
the workstreams, and the ledger do not hold three competing checklists:

| eKYC contract | Tracked in |
| --- | --- |
| Bind verified consent to the exact document revision on the server | 1.2 (expected revision per mutation) and 1.7 (evidence against committed hashes) |
| Integrate configured remote KMS signing after verification and validate the PDF result | 1.4 (recoverable PDF publication) and 8.4 (independent validator evidence) |
| Distinguish signature recorded, cryptographic validity, trust, and audit-chain status in the UI | 4.6 (completion and exception design) |
| Verify the adapted flow with local provider doubles; record live-provider checks separately | 8.2 (browser workflow gates with provider doubles) |

The eKYC `verify_document` action reports signature-record existence and audit-chain status;
this alone is not cryptographic verification of PDF bytes. Stirling must retain actual PDF validation.

## 1. Dependable Signing and Delivery

Outcome: accepted signatures survive retries, simultaneous actions, interrupted processing, and
temporary delivery failures without losing document revisions or misrepresenting completion.

### Implementation Sequence

- [ ] **1.1 Reproduce concurrency and retry behavior.** Test two recipients signing the same request,
  repeated submission of one action, signing during cancellation/expiry, and reminder workers acting
  during a signature. Check PDF content, recipient states, and audit ordering together.
  Partial (`006ef3ff9`): `ESignatureWorkflowConcurrencyTest` covers the first three scenarios with
  PDF revision count, recipient states, and audit ordering asserted together; before the fix three of
  four failed (lost signature, I/O crash instead of 409 on the duplicate, lost cancellation). The
  reminder-worker-during-signature scenario is still to be written.
- [x] **1.2 Define workflow transitions.** Centralize allowed state transitions and revision checks.
  Give every mutating action an expected workflow revision and an idempotency key; replay the stored
  result for an identical completed action and reject conflicting reuse.
  Done in `006ef3ff9`: `ESignatureWorkflowTransitions` holds the only transition table (enumerated by
  `ESignatureWorkflowTransitionsTest`); `sign`, `decline`, `cancel`, and `send` accept optional
  `expectedWorkflowRevision` and `idempotencyKey` (body or `Idempotency-Key` header), replay identical
  completed actions with `replayed: true` and no tokens, and reject stale revisions and conflicting
  reuse with 409 plus `WORKFLOW_REVISION_STALE` / `IDEMPOTENCY_KEY_REUSED`. Reminders and archive
  take the lock but do not yet accept the two fields. Evidence: `ESignatureWorkflowIdempotencyTest`
  (8 tests) and `ESignatureWorkflowTransitionsTest` (3 tests).
- [x] **1.3 Serialize document updates per request.** Use the reconciled persistence mechanism's
  transaction/locking facilities. A single-process lock is insufficient for multiple instances;
  document and test the coordination supported by the deployment. Keep independent requests concurrent.
  Done in `006ef3ff9` for the file-backed store: `ESignatureRequestLocks` combines a JVM-wide
  reentrant lock per request id with an advisory file lock on `requests/{id}/.lock`, held across the
  metadata and PDF read-modify-write; step-up consumption happens under the same lock and a failed
  write records `RECIPIENT_SIGNATURE_FAILED`. `docs/signing-workflows.md` states what the in-process
  lock does and does not give and what shared storage must support. Evidence: the four concurrency
  tests pass and `holdsTheRequestFileLockWhileMutatingAndKeepsOtherRequestsConcurrent` shows the file
  lock held while an unrelated request completes. Not verified: lock enforcement on a real
  multi-host share (NFS/SMB); that remains a deployment-specific gate under 8.
- [ ] **1.4 Make PDF and metadata publication recoverable.** Write immutable PDF revisions, verify
  their hashes, and atomically publish the metadata reference and audit event through a transaction
  or recoverable journal. Define startup recovery for interrupted writes and cleanup of orphan files.
- [ ] **1.5 Persist delivery work before dispatch.** Extend the existing webhook outbox in
  `ESignatureWorkflowService` to email and SMS delivery, committed with the workflow transition.
  Add retry scheduling with backoff/jitter, worker leases, attempt limits, dead-letter handling, and
  visible failure status. Avoid holding the signing transaction open during email/SMS.
- [ ] **1.6 Complete the copy policy.** Cover sender, signers, approvers, and CC recipients according
  to explicit settings. Generate absolute links and a usable access-code journey. Distinguish a
  recipient finishing their step from the entire request finishing.
- [ ] **1.7 Harden audit claims.** Capture trusted server timestamps and network context, version
  consent text, and verify evidence against committed revision hashes. Define the trust anchor for
  tamper evidence. Document that a provider accepting a message is not proof the recipient received it.

### Acceptance Checks

- Concurrent signatures retain every accepted recipient's marks and an ordered revision/audit chain.
- A repeated submission produces one committed signature step and no duplicate outbox record.
- Injected failures at every publication boundary leave either the prior valid state or a recoverable
  new state. A successful response is never returned before durable commitment.
- Delivery retries survive restart; permanent failures can be inspected and retried. External
  delivery is treated as at-least-once unless the provider supports an idempotency guarantee.
- Owner isolation, recipient routing, lockout, expiry, cancellation, and completed-copy access pass.

Likely touchpoints: `ESignatureWorkflowService`, `ESignaturePdfService`, notification/webhook services,
workflow models, controller contracts, and their integration tests.

## 2. One Coherent Document Workspace

Outcome: users upload once and continue editing, processing, reviewing, and exporting without losing
their place or having to understand the application's internal tool boundaries.

### Implementation Sequence

- [ ] **2.1 Inventory cross-tool state.** Map document identity/revision, active page, selection,
  zoom, scroll position, tool parameters, drafts, and operation status to their current owners.
- [ ] **2.2 Define a workspace session contract.** Extend FileContext and existing persistence with
  per-document view state and durable draft references. Keep large PDF bytes out of React state.
- [ ] **2.3 Extend existing history.** Add a bounded multi-step command history with undo/redo for
  editable operations, grouping continuous drags into one action. Represent irreversible operations
  explicitly. Recover a prior signed revision as a separate document rather than rewriting evidence.
- [ ] **2.4 Add revision review.** Offer revision history, side-by-side/synchronised comparison,
  restore-as-copy, and clear identification of the document being exported.
- [ ] **2.5 Add session recovery.** Autosave drafts with debouncing, version their storage schema,
  restore after refresh/crash, and handle quota/corrupt-record errors visibly. Apply a privacy and
  retention policy to persisted drafts; do not persist recipient access codes or signing tokens.
- [ ] **2.6 Unify operation feedback.** Reuse existing job/cancellation services for shared running,
  completed, failed, and cancelled states. Allow tool switching during supported background operations.

### Acceptance Checks

- A merge -> annotate -> sign -> export journey preserves the intended document and view state.
- Refresh restores a saved draft; unsaved state is accurately identified when persistence fails.
- Undo/redo preserves input documents and does not leak blob URLs, workers, or PDF.js handles.
- Previewing a result does not silently replace the active document or pollute its history.

Likely touchpoints: FileContext, file actions/lifecycle/storage, useToolOperation, workspace navigation,
and existing viewer state. Extend current ownership instead of introducing a second file store.

## 3. Precise PDF Authoring

Outcome: users can place and inspect fields confidently at every zoom level, using mouse, touch,
or keyboard, and the exported PDF matches their preview.

### Implementation Sequence

- [ ] **3.1 Stabilize geometry.** Define shared transforms between page coordinates and viewport
  coordinates, including rotation, crop boxes, mixed page sizes, zoom, and display scaling.
- [ ] **3.2 Introduce selection and a field inspector.** Add single/multi-selection, field labels,
  recipient assignment, required/read-only settings, validation, supported field options, and precise
  numeric position/size controls. Keep visual, API, and exported field behavior aligned.
- [ ] **3.3 Improve placement.** Add snapping to page edges/other fields, alignment guides,
  distribution, duplicate/copy/paste, multi-field movement, and clear collision/out-of-page feedback.
- [ ] **3.4 Complete keyboard and touch operations.** Add arrow movement, larger modified steps,
  keyboard resize, selection navigation, escape/cancel, and undoable deletion. Preserve page scrolling
  and pinch zoom when a field is not being manipulated.
- [ ] **3.5 Add reusable appearances.** Provide supported typed/drawn/image appearances with
  preview, manageable saved variants, sensible image limits, and tenant/user scoping where relevant.
- [ ] **3.6 Add sender preflight.** Identify missing assignees, required fields, unsupported values,
  invisible placements, and existing signed-document restrictions. Provide recipient preview before send.

### Acceptance Checks

- Screen placements map to exported PDF coordinates within a proposed one-PDF-point tolerance,
  including rotated/cropped fixtures. Validate appearance as well as numeric geometry.
- Selection, alignment, duplication, and undo work across zoom levels and mixed page dimensions.
- A keyboard-only user can create, configure, place, resize, and remove a field.
- The UI cannot advertise a field type that the recipient renderer or PDF writer cannot handle.

Likely touchpoints: SigningFieldAuthoringContext, SigningFieldPageOverlay, shared signing types,
PDF viewer integration, PDF writer, and field-validation code.

## 4. Effortless Recipient Experience

Outcome: recipients understand what they are signing, complete only their assigned fields, and can
recover from connection problems on desktop or mobile.

### Implementation Sequence

- [ ] **4.1 Use explicit journey states.** Model loading, authentication, review, filling, submitting,
  recipient-complete, request-complete, declined, expired, revoked, locked, and unavailable states.
- [ ] **4.2 Integrate document rendering.** Reuse the established PDF viewer with recipient-aware
  overlays and appropriate range loading. Confirm mobile PDF preview behavior instead of relying
  solely on the browser's native PDF iframe.
- [ ] **4.3 Guide field completion.** Add progress, next-required-field navigation, field/page
  highlighting, type-specific controls, clear inline errors, and consistent server-derived date values.
- [ ] **4.4 Complete signing choices.** Expose supported typed/drawn/image modes and let recipients
  review the appearance before acceptance. Keep consent separate from prefilled field values.
- [ ] **4.5 Handle interrupted sessions.** Preserve permitted draft values, show unsent/submitting
  status, retry through idempotent APIs, and distinguish an accepted signature from a failed follow-up
  download. Scope draft storage and delete it on completion/expiry according to policy.
- [ ] **4.6 Design completion and exceptions.** Show what was recorded, whether others still need
  to act, and when the final document is available. Give decline, expiry, and lockout their own outcomes.
- [ ] **4.7 Verify mobile accessibility.** Test focus movement, screen-reader announcements, virtual
  keyboard obstruction, pinch zoom, touch targets, portrait/landscape, and long translated labels.

### Acceptance Checks

- Complete the same request on desktop Chromium/Firefox/WebKit and representative mobile browsers.
- Recipients can review the document and reach every required field without horizontal form scrolling.
- A dropped connection and a repeated tap cannot create a second signature; resuming shows server state.
- Successful signing followed by a failed PDF refresh still shows signing success accurately.

Likely touchpoints: RecipientSigningPage, recipientSigningService, public token endpoints, existing
viewer components, CSS, and Playwright recipient journeys.

## 5. Predictable Performance and Scale

Outcome: performance stays responsive as PDFs, request histories, and concurrent users grow, with
clear resource limits and recoverable failures.

### Implementation Sequence

- [ ] **5.1 Instrument before optimizing.** Measure upload, first-page render, field interaction,
  signing, download, token lookup, dashboard queries, queue delay, heap, browser memory, and disk usage.
  Redact document content, tokens, access codes, and private recipient data from telemetry.
- [ ] **5.2 Index workflow queries.** Replace full metadata scans with indexed token-hash lookup and
  owner/status/update-time queries using persistence suited to the supported deployment. Migrate
  existing records, support rebuild/recovery, and avoid maintaining two conflicting sources of truth.
- [ ] **5.3 Paginate dashboards and events.** Add stable cursor-based APIs, filtering, bounded
  responses, incremental UI loading, and appropriate rendering virtualization.
- [ ] **5.4 Bound document processing resources.** Reuse streaming/range access, disk-backed parsing,
  page virtualization, worker cleanup, and bounded caches. Audit anchor discovery and recipient
  downloads for whole-file buffering. Publish operation-specific limits instead of assuming every
  operation can process a 100 GiB document because upload accepts that size.
- [ ] **5.5 Strengthen job execution.** Define concurrency and queue limits, fair scheduling,
  cancellation checkpoints, admission checks for temporary disk space, and retry behavior for jobs
  that are safe to replay. Long operations expose progress without artificial completion timers.
- [ ] **5.6 Benchmark and tune hotspots.** Profile repeated parsing, hashing, copies, rendering,
  and scans. Optimize the largest measured contributors and compare before/after results.

### Proposed Targets to Confirm After Baseline

- Token lookup and dashboard responses: p95 under 300 ms at 10,000 synthetic workflows on a documented
  reference server, excluding network latency and unrelated background jobs.
- Ordinary field interactions: p95 under 100 ms on the reference desktop; record mobile separately.
- First-page rendering: propose a two-second target for the agreed small-document corpus after the
  required bytes are available; measure transfer time separately.
- Repeated tool switching and cancellation show bounded resource use, without steadily accumulating
  PDF handles, URLs, workers, or temporary files.
- Large-file stress tests establish supported limits with no process crash and actionable errors on
  quota, queue, memory, and disk exhaustion. Expand sizes only as hardware permits.

Dependencies: reconcile persistence with workstream 1 before choosing indexes or job coordination.

## 6. Useful, Reviewable Intelligence

Outcome: suggestions reduce repetitive work while users retain control of document changes and sending.

### Implementation Sequence

- [ ] **6.1 Start with deterministic assistance.** Detect existing PDF fields and common labels,
  suggest recipient/field mappings, and identify incomplete assignments using the current schema.
- [ ] **6.2 Add optional document understanding.** Reuse the engine and OCR capabilities for scanned
  documents. Preserve coordinates and source-page evidence for each suggestion.
- [ ] **6.3 Build a review interface.** Preview proposed changes, allow per-item accept/edit/reject,
  mark uncertain suggestions, and apply accepted changes through the same undoable authoring actions.
- [ ] **6.4 Add contextual next actions.** Suggest actions such as completing a missing field or
  reviewing an unsigned revision based on current state and available tools. Avoid generic prompts.
- [ ] **6.5 Define data and execution boundaries.** Make remote processing optional and explicit,
  respect deployment policies, treat document text as untrusted input, and prevent extracted content
  from authorizing signing, sending, or other external actions.
- [ ] **6.6 Evaluate on a held-out corpus.** Measure field detection precision/recall, placement
  accuracy, correction time, inference latency, and processing cost against manual authoring.

### Acceptance Checks

- Suggestions never sign or send automatically; users can inspect their source and undo accepted edits.
- Proposed initial quality target: at least 90% precision for high-confidence field suggestions on
  the agreed corpus, with recall and unsupported cases published alongside it.
- Representative users prepare the same document faster than the measured manual baseline, without
  increased missed-required-field errors. Local-only deployments retain a usable workflow.

Dependencies: stable authoring schema, geometry, history, and validation from workstreams 2 and 3.

## 7. Consistent Visual Identity and Interaction

Outcome: the product feels coherent, readable, and purpose-built across tools, rather than a collection
of independently styled screens.

### Implementation Sequence

- [ ] **7.1 Audit real screens.** Capture the workspace, file list, viewer, tool settings, dashboard,
  signing journey, dialogs, loading states, errors, and empty states at desktop/mobile widths.
- [ ] **7.2 Consolidate existing design tokens.** Standardize type scale, spacing, surfaces, borders,
  focus rings, density, semantic colors, and motion through the existing Mantine/theme system.
- [ ] **7.3 Standardize common controls.** Reuse the installed icon system, toolbar dimensions,
  button hierarchy, menus, tables, field inspectors, confirmations, and feedback patterns.
- [ ] **7.4 Improve layout and hierarchy.** Keep documents prominent, settings compact, navigation
  predictable, and dashboards easy to scan. Establish responsive behavior for side panels and toolbars.
- [ ] **7.5 Complete feedback states.** Provide accurate progress, stable loading layouts, useful
  empty states, specific recoverable errors, and restrained success feedback. Respect reduced motion.
- [ ] **7.6 Validate with users.** Observe first-time and repeat users completing the same three
  baseline journeys. Record completion, time, misclicks, uncertainty, and error recovery; revise the
  highest-friction interactions before rolling the patterns out to remaining tools.

### Acceptance Checks

- No clipped controls, unreadable labels, or unintended overlaps at supported widths and 200% zoom.
- Focus, selected, disabled, error, loading, and success states are distinct and consistent.
- Semantics do not depend on color alone; long source labels and representative RTL layouts remain usable.
- Users can locate the current document, next action, and operation result without assistance.

Dependencies: audit/design can begin early; broad rollout follows stable workspace and authoring flows.

## 8. Demonstrated Production Readiness

Outcome: releases have reproducible evidence of behavior, performance, compatibility, recovery, and
operability, with external dependencies clearly identified.

### Implementation Sequence

- [x] **8.1 Repair the PAdES test fixture.** `PadesLtvServiceTest` generates its signer certificate
  at runtime (`831801482`); its three tests pass.
- [x] **8.1b Repair the shared certificate fixtures.** `951a79271` deletes the expired
  `app/core/src/test/resources/certs/` fixtures and adds `TestSigningCertificate`, which generates a
  key pair per test and exports PKCS#12/PFX, JKS, encrypted PKCS#8 PEM, PEM/CRT/CER and DER with a
  validity window anchored to the test clock. Before the change 15 of 19 tests in
  `CertSignControllerTest` and `RemoveCertSignControllerTest` failed with
  `CertificateExpiredException`; after it `./gradlew :stirling-pdf:test --tests '*CertSignControllerTest'
  --tests '*RemoveCertSignControllerTest' --tests '*SigningTrustStoreServiceTest' --tests
  '*PadesLtvServiceTest'` passes 26 tests (18 + 3 + 2 + 3), including new explicit expired and
  not-yet-valid rejection cases. No production validity check was changed.
- [ ] **8.2 Add browser workflow gates.** Cover sender draft -> delivery -> recipient authentication
  -> field completion -> routing -> final PDF/evidence, plus cancellation, expiry, and failures.
  Use deterministic local provider doubles for CI and separate controlled real-provider tests.
- [ ] **8.3 Add accessibility verification.** Combine automated checks with keyboard and screen-reader
  exercises. Assess applicable WCAG 2.2 AA criteria and record manual results; do not claim conformance
  from an automated scan alone.
- [ ] **8.4 Establish PDF interoperability evidence.** Exercise enabled PAdES profiles, RSA/ECDSA,
  existing fields, multiple signatures, timestamps, revocation, and trust-path failures with independent
  validators. Record validator versions and trust settings; use synthetic, nonconfidential documents.
- [ ] **8.5 Validate security boundaries.** Cover cross-owner access, token lifetime/rotation,
  authentication throttling, uploads, SSRF, trusted proxy handling, secrets in logs, evidence integrity,
  and destructive-operation confirmation. Apply findings to the reconciled implementation.
- [ ] **8.6 Run scale and recovery exercises.** Combine parallel recipients, worker restarts,
  interrupted writes, provider outages, disk/quota exhaustion, backup restore, and migration upgrades.
  Validate observable document and workflow outcomes, not merely HTTP status codes.
- [ ] **8.7 Wire evidence into CI and releases.** Run fast contract/unit checks for relevant changes,
  browser journeys in integration CI, and scheduled performance/provider/interoperability checks where
  supported. Store reports/traces as artifacts and gate promotion on required results.
- [ ] **8.8 Complete operator documentation.** Document setup, provider configuration, supported
  topology, capacity, retention, backup/restore, migrations, rollback constraints, alerts, and incident
  procedures. Identify who owns each external acceptance gate.

### Acceptance Checks

- Every applicable row in `docs/signing-release-gates.md` links to a result for the candidate revision.
- Required checks pass without hidden skipped scenarios; unavailable external gates remain pending.
- A clean deployment can complete the main journeys, recover from the tested failure scenarios,
  and restore a backup following the documented procedure.

## Delivery Order and Dependencies

1. **Baseline:** verify the merged signing series against this backlog, produce the gap list,
   reproduce current failures, and capture user journeys.
2. **Reliability foundation:** workstream 1 plus test-fixture repair, instrumentation, and persistence
   decisions from workstreams 5 and 8.
3. **Workspace foundation:** workstream 2, query indexing/pagination, and the visual audit/token work.
4. **Precision and recipient experience:** workstreams 3 and 4; apply shared visual patterns as these
   experiences mature. Add browser acceptance tests with each increment.
5. **Measured optimization:** complete workstream 5 using before/after benchmarks and operational limits.
6. **Intelligent assistance:** workstream 6 after authoring, history, and validation contracts stabilize.
7. **Release qualification:** finish workstreams 7 and 8, publish evidence, and resolve all required gates.

Accessibility, security, translation coverage, and performance checks accompany each phase rather than
being postponed until release. Visual design work can proceed alongside backend reliability work.
Estimate effort after Phase 0; unlocated signing changes and deployment topology materially affect scope.

## Delivery Rules

- Each logical increment includes implementation, focused verification, relevant documentation, and a
  clear commit. Follow the user's standing commit/push preference when implementation resumes.
- Use existing FileContext, tool hooks, layer resolution, UI libraries, and job APIs. Use `@app/*`
  imports and source translation changes in `en-GB` only.
- Do not commit local diagnostic folders or failed-test marker files. `.codex-logs/` and
  `testing/.failed_tests` are listed in `.gitignore`; add new diagnostic paths there as they appear.
- Record schema/API changes and migration/rollback behavior before rollout. Version incompatible
  contracts so API, automation, MCP, and n8n consumers remain compatible.
- Mutating e-signature actions (`send`, `sign`, `decline`, `cancel`) carry optional
  `expectedWorkflowRevision` and `idempotencyKey` fields (since `006ef3ff9`); new mutating endpoints
  must accept both, and conflicts must return 409 with a stable `code` property rather than a message
  change. Request views expose `workflowRevision`. Workflow metadata stays at model version 1: the
  added `workflowRevision` and `completedActions` fields default when absent, and a rollback to an
  older build silently drops stored idempotency records on its next save (retries are then treated as
  new actions and rejected by state checks).
- Measure proposed performance/quality targets on the documented baseline before treating them as
  guarantees. Do not declare a workstream complete from implementation presence alone.

## Delivery Ledger

2026-10-23 increment (`006ef3ff9`): items 1.2 and 1.3 for the recipient signing path, and three of
the four 1.1 reproduction scenarios. Backend: `./gradlew :stirling-pdf:test --tests '*ESignature*'
--tests '*SigningOtp*'` plus `GlobalExceptionHandlerTest` ran 50 tests, 0 failures (17 workflow,
6 OTP, 4 concurrency, 8 idempotency/locking, 3 transition, 5 template, 2 webhook, 2 migration, 1 PDF,
2 handler). The baseline run before the change failed 3 of the 4 concurrency tests. Frontend: core
typecheck, 13 recipient-page/service/dashboard tests, and ESLint on changed files pass. Also fixed in
passing: `ResponseStatusException` from the signing services was previously rendered as a generic
500 by the global handler; it now keeps its status and exposes a `code`. Not established: lock
enforcement on real shared storage, live-provider behaviour, and the reminder-worker scenario.

2026-10-23 review: documentation only, no code change and no tests run. Refreshed the baseline against
`8d350dfe9`, recorded that the 2026-08-12 signing series is merged, moved the eKYC mapping into its own
section with remaining items delegated to workstream entries, split 8.1 into the completed PAdES repair
and the pending shared-fixture repair, corrected the release-gates frontend commands from pnpm to npm,
and added the diagnostic paths to `.gitignore`. No increment landed between 2026-09-13 and this review.

2026-09-13 increment: repaired PAdES fixture (three tests passing), implemented distinct recipient
outcomes and required-field navigation, added public recipient routing to proprietary/SaaS layers,
and preserved credit fallback values explicitly. Five recipient component tests, translation coverage,
all frontend typechecks, ESLint, and two Chromium browser checks (1440px/390px) pass. Browser checks
use mocked APIs and do not establish live email/KMS behavior. Remaining workstream tasks stay pending.

| Workstream | Current status | Implementation revision | Acceptance evidence | Next action |
| --- | --- | --- | --- | --- |
| Baseline | Signing series located in `main`; gap list produced (`docs/signing-gap-list.md`: 53 items, 1 present, 34 partial, 16 absent, 2 needs verification); Phase 0 still open | `8d350dfe9` | Series `9cd779981`..`032af038d` verified present 2026-10-23. Targeted backend run: 82 tests, 16 failed (15 `CertificateExpiredException` from the expired shared fixtures, since replaced by runtime generation in `951a79271`, plus 1 unattributed assertion); the stated Gradle command cannot run from the repo root on Windows. Core typecheck passes after `generate-icons`. | Finish the remaining Phase 0 items (journeys, corpus, topology, estimates) |
| 1. Signing reliability | 1.2 and 1.3 implemented; 1.1 three of four scenarios; 1.4-1.7 pending | `006ef3ff9` | 50 backend tests (4 concurrency, 8 idempotency/locking, 3 transition); 13 frontend tests | Reminder-worker scenario, then 1.4 recoverable publication and 1.5 durable delivery |
| 2. Unified workspace | Planned; foundations exist | Not recorded | No new acceptance run | Map existing state and history ownership |
| 3. Precise authoring | Planned; drag/resize exists | Not recorded | No new acceptance run | Establish geometry fixtures and selection contract |
| 4. Recipient experience | Outcomes and email step-up implemented | `b90965824`, `8d350dfe9` | 6 component tests; 4 mocked-API browser scenarios | Real-device and live-provider acceptance |
| 5. Performance | Measurement pending | Not recorded | No reference benchmark | Define corpus, hardware, and instrumentation |
| 6. Intelligence | Planned | Not recorded | No evaluation run | Define deterministic suggestion baseline |
| 7. Visual consistency | Audit pending | Not recorded | Source review only | Capture representative screens and journeys |
| 8. Production readiness | Incomplete evidence; certificate fixtures replaced by runtime generation (8.1, 8.1b) | `831801482`, `951a79271`, `8d350dfe9` | 26 signing tests (18 CertSign, 3 RemoveCertSign, 2 trust store, 3 PAdES); 23 OTP/workflow tests | Concurrency, provider, recovery, and interoperability gates |

### eKYC Alignment Increment (2026-09-13)

- Completed: optional sender-selected email OTP, explicit consent before code delivery, review/code/
  sign recipient flow, expiry and resend controls, and persisted one-use challenge verification.
- Challenge binding includes the server-computed document hash, revision, field schema, recipient,
  consent, signature input, and submitted field values. Challenge storage follows request retention.
- Verified: 6 challenge tests and 17 workflow tests pass; four mocked-API browser scenarios cover
  email-link/email-code signing at 1440px and 390px. All frontend layer typechecks and changed-file
  ESLint pass. These checks do not establish real-device, live-provider, or production acceptance.
- Still required: serialize complete workflow/PDF mutations, seal recipient revisions through the
  configured KMS/certificate adapter, verify the resulting PDF cryptographically, add durable delivery
  and authentication audit events, and exercise live-provider failure/recovery scenarios.
- Email OTP proves access to the recipient mailbox, not verified legal identity or QES status. The
  eKYC reference flow is adapted to Stirling's providers; no eKYC credentials or deployment data were
  copied. The eight workstreams above remain incomplete until their acceptance checks are satisfied.

### Transaction and KMS Increment (2026-11-30)

- `315c26a8dc`: immutable recipient PDF revisions, published by atomic metadata replacement under
  the existing request lock. Rendering and metadata-failure tests preserve the previously published
  document; concurrency and idempotency tests inspect the committed revision.
- Added opt-in `security.signing.workflowSeal` using the existing remote KMS digest-signing adapter.
  Only successful email OTP consumption permits the seal call. The CMS signature is verified against
  the server-owned certificate before the staged PDF can be published.
- Added actual-PDF signature verification tests for successive seals, invalid remote signatures,
  disabled/missing configuration, and workflow rollback with consumed OTP after provider failure.
- Verification: 70 targeted backend tests pass with no skips across workflow, OTP, concurrency,
  idempotency, KMS adapter/sealing, certificate controller, and PAdES suites. Compilation and formatting
  pass. This targeted run remains below repository-wide coverage thresholds; no live provider or
  full application/browser release qualification was performed for this backend increment.
- Remaining acceptance: live n8n/KMS bridge configuration, target-reader interoperability, certificate
  trust/revocation policy, operational retention sizing, and outage/power-loss recovery exercises.
  This implementation is an organizational seal, not a claim of recipient identity or QES status.
