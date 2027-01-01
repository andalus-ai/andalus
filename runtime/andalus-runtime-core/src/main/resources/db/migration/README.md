# Runtime database migrations

Apply the SQL files in this directory with the deployment's chosen migration
runner before enabling the corresponding runtime feature.

## Durable admitted-feedback ledger

Apply both migrations in order:

- `V20261102_01__feedback_evidence_reservations.sql`
- `V20261102_02__admitted_feedback_ledger.sql`

The second migration creates `andalus_admitted_feedback`, a typed provenance
record for each accepted human-feedback signal. The evidence-reference rows
remain normalized in `andalus_feedback_evidence`. Runtime admission writes the
signal record and its complete evidence reservation in one JDBC transaction;
a failure in either insert rolls back both. Exact retries with the same signal
payload and evidence batch are idempotent; changed payloads or reused evidence
are rejected.

Only bounded, typed provenance is stored: signal ID/type, source, execution,
polarity, optional turn/goal/task/evaluation references, timestamp, and
normalized evidence references. The arbitrary `LearningSignal.metadata` map
is intentionally excluded. `JdbcAdmittedFeedbackLedger.findAll()` recovers
signals in deterministic timestamp/ID order after adapter or process restart.

## Advisory aggregation snapshots

Apply `V20261102_03__feedback_aggregation_snapshots.sql` after the two
admitted-feedback migrations. It creates an append-only snapshot header and a
normalized item table for signal IDs, sources, evidence references, and
aggregation reasons.

`FeedbackAggregationRecoveryService.aggregateAndSnapshot(...)` rebuilds the
advisory result from the current durable ledger and appends a snapshot in one
transaction. `history(subject)` reads prior snapshots for the exact typed
subject. Each snapshot stores the outcome, weighted totals and ratios, counts,
trust/aggregation/corroboration fingerprints, contributing and considered
signal IDs, sources, evidence references, reasons, and creation timestamp.
Repeated evaluations create separate history entries; they do not overwrite
earlier conclusions. History is ordered by creation time, with snapshot ID as
a stable tie-breaker for entries created within the same millisecond.

`FeedbackAggregationRecoveryService.analyzeTrend(subject)` compares the two
newest snapshots for that exact typed subject. It reports outcome transitions,
positive/negative ratio and weight deltas, source/evidence-count deltas, and
added or removed contributing signal IDs. A positive-consensus reversal is
reported as a regression; a transition to conflicted evidence is reported as
emerging disagreement. Insufficient evidence is explicitly inconclusive, not a
regression. A configurable positive-ratio drop threshold is available for
successive positive-consensus snapshots. Trend analysis is deterministic and
advisory; it does not persist a second derived record or change production
behavior.

`FeedbackAggregationRecoveryService.reviewTrend(subject, policy)` evaluates
the latest trend against explicit review guardrails. The conservative defaults
require at least two distinct sources and two evidence references. Regression,
emerging disagreement, removed contributing signals, and configured source or
evidence count decreases can require human review. Below-minimum evidence and
insufficient history return INCONCLUSIVE rather than NO_REVIEW_REQUIRED.
Assessments include stable reason codes and the baseline/current snapshot IDs.
The assessment is computed from immutable history and is not itself persisted;
callers own any human-review workflow and its audit trail. No notification,
ticket, training, routing, promotion, or deployment is triggered.

Snapshots are audit records, not commands. They do not trigger training,
routing changes, candidate promotion, or deployment. Keep the original policy
inputs and corroboration data alongside operational change records when exact
reproduction is required; fingerprints identify policy inputs but do not
reconstruct them. The snapshot store verifies its own schema and fails closed
when the third migration is absent.

## Human feedback trend review decisions

Apply `V20261103_04__feedback_trend_review_decisions.sql` after the
aggregation snapshot migration. It creates an append-only review header and
normalized reason-code table, both linked to immutable aggregation snapshots.

Use `FeedbackTrendReviewService.record(assessment, reviewerId, disposition,
rationale)` to persist an explicit human disposition. The store verifies that
the baseline and current snapshot IDs belong to the assessment's exact typed
subject, stores the assessment decision and stable reason codes, and writes the
review header and reasons atomically. Each call appends a new review; it never
overwrites an earlier disposition. Reviewer identity and rationale are
mandatory and bounded. `history(subject)` recovers decisions in deterministic
timestamp/ID order.

