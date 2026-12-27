# Runtime plugin artifact lifecycle audit (N1.17)

## Scope

This audit traces the current external-JAR path before adding artifact trust,
durable installation, or restart recovery. It is an evidence-based gap analysis,
not a claim that those capabilities already exist.

## Existing ownership

- Framework owns the portable plugin SPI, manifest validation, in-memory registry,
  lifecycle coordinator, RuntimePluginLoader, RuntimePluginHandle, and
  RuntimePluginManager.
- Runtime Core owns the CDI composition root and inference-provider lifecycle
  observer. It remains the host integration point; it must not introduce a
  parallel plugin loader or registry.
- The Framework PluginRegistry is process-local. DefaultPluginRegistry is an
  in-memory ConcurrentHashMap; it does not persist installation state.
- RuntimePluginManager owns loaded handles in a process-local map keyed by plugin ID.

## Current JAR admission path

RuntimePluginLoader.load(Path) currently:

1. normalizes the path and checks existence, regular-file/readability, and .jar
   extension;
2. creates a URLClassLoader with the Runtime's parent classloader;
3. discovers Plugin implementations using ServiceLoader;
4. requires exactly one implementation;
5. validates the plugin ID and manifest through DefaultManifestValidator;
6. returns a RuntimePluginHandle that owns the source path and classloader.

On failure, the loader closes the classloader and preserves close failure as a
suppressed exception.

This path does not establish artifact provenance, digest pinning, signature trust,
signer authorization, revocation, dependency compatibility, or resource limits.
A valid manifest is metadata validation, not a trust decision. JAR signature
verification by itself would also be insufficient without configured trust anchors
and signer-authorization policy.

## Installation and removal gaps

RuntimePluginManager.install(Path) loads the JAR, reserves the plugin ID in its
local handle map, and registers the plugin in the registry. It rolls back the
handle and closes the classloader if registry registration fails.

The following production guarantees are not present:

- No durable installation record, content digest, artifact origin, signer identity,
  verification-policy version, or desired enabled state is stored.
- No startup reconciliation restores installed plugins or distinguishes an
  intentionally disabled plugin from a failed restore.
- No atomic transaction spans durable inventory, registry publication, and
  lifecycle activation. A future implementation must model these as a recoverable
  state machine rather than claim a cross-resource ACID transaction.
- There is no manager-wide/per-plugin operation serialization. Concurrent install,
  enable, disable, and uninstall operations can race around the handle map,
  registry, and lifecycle manager.
- uninstall unloads the plugin, unregisters it, removes the handle from the
  manager map, and then closes the handle. If close fails, the manager has already
  discarded its retryable ownership record.
- RuntimePluginHandle.close() delegates to the classloader but has no explicit
  idempotent close state or observable close status.
- The separate legacy ClassLoaderPluginLoader also creates URL classloaders but
  does not retain or close them. It must not be treated as the supported dynamic
  installation path; migration/deprecation needs a consumer audit before removal.
- The older runtime/andalus-runtime PluginClassLoader is a separate legacy
  implementation and must not be conflated with the Runtime Core Framework loader.

## Required target lifecycle

The target should be implemented in small, verifiable slices:

1. **Admission and trust** — immutable artifact identity (SHA-256 digest), bounded
   JAR inspection, configured trust anchors, signer authorization, revocation and
   policy version. Reject unsigned/untrusted artifacts in production profiles.
   Development trust bypass must be an explicit profile and auditable.
2. **Dependency and compatibility preflight** — validate plugin ID/version,
   Andalus API compatibility, dependency ranges, duplicate capabilities, and
   dependency cycles before registry publication.
3. **Installation state machine** — durable states such as STAGED, VERIFIED,
   INSTALLED, ENABLING, ENABLED, DISABLING, DISABLED, UNINSTALLING, FAILED,
   and CLEANUP_PENDING. Persist intent and outcome with optimistic versioning
   or an equivalent compare-and-set boundary.
4. **Recovery** — on startup, reconcile durable intent with registry/lifecycle
   reality. Never auto-enable a plugin unless durable policy explicitly requests
   it and the artifact still passes the current trust policy.
5. **Resource ownership** — retain the artifact, classloader, registry identity,
   and cleanup record until plugin stop and classloader close both succeed.
   Failed cleanup remains visible and retryable; never lose the only handle to a
   live classloader.
6. **Operations and audit** — authorize install/enable/disable/uninstall at the
   host boundary, propagate tenant/actor identity where applicable, record
   artifact digest and policy decision, and make retries idempotent.

## Transaction and failure semantics

A filesystem move, database write, registry mutation, plugin callback, and
classloader close cannot be made one ACID transaction. Use a durable operation
record/outbox-style state machine:

- stage and verify immutable bytes before publishing an installation;
- persist the operation intent and artifact identity;
- perform the registry/lifecycle side effect idempotently;
- persist each completed phase with a monotonic revision;
- reconcile incomplete phases after restart;
- retain cleanup ownership until resource teardown is confirmed.

Do not delete or overwrite an artifact that is still referenced by an active or
cleanup-pending installation. Do not close a classloader while provider calls,
plugin extensions, threads, or other owned resources may still be active.

## Immediate implementation sequence

- N1.17: establish this audit and guardrails; inspect all current loader consumers
  and the supported deployment/profile model.
- N1.18: define Framework-owned portable artifact identity, verification result,
  trust-policy and installation-store contracts; do not add cryptographic policy
  or database dependencies to Framework.
- N1.19: implement Runtime artifact verification and immutable staging, with
  production fail-closed behavior and explicit development policy.
- N1.20: implement durable Runtime installation state and recovery.
- N1.21: serialize per-plugin operations, make cleanup retryable, and add
  failure-injection plus end-to-end JAR lifecycle tests.

## Verification status

The latest observed root CI run for commit
e2f747a3e4cb7883e921f3a941821305d5ef1a9d failed before the Framework + Runtime
Maven reactor step: the independent shadow-worker protocol verification step
failed, so the Maven reactor tests were skipped. The GitHub Packages build also
failed, and Javadoc publication failed while publishing Framework schema contracts
to Maven Local. The available job summaries identify the failed steps but do not
establish their underlying causes. No passing build or test result is claimed for
N1.16 or this audit.