Dispositions describe the human response (`ACKNOWLEDGED`, `ACCEPTED`,
`REJECTED`, or `NEEDS_MORE_EVIDENCE`); they do not approve or apply a model,
routing, policy, or deployment change. Recording a decision triggers no
notification, ticket, training, promotion, routing change, or deployment.
The review store fails closed if migration 04 is absent or a unique durable
datasource is unavailable. Apply and validate this migration with the
deployment's selected migration runner before enabling review recording.

## Proposal-specific adaptation approvals

Apply `V20261103_05__feedback_adaptation_approvals.sql` after migration 04.
It records an explicit human APPROVED or REJECTED decision for one exact
proposal ID, typed subject, source snapshot, and policy fingerprint, linked to
the persisted trend review. Approval records are append-only and retain the
reviewer, rationale, and decision timestamp.

A generic ACCEPTED trend-review disposition is not itself approval of a
learning-policy change. Use `FeedbackTrendReviewService.decideProposal(...)`
to record a separate proposal-specific decision. APPROVED can be recorded
only when the linked review is ACCEPTED and its assessment is conclusive.
`evaluateForShadow(...)` opens the gate only when the persisted approval
matches the exact proposal ID, source snapshot, policy fingerprint, subject,
and authenticated reviewer identity. The caller must obtain that identity
from a trusted security principal, not an untrusted request field.

The gate grants eligibility for shadow evaluation only. It does not authorize
production activation, routing changes, model training, candidate promotion,
or deployment. Those require separate evaluation and approval workflows.
Missing datasource or migration fails closed. Validate migration 05 against
the production database vendor and its transactional DDL behavior before use.

## Feedback evidence reservations

The first migration creates `andalus_feedback_evidence`. Its primary key on
`evidence_reference` and unique constraint on
`(signal_id, reference_order)` are correctness constraints, not merely
performance indexes: they prevent two processes from consuming the same
evidence and prevent a signal identifier from being reused with a different
ordered batch.

The runtime module deliberately does not select or bundle a migration engine.
Wire this SQL into the deployment's existing migration process and ensure it
runs before feedback admission is enabled. Do not rely on
`JdbcFeedbackEvidenceStore.initializeSchema()` in production; that method is
only a convenience bootstrap for tests and local development.

All three migrations currently use broadly supported `CREATE TABLE IF NOT EXISTS`
syntax and are exercised by H2 tests. Validate them against the production
database vendor and its supported transactional DDL behavior before rollout.

## Readiness and fail-closed behavior

The runtime publishes a MicroProfile readiness check named
`feedback-admitted-ledger`. It reports DOWN when no datasource is configured,
the database cannot be reached, or either required migration is absent.
The probe performs a read-only zero-row query; it never creates the table and
does not expose database exception details in health output.

Feedback reservation itself also fails closed: JDBC errors are surfaced as
an exception and no in-memory fallback is selected. Deployments should require
this readiness check to be UP before routing feedback-admission traffic. The
health check is an operational signal, not a replacement for deployment
ordering or caller-side error handling.

## Admission boundary

Use the runtime `FeedbackAdmissionService` as the entry point for human
feedback. It verifies both required tables, evaluates the framework trust
policy, then atomically reserves evidence and persists the admitted signal. If the
datasource is missing, ambiguous, unreachable, or the migration is absent, it rejects admission with
a bounded reason and does not create schema or select an in-memory fallback.

The service returns the framework's `AdmissionResult`; rejected trust-policy
decisions and evidence replays remain rejected by the framework contract.
Accepted feedback is recoverable from the durable ledger and only made
available as an advisory aggregation input.
This path does not train models, alter routing, promote candidates, or deploy
configuration. Callers should not bypass this service in production ingestion
paths.


## Shadow-evaluation evidence

Apply `V20261103_06__feedback_shadow_evaluation_evidence.sql` after migration 05.
It creates an append-only run header plus normalized metric and evidence
reference tables. The report captures the exact proposal, typed subject,
source snapshot, approval ID, policy fingerprint, baseline/candidate evaluator
identities, versions and configuration fingerprints, baseline/candidate model
identities and versions, dataset
identity/version/fingerprint, metric values,
directional improvement thresholds, result, timestamp, and evidence references.
Dataset contents, prompts, and arbitrary metadata are not stored.

A shadow report's status is derived from its metrics: all metrics meeting their
directional minimum improvement yields PASS; any metric missing its threshold
yields FAIL; an empty metric set is INCONCLUSIVE. Non-finite values, duplicate
metric names, duplicate evidence references, and oversized identifiers are
rejected. Metric and evidence ordering is retained for deterministic recovery.

Use `ShadowEvaluationService.record(report, authenticatedReviewerId)` to
re-check the current exact proposal approval before persisting a report.
The authenticated reviewer must come from the trusted security principal.
The JDBC store independently verifies that the approval is APPROVED, its
linked trend review is ACCEPTED and conclusive, and every proposal identity
field matches. A run ID is immutable: an exact retry is idempotent and a
changed payload under the same ID is rejected. Header, metrics, and evidence
references are written atomically.

The runtime now defines a trusted manifest boundary before execution.
Register an immutable dataset manifest for the exact dataset ID/version and
signed evaluator-artifact manifests for each exact candidate ID/version,
evaluator ID/version, and configuration fingerprint. `ShadowEvaluationService.evaluateAndRecord(...)` requires
one unambiguous `ShadowEvaluationTrustRegistry` and one unambiguous
`ShadowEvaluationManifestVerifier`. It rejects missing manifests, changed
dataset content/case count, descriptor mismatches, and failed signature or
artifact verification before invoking either evaluator.

`JdbcShadowEvaluationTrustRegistry` is the durable exact-version registry
for these manifests. Apply `V20261103_07__shadow_evaluation_trust_registry.sql`
after migration 06. Dataset identity is unique by (dataset ID, version);
evaluator artifact identity is unique by candidate ID/version, evaluator
ID/version, and configuration fingerprint. Registration is immutable and
exact retries are idempotent; a changed manifest under an existing identity
is rejected. The registry stores signer ID, signature algorithm, and an
external public-key reference, never key bytes. Revoking a signer immediately
hides all of its manifests from lookups and prevents new registrations.
Re-registering a revoked signer ID cannot reactivate it; use a new signer ID
after key rotation.

The verifier remains a security-critical SPI, not a built-in cryptographic
implementation. Production wiring must verify signatures against the
deployment-managed trust store, validate artifact bytes against the immutable
artifact digest, and attest that each supplied evaluator adapter instance was
loaded from that verified artifact. A verifier that checks metadata only is
unsafe. There is deliberately no permissive default or in-memory fallback:
without a verifier implementation, execution fails closed. Keep signing keys,
revocation policy, artifact storage, and trust-registry administration in the
deployment's security boundary. The `shadow-evaluation-trust` readiness
check reports DOWN if the registry schema or verifier bean is unavailable.

The manifest gate verifies evaluator artifacts and the actual supplied adapter
instances, but it does not independently derive the proposal policy fingerprint.
The proposal fingerprint must continue to bind the exact candidate identity,
evaluator configuration, and metric policy approved by the reviewer. PASS is
not promotion approval: no model training, policy activation, routing change,
candidate promotion, or deployment is performed. Validate migration 06
against the production database vendor and transactional DDL behavior before
rollout.


### Paired evaluator execution

`ShadowEvaluationService.evaluateAndRecord(...)` is the gated execution entry point. It verifies the persisted
proposal-specific approval and authenticated reviewer before invoking either evaluator,
then rechecks the same approval before storing the result. Callers supply separate
baseline and candidate evaluator adapters and descriptors, plus explicit candidate
identities/versions and metric-direction thresholds.

`ShadowEvaluationRunner` executes the baseline and candidate sequentially against the
same immutable `Evaluator.Dataset` instance and revision. Sequential pairing avoids overlap
between potentially stateful adapters. The harness runtime validates one correctly
identified result per case and computes aggregate metrics. Required comparison metrics
must exist on both sides; missing metrics fail the run rather than being treated as
zero or as a pass.

The proposal policy fingerprint supplied to the runner must bind the exact proposed candidate identity/version, evaluator configuration, and metric policy approved by the reviewer; do not reuse a fingerprint across materially different candidate configurations. The persisted report separately retains both model identities/versions and both evaluator configuration fingerprints for audit.

The dataset fingerprint is SHA-256 over the dataset ID/version and ordered case IDs,
inputs, expected outputs, and sorted metadata. Raw dataset contents and case-level
details are not persisted. Two content-digest evidence references are generated from
the baseline and candidate evaluation reports; they include evaluator identity/config,
case IDs, pass flags, and metrics, but exclude raw inputs, expected outputs, and
free-form result details. Keep the exact dataset revision and evaluator artifacts
available in the controlled evaluation environment if reruns are required.

This is offline evaluator orchestration, not production traffic shadowing: the supplied
adapters must be explicitly configured to invoke isolated baseline/candidate instances
and must not route through production user traffic. The runner has no router, deployment,
or promotion integration. The service does not create model instances, resolve providers,
fetch datasets, or execute arbitrary candidate code. The caller owns those trusted
provisioning boundaries and must pass an immutable, approved dataset and isolated
adapters. A PASS remains evidence only and never activates a candidate.


### Managed resolver implementations

The runtime includes `KeyStoreShadowEvaluationPublicKeyResolver`, which resolves
an exact public-key alias from a deployment-loaded Java `KeyStore`. The
application must load and protect that keystore and expose the resolver as the
single CDI bean for `ShadowEvaluationPublicKeyResolver`. The registry stores
only the alias/reference, never key material. Rotate by registering a new
signer ID and key alias, publishing manifests signed by that key, then
revoking the old signer ID. Never rebind an existing signer ID.

The runtime also includes `FileSystemShadowEvaluationArtifactResolver`. Its
root directory must be deployment-controlled and not writable by untrusted
users. References are relative paths beneath that root; absolute paths,
traversal, symlinks, non-regular files, and files larger than 512 MiB are
rejected. A deployment-provided `ShadowEvaluationArtifactLoader` receives
the exact byte array read from the artifact and must create the evaluator
from those bytes in an isolated execution boundary. The resolver returns that
same byte array for digest verification, binding the loaded evaluator to the
bytes whose SHA-256 is checked. Expose exactly one configured resolver bean
through CDI.

These implementations do not load keys from manifest-provided URLs, do not
download artifacts, and do not provide a sandbox by themselves. The deployment
owns keystore lifecycle, artifact publication/immutability, CDI producer
configuration, classloader isolation, and process/container isolation for
untrusted evaluator code. Do not mark readiness UP until those controls are
configured and tested.


## Mandatory isolated evaluator execution boundary (security hardening)

The earlier paired-evaluator and managed-resolver descriptions above are superseded for execution safety. The filesystem resolver and artifact loader must not instantiate untrusted evaluator code in the application process.

`ShadowEvaluationExecutionBoundary` is the deployment SPI for an isolated worker. It accepts signed evaluator-artifact manifests and immutable dataset/evaluation metadata, never an `Evaluator` instance. Implementations must load the artifact inside an OS-enforced container or microVM, independently verify the artifact digest in the worker, enforce CPU/memory/time/output limits, avoid inheriting application credentials, restrict network access, and terminate the complete worker process tree on timeout. A classloader, thread, or ordinary subprocess alone is not a security boundary.

The `shadow-evaluation-trust` readiness check now requires exactly one execution boundary declaring `CONTAINER` or `MICRO_VM` isolation. Missing, ambiguous, `NONE`, or `PROCESS_ONLY` implementations keep readiness DOWN. The legacy `ShadowEvaluationService.evaluateAndRecord(RunRequest, ...)` entry point is deliberately fail-closed because its request contains host-loaded evaluator instances. It will not execute them. The new SPI is a contract only at this stage; no built-in container runtime or production worker adapter is bundled. Consequently shadow evaluator execution remains disabled until a deployment provides and tests a conforming worker and the manifest verification path is refactored to verify bytes without host-side evaluator construction.


### Byte-only artifact verification (security correction)

The host-side manifest verifier now uses `ShadowEvaluationArtifactContentResolver`
and `FileSystemShadowEvaluationArtifactContentResolver`. These APIs return
artifact bytes only; they do not instantiate evaluators or load candidate
classes. The Ed25519 verifier checks the signed manifest and computes SHA-256
over the resolved bytes before any worker is asked to execute them.

The older `ShadowEvaluationArtifactResolver` / `ShadowEvaluationArtifactLoader`
API returns a host-loaded `Evaluator` and is not part of the active trust
readiness path. Do not wire it into production. The legacy verifier overload
that accepts an `Evaluator` now fails closed. Deployments must provide exactly
one byte-only content resolver and an OS-isolated execution boundary
(`CONTAINER` or `MICRO_VM`) before shadow-evaluation readiness can be UP.

The byte-only resolver is still not a complete immutable artifact store:
the configured root must be deployment-controlled and immutable during
verification. A production worker must independently verify the digest of
the bytes it receives inside its isolation boundary; host verification alone
does not attest what a worker eventually executes.


### Isolated worker wire protocol

`ShadowEvaluationWorkerProtocol` defines the version-1 binary envelope used by
the forthcoming container worker adapter. Each frame carries a magic value,
protocol version, message type, request UUID, bounded payload length, SHA-256
payload digest, and opaque payload bytes. Payloads are capped at 16 MiB;
unknown versions/types, truncation, digest mismatch, and trailing bytes are
rejected. The envelope intentionally does not deserialize application objects.

The SHA-256 field is an integrity check, **not authentication**. A production
worker transport must authenticate the endpoint (prefer mutually authenticated
local RPC or an equivalently protected container channel), correlate responses
to the request UUID, enforce independent wall-clock/resource/output limits,
and independently verify each artifact digest inside the worker before class
loading. Do not treat a plain stdin/stdout pipe or this frame digest as a
security boundary. `DockerShadowEvaluationWorkerTransport` now provides a concrete, digest-pinned Docker CLI transport primitive. It starts one container per request with no network, a read-only root filesystem, a non-root UID, all Linux capabilities dropped, `no-new-privileges`, bounded memory/CPU/PIDs/tmpfs, no host mounts, no inherited application environment, bounded request/response streams, and a wall-clock timeout that forcibly terminates the Docker client process tree. The configured Docker executable must be an absolute deployment-controlled path and the worker image must use an immutable `@sha256:` digest. The Docker daemon and its socket remain trusted deployment infrastructure.

This class is deliberately **not** registered as `ShadowEvaluationExecutionBoundary`: the versioned frame still carries opaque payload bytes, and there is not yet a reviewed typed request/response codec, worker implementation, worker-side artifact verification, or complete end-to-end attestation. The stdin/stdout channel is protected by the local Docker daemon boundary, not by the frame digest. Readiness therefore remains DOWN until a deployment supplies and tests a complete OS-isolated execution boundary.


### Typed worker payload contract

`ShadowEvaluationWorkerCodec` defines explicit version-1 binary DTOs for worker requests,
responses, and bounded failure messages. It uses length-prefixed UTF-8 strings, explicit
enum ordinals, bounded collection counts, and no Java object serialization or
polymorphic deserialization. Request payloads include the signed dataset manifest,
dataset cases, evaluator descriptors and signed artifact manifests, metric rules,
and the exact artifact bytes. Each artifact is capped at 7 MiB so the complete payload
can fit within the outer 16 MiB frame limit. Datasets are capped at 10,000 cases;
metadata/configuration maps at 256 entries; metric rules at 256.

The codec verifies dataset identity, revision, case count, and recomputed content
fingerprint against the manifest. It verifies evaluator candidate identity, version,
descriptor identity/version/configuration fingerprint, and SHA-256 artifact bytes
against each evaluator manifest before encoding and again after decoding. The
worker must additionally verify manifest signatures against its own trusted signer
registry before loading either artifact; digest verification alone does not establish
publisher authenticity. The worker must load only the exact byte arrays whose digests
were verified and must not resolve artifact references itself.

Response DTOs contain only report provenance, metrics, evidence references, and
timestamp. Failure DTOs contain a bounded code and safe message, never stack traces.
Frame helper methods correlate response/failure UUIDs with the initiating request.
These codecs are transport contracts, not a worker implementation: the execution
service remains fail-closed until a trusted worker image implements this exact
protocol and is independently tested.


### Worker-side manifest signature verification

`ShadowEvaluationWorkerManifestVerifier` is the worker-local cryptographic gate
for the typed request DTO. It verifies the dataset manifest and both evaluator
artifact manifests using Ed25519 signatures and a deployment-pinned
`ShadowEvaluationWorkerManifestVerifier.TrustStore`. The trust store is
resolved independently of request data; signer IDs, public keys, and active
trust status supplied by a request are never accepted as authority.

Before returning a verified result, the gate checks the dataset identity,
version, case count and recomputed content fingerprint; checks each evaluator
manifest against the exact candidate identity/version and descriptor
configuration fingerprint; and checks the SHA-256 digest of the exact artifact
bytes carried in the request. Unknown/revoked signers, malformed signatures,
mismatched descriptors, and changed bytes fail closed with bounded reason
codes. The verifier does not load classes or instantiate evaluators.

A worker implementation must call this verifier and stop on any rejected
result **before** invoking an artifact loader. It must then load only the
same in-memory artifact byte arrays that were verified. The trust-store
implementation and its update/revocation lifecycle remain deployment-owned;
mount trust material read-only and bind it to the immutable worker image or
another authenticated deployment control. Unit tests cover valid signatures,
unknown signers, and artifact tampering. The verifier is a worker-side primitive;
it does not itself provide a process boundary.


### Isolated worker request engine

`ShadowEvaluationWorkerEngine` implements the typed request lifecycle inside the
worker process. It accepts only an `EXECUTE_REQUEST` frame, decodes the bounded
DTO, verifies the dataset and both evaluator manifests, and only then calls the
deployment-provided `VerifiedArtifactLoader`. Both artifacts must pass signature,
descriptor and digest checks before either loader invocation. The loader receives
the exact verified byte arrays and must not resolve artifact references or fetch
additional code.

After loading, the engine invokes the existing paired `ShadowEvaluationRunner`
against the same dataset revision. It validates report provenance against the
request before encoding a correlated response frame. Decode, trust, load,
evaluation, provenance, and response-encoding failures produce bounded failure
frames without stack traces or arbitrary exception text. Malformed outer frames
that cannot be correlated are rejected exceptionally.

This is the worker-side execution core, not a deployable worker image or a
security boundary by itself. The loader implementation, pinned trust store,
container/microVM image, resource limits, timeout enforcement, process-tree
termination, and authenticated transport remain deployment responsibilities.
The engine must run only inside the OS-enforced isolation boundary; never wire
its artifact loader into the application host. The worker engine tests cover
rejection before artifact loading and successful verified paired execution.


### Worker process bootstrap and image contract

`ShadowEvaluationWorkerEntrypoint` provides the single-request process contract expected by `DockerShadowEvaluationWorkerTransport`. The container entrypoint must invoke its `main` method. It reads one bounded binary frame from stdin until EOF, resolves exactly one image-baked `BootstrapProvider` through Java `ServiceLoader`, invokes the worker engine, validates response correlation/type, and writes exactly one binary response frame to stdout. stdout is reserved exclusively for protocol bytes; diagnostics are reduced to bounded generic codes on stderr. The process accepts no command-line arguments and handles one request before exiting.

The immutable worker image must include exactly one provider registered at:

```text
META-INF/services/tech.kayys.andalus.runtime.learning.ShadowEvaluationWorkerEntrypoint$BootstrapProvider
```

The provider is trusted deployment code baked into the image, not an uploaded evaluator artifact. It must construct the worker-local Ed25519 verifier using a read-only trust bundle independent of request data, and a `VerifiedArtifactLoader` that loads only the exact byte arrays passed by the engine after verification. It must not fetch artifact references, inherit application credentials, or share mutable application state.

The worker image build/release pipeline remains deployment-owned: pin the base image and final image by digest, include only required runtime dependencies, run as the unprivileged UID expected by the Docker transport, provide no network or writable root filesystem, and publish the final immutable image digest to the runtime configuration. The transport uses `--pull=never`; the image must already be present on the worker host. Do not register a `ShadowEvaluationExecutionBoundary` or report readiness UP until a concrete adapter invokes this entrypoint, tests the exact image/protocol end to end, and demonstrates OS-enforced isolation and worker-local signature verification.


### Docker-backed execution boundary adapter

`DockerShadowEvaluationExecutionBoundary` connects the manifest-based execution SPI to the Docker transport and typed worker protocol. It advertises `CONTAINER` only when a unique manifest verifier, exact-version trust registry, byte-only artifact resolver, executable absolute Docker binary, digest-pinned worker image, and valid resource limits are configured. Otherwise it reports `NONE` and rejects execution.

Before transport, the adapter resolves the exact dataset manifest and exact evaluator manifests from the trust registry, verifies their signatures, verifies dataset contents, reads bounded artifact bytes, and recomputes each artifact digest over the exact bytes sent to the worker. It never loads evaluator classes in the application process. The worker independently repeats signature/digest verification before loading either artifact. Successful responses are correlated by UUID, decoded through the strict DTO codec, and checked against request provenance. Worker failure frames are reduced to bounded failure codes; no report is accepted on mismatch.

Configuration keys: `andalus.shadow-worker.docker-executable`, `andalus.shadow-worker.image`, `andalus.shadow-worker.timeout-seconds`, `andalus.shadow-worker.memory-mib`, `andalus.shadow-worker.cpus`, `andalus.shadow-worker.pids`, `andalus.shadow-worker.tmpfs-mib`, and `andalus.shadow-worker.max-stderr-bytes`, `andalus.shadow-worker.image-validated`, and `andalus.shadow-worker.daemon-validated`. The last two default to `false`; set them to `true` only after validating the exact immutable worker image/bootstrap end-to-end and reviewing the Docker daemon/socket and host policy. They are explicit deployment attestations, not automatic health probes. The image must already exist locally because the transport uses `--pull=never`. This adapter does not build/publish the worker image or provision its image-baked `BootstrapProvider` and trust bundle. A deployment must validate the Docker daemon/socket as trusted infrastructure and run end-to-end tests against the exact immutable image before enabling readiness or production use. No routing, training, promotion, or deployment action is performed.


### Image-baked worker bootstrap implementation

The runtime now includes `DefaultShadowEvaluationWorkerBootstrapProvider`, registered through the exact
`META-INF/services/tech.kayys.andalus.runtime.learning.ShadowEvaluationWorkerEntrypoint$BootstrapProvider`
service descriptor. It constructs the worker-local manifest verifier, one-request engine, paired
runner, and verified-byte artifact loader. It reads trust material from
`ANDALUS_SHADOW_TRUST_DIRECTORY`, defaulting to `/opt/andalus/trust`.

The trust bundle is a UTF-8 file named `trusted-signers.ed25519` in that directory. Each non-comment
line is `signerId=base64(X.509 SubjectPublicKeyInfo Ed25519 public key)`. Duplicate signer IDs,
unknown formats, symlinked bundle files, empty bundles, oversized files, and invalid keys are
rejected. The bundle is loaded once at worker startup; it is not updated from request data. Bake
the bundle into the immutable image or mount it read-only from a separately authenticated
deployment control. Do not include private signing keys in the worker image.

`IsolatedJarEvaluatorLoader` accepts only the exact in-memory bytes already verified by the
worker engine. The signed evaluator descriptor configuration must include
`implementationClass`, so the class name is covered by the signed configuration fingerprint.
Artifacts must be dependency-free JARs (shade only reviewed dependencies into the artifact).
The loader rejects native libraries, service-provider declarations, multi-release JARs,
module descriptors, launch/agent metadata, unsafe ZIP paths, duplicate entries, protected
runtime packages, and excessive entry/expanded sizes. It uses a child-first classloader whose
parent exposes only JDK classes and the shared `Evaluator` API.

This classloader is defense in depth, **not a sandbox**: evaluator code can still exercise JDK
capabilities available to its process. The only acceptable production use is inside the
Docker/microVM boundary with no network, no host mounts, no inherited application credentials,
read-only root filesystem, bounded resources, and process termination on timeout. The worker
process handles one request and exits; a shutdown hook closes artifact classloaders and removes
temporary JAR files. The deployment must still build and validate the immutable worker image,
provision the read-only trust bundle, and verify the actual Docker daemon/host policy. The
configuration attestations `image-validated` and `daemon-validated` must remain false until
that validation is complete. Unit tests for trust-bundle loading and artifact rejection are
authored; they have not been executed in this environment.


### Building the worker container image

The worker image build context is `runtime/andalus-runtime-core/worker-image`. It contains a minimal
Dockerfile and `build-worker-image.sh`; generated `target/`, `lib/`, and `trust/` content is
git-ignored. The script requires:

- `JRE_IMAGE`: a Java 25 JRE reference pinned with `@sha256:<64 lowercase hex>`;
- `ANDALUS_SHADOW_TRUST_BUNDLE`: a regular, non-symlink public-key bundle in the format above;
- optional `IMAGE_TAG`: local build tag (defaults to `andalus-shadow-worker:local`).

Install the matching `andalus-framework` reactor artifacts into the builder's local Maven
repository first, then run the script from any directory:

```bash
JRE_IMAGE='registry.example/java25-jre@sha256:<verified-base-image-digest>' \
ANDALUS_SHADOW_TRUST_BUNDLE='/secure/path/trusted-signers.ed25519' \
bash runtime/andalus-runtime-core/worker-image/build-worker-image.sh
```

The script installs the runtime-core Maven reactor with tests skipped, copies runtime-scope
dependencies into the image context, stages the runtime JAR and public trust bundle, and builds
the image as UID/GID 10001. The Dockerfile has no mutable base-image default; a digest-pinned
Java 25 JRE is mandatory. The resulting local tag is **not** the immutable reference expected by
the runtime adapter. Push it to the deployment registry, resolve the registry's published
manifest digest, and set `andalus.shadow-worker.image` to that exact
`registry/repository@sha256:...` value.

This recipe is not an image validation attestation. No image has been built, pushed, or tested by
this change. Keep `andalus.shadow-worker.image-validated` and
`andalus.shadow-worker.daemon-validated` false until the exact pushed digest, trust bundle,
worker protocol, resource limits, Docker daemon/socket, and host policy have been validated in
the deployment environment.

### Worker transport process-level verification

`DockerShadowEvaluationWorkerTransportProcessTest` launches a local fake Docker executable that
uses a child JVM to exercise the real transport process lifecycle and binary framing without
requiring a Docker daemon. It covers a correlated worker failure response, malformed stdout,
non-zero worker exit, request-ID mismatch, and timeout termination. This is a process/transport
test only: it does not prove container isolation, Docker daemon policy, image integrity, or
worker artifact execution. Those remain deployment integration checks against the exact
published image digest.


## Durable execution lifecycle checkpoints

The PostgreSQL lifecycle checkpoint store is opt-in. Set the Quarkus build-time
property:

```properties
andalus.execution.checkpoint-store=postgres
```

Configure the application's named/default JDBC datasource for PostgreSQL using
the host application's normal Quarkus datasource settings. The runtime module
does not bundle a migration engine and does not create tables at startup. Apply
`V20261210_01__execution_checkpoints.sql` with the deployment's migration runner
before starting an application built with the PostgreSQL checkpoint-store
property.

The `execution-checkpoint-store` readiness check performs a read-only query
against the required table and columns. It reports DOWN when the datasource or
schema is unavailable; it never repairs schema or falls back to process-local
storage. Require this check to be UP before accepting traffic that depends on
cross-process or restart recovery.

When the property is absent or set to another value, the default
`InMemoryExecutionCheckpointStore` remains selected. It is process-local and
does not survive restarts. The PostgreSQL adapter is selected for the lifecycle
`ExecutionCheckpointStore`; the legacy AgentContext `CheckpointStore` remains
a separate compatibility path and is consulted on resume only when no lifecycle
checkpoint exists.

The database-generated `checkpoint_order` defines latest/history order across
runtime instances. `created_at` is retained as checkpoint metadata, not used
to infer append order. Checkpoint rows are append-only until the execution is
explicitly deleted. Validate the migration and readiness probe against the
production PostgreSQL version and deployment migration process before rollout.


## Durable tenant-scoped execution event ledger

The PostgreSQL event ledger is opt-in. Set the Quarkus build-time property:

```properties
andalus.execution.event-ledger=postgres
```

Apply `V20270101_01__tenant_scoped_execution_event_ledger.sql` with the deployment's migration runner before starting the application. The runtime does not create or repair this schema. The `execution-event-ledger` readiness check performs a read-only schema query and remains DOWN when the table is unavailable. The in-memory ledger remains the default when the property is absent; it is process-local and not durable.

The PostgreSQL adapter scopes every query and mutation by tenant and execution. It serializes writes for an execution with a transaction-scoped PostgreSQL advisory lock, then uses the database identity column as the append-order cursor. Caller-supplied event sequence values are retained as event metadata, not used to order persisted history. Event IDs are idempotency keys: an exact replay is accepted, while reuse with different event content is rejected. Payloads are stored as JSONB. The adapter refuses to take ownership of a connection already participating in a host-managed transaction.

This ledger is a durable event sink, not yet an atomic transaction with the runtime's in-memory state transition or checkpoint write. A process failure can therefore leave a committed lifecycle mutation without its corresponding event, or vice versa. Do not treat it as a complete transactional outbox or enable REST history/recovery solely because this adapter is configured. Validate PostgreSQL migration, concurrency, backup/retention, and readiness behavior in the deployment environment before production use.
