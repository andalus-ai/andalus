# Jakarta Agentic AI integration audit and roadmap

**Status:** accepted architectural direction; workflow-scope and build-time discovery verified on main; synthetic trigger observer increment under verification in PR  
**Date:** 2027-01-01  
**Target:** `andalus-ai/andalus`  
**Baseline inspected:** `main` at `30c5cd75b4549b85c60213bcadee8b6097764a96`  
**Java / Quarkus baseline:** Java 25 / Quarkus 4.0.2.1

## 1. Decision

Andalus will support Jakarta Agentic AI as an optional, first-class programming model and compatibility extension.

The Jakarta API is not a replacement for Andalus native agent APIs, and it must not become a dependency of the portable Framework or the default Runtime distribution.

The integration direction is:

- Jakarta Agentic AI defines the developer-facing CDI agent programming model.
- The Andalus Jakarta extension implements the Jakarta lifecycle and CDI integration on the supported Quarkus runtime.
- Andalus remains responsible for platform capabilities such as model/provider access, context, memory, tools, security, policy, tenant isolation, execution identity, observability and governance.
- Gamelan remains an optional external workflow engine. The Jakarta 1.0 annotated lifecycle must not create a second general-purpose workflow engine or require Gamelan.
- Aqli remains an optional inference backend and is not part of the Jakarta API contract.
- Native Andalus APIs remain supported independently.

This document records the source-backed findings and implementation plan. It does not claim that the Jakarta API is implemented or TCK-compatible.

## 2. Specification baseline

The official Jakarta Agentic AI 1.0.0-RC1 API/specification/TCK was published on 2026-12-22 and is explicitly marked **Draft**. The official project page describes 1.0 as an intentionally minimal initial release. Pin the exact RC version used by the integration and isolate it so that a future final release or later RC can be adopted deliberately.

Current Maven coordinates:

- `jakarta.agentic-ai:jakarta.agentic-ai-api:1.0.0-RC1`
- `jakarta.agentic-ai:jakarta.agentic-ai-tck:1.0.0-RC1`

Specification reference: https://jakarta.ee/specifications/agentic-ai/1.0/jakarta-agentic-ai-1.0.0-RC1.html  
Project and release page: https://jakarta.ee/specifications/agentic-ai/1.0/

The 1.0 programming model currently includes:

- `@Agent` as a CDI stereotype; exactly one per agent class.
- `@Trigger`; exactly one trigger method per agent class in 1.0, invoked by CDI events.
- Zero or more `@Decision` and `@Action` methods.
- Zero or one `@Outcome` method.
- Zero or more `@OnException` methods.
- `@WorkflowScoped` as the default agent scope, with `@ApplicationScoped` also supported.
- A workflow-local context and a CDI-injected `jakarta.ai.agent.LargeLanguageModel` facade.

Important normative behavior to implement and test:

1. The annotated phases execute sequentially. Decisions and actions may be intermixed.
2. Ordering is `@Priority`, then explicit `order`, then source declaration order. If any decision/action declares an explicit order, all decision/action methods in that agent must do so.
3. A decision may return boolean, the specification's `Result` record, or a domain object; its result controls continuation and may enter workflow state.
4. Trigger/action methods may return void or a domain object; `@Outcome` and `@OnException` methods return void.
5. Parameter resolution order is trigger event, latest matching earlier phase result, `LargeLanguageModel`, exception (first parameter for `@OnException`), then CDI injection.
6. Jakarta Validation constraints are applied before lifecycle method invocation.
7. Exception handlers use the most-specific matching exception type. A handler that returns normally allows the workflow to continue; a handler that throws stops execution. Handler failures are not handled recursively.
8. Inherited phase methods participate according to the specification's override rules.
9. `@ApplicationScoped` agent instances may serve concurrent workflows. Workflow state and LLM conversational state must remain isolated per workflow.
10. The LLM facade uses Jakarta JSON Binding for prompt parameter conversion and typed response conversion. `unwrap()` must expose supported underlying provider APIs without making those APIs mandatory.

The programmatic/dynamic workflow API, additional trigger sources, standardized LLM provider configuration and richer flow-control features are future directions, not 1.0 behavior. Do not implement them as if they were part of the RC1 contract.

## 3. Repository evidence

### 3.1 Existing Framework and Runtime boundaries

The root Maven reactor is the canonical build and publication source. Framework and Runtime are logical layers in this monorepo.

Inspected source and POMs show:

- `framework/andalus-agent` owns the native `tech.kayys.andalus.agent.Agent` interface. It is a conversation-oriented imperative API (`send`, memory, provider, model ID and tools), not the Jakarta annotation model.
- `framework/andalus-core` owns `tech.kayys.andalus.core.AgentDefinition`, a declarative definition with identity, capabilities, tools, skills, workflow, memory, knowledge, planner, reasoner and model references. It is not a CDI agent class.
- `framework/andalus-execution-api` owns portable invocation/lifecycle contracts.
- `framework/andalus-workflow` owns a separate portable workflow SPI.
- `runtime/andalus-runtime-core` is already in the root reactor, uses Quarkus Arc/CDI, and owns the concrete Runtime execution composition.
- `runtime/andalus-runtime-core` currently creates `DefaultAgentExecution` through `AgentExecutionService`. `DefaultAgentExecution` runs the Andalus ReAct loop from an `AgentDefinition`. This is not the Jakarta annotated-phase lifecycle and must not be presented as such.
- `runtime/andalus-workflow-runtime` exposes a backend-neutral `AgentWorkflowService` over the Framework `WorkflowBackend` SPI.
- `runtime/andalus-workflow-runtime` also contains `AgentGamelanService`, documented as a legacy compatibility bridge. It uses Gamelan SDK types directly and is not the neutral workflow contract.
- Runtime Core already has a Quarkus CDI composition and an optional inference-provider bridge dependency.

### 3.2 Inference and LLM boundary

A deeper source trace identified the current canonical asynchronous dispatch seam:

- `framework/andalus-harness` owns `InferenceRuntime.execute(InferenceRequest)`, returning `CompletionStage<InferenceResult>`.
- `InferenceRequest` carries an `InferencePlan` and `InferenceInput`.
- `InferencePlan` requires an explicit model ID and may carry an explicit provider ID, matched capabilities, constraints and metadata.
- `framework/andalus-inference-provider-bridge-quarkus` provides an application-scoped `DefaultInferenceRuntime` and an `InferenceRuntime`-typed CDI alias resolving to the same dispatch instance.
- The Quarkus producer composes discovered inference providers and excludes exact plugin-owned instances from global CDI composition.

The inspected Framework `Provider` contract separately exposes normalized streaming chat via `streamChat` / `streamChatCancellable`; it is not the Jakarta `LargeLanguageModel.query(...)` contract. The existing `ModelRouter` also routes using an `AgentRequest` and `AgentDefinition`, so it must not be called by fabricating an `AgentDefinition` for a Jakarta CDI bean.

**Decision:** `InferenceRuntime` is the preferred dispatch boundary for the Jakarta LLM adapter, subject to resolving a real model/provider plan through Andalus's existing model-orchestration policy. Do not bypass policy, provider health, plugin ownership, usage reporting or explicit provider/model selection by injecting an arbitrary `Provider`.

There are two concrete gaps to resolve before claiming the LLM facade is compatible:

1. **Plan selection:** `InferenceRuntime` executes an already planned request; it does not select a default model. The Jakarta implementation's provider/model configuration is implementation-specific in RC1, so Andalus must resolve it through explicit configuration and existing routing/policy services. An absent or ambiguous model/provider must fail clearly rather than inventing a default.
2. **Conversation representation:** Jakarta requires successive `LargeLanguageModel.query(...)` calls to retain conversational state per workflow. The current `InferenceInput` is a generic content/parameters value, and the inspected `AndalusInferenceProviderAdapter` maps a string to one user message or a map to a system instruction plus one serialized user message. It does not yet prove preservation of a role-tagged multi-turn transcript. Do not flatten a multi-turn transcript or store it on an `@ApplicationScoped` bean. Define and test an explicit conversation-to-inference mapping that preserves workflow isolation and message semantics.

The Jakarta extension must use JSON-B for the specification's prompt parameter and typed response conversion. The existing inference-provider bridge uses Jackson internally; do not silently substitute Jackson behavior for the Jakarta JSON-B contract. The extension can serialize the prompt/context through JSON-B at its boundary, but response conversion and multi-turn semantics still require explicit tests.

### 3.3 Dependency evidence

The root parent currently declares Java 25 and Quarkus 4.0.2.1.

The Runtime Core POM already declares:

- `jakarta.enterprise:jakarta.enterprise.cdi-api` with `provided` scope;
- `io.quarkus:quarkus-arc`;
- the Framework execution, agent, provider, plugin and inference bridge contracts/adapters.

The inspected `framework/andalus-agent`, `framework/andalus-execution-api`, `framework/andalus-workflow` and `framework/andalus-core` POMs do not declare Jakarta Agentic AI. Keep it that way: no Jakarta Agentic AI API or Quarkus dependency belongs in portable Framework contracts.

## 4. Quarkus-specific implementation constraint

Quarkus ArC is build-time oriented and does **not** support CDI Portable Extensions. A Jakarta implementation that assumes `jakarta.enterprise.inject.spi.Extension` / portable lifecycle events will not work as a Quarkus 4 integration strategy.

The Quarkus 4 CDI integration guide documents the supported alternatives:

- Quarkus-specific build-time extension APIs;
- CDI Build Compatible Extensions where appropriate;
- `ContextRegistrationPhaseBuildItem` plus `CustomScopeBuildItem` for registering a custom CDI context;
- `ObserverRegistrationPhaseBuildItem` / synthetic observers or generated bridge beans for trigger-event dispatch;
- build-time bean discovery and validation using Jandex/ArC build items.

Official reference: https://quarkus.io/guides/cdi-integration/

This is a material design constraint, not a reason to weaken Jakarta semantics. Prototype the custom `@WorkflowScoped` context and `@Trigger` observer registration against the pinned Quarkus 4.0.2.1 platform before committing to a detailed implementation shape.

The integration must also verify the Jakarta API's required CDI Lite behavior against ArC's actual supported feature set. Do not assume CDI API presence alone proves compatibility.

## 5. Architecture decision and proposed module boundary

Implement a dedicated optional Quarkus extension, separate from Runtime Core and Framework.

Proposed reactor artifacts:

- `runtime/andalus-jakarta-agentic-ai` — extension runtime artifact: Jakarta API integration, workflow context/runtime services, LLM facade adapter and public extension configuration.
- `runtime/andalus-jakarta-agentic-ai-deployment` — Quarkus deployment artifact: build-time discovery, metadata validation, custom-scope registration, trigger observer/bridge registration and extension wiring.

The exact module names and packaging metadata must be validated against the Quarkus 4.0.2.1 extension tooling before the root reactor is changed.

Dependency direction:

```text
Application
  |
  +-- Jakarta Agentic AI API
  |
  +-- Andalus Jakarta Agentic AI Quarkus extension
          |
          +-- Andalus Runtime Core / established runtime SPIs
          +-- Framework inference and workflow contracts
          +-- Quarkus ArC integration
```

Rules:

- Framework and native Andalus APIs must not depend on the Jakarta integration.
- Runtime Core must not depend on the optional Jakarta integration.
- The extension must not create a second provider registry, tool registry, policy engine, durable execution authority, or general-purpose workflow engine.
- Jakarta annotated-phase execution is a specification-specific sequential lifecycle runner. It is not a replacement for Gamelan or the Andalus native ReAct execution path.
- Reuse existing tenant/security/execution identity, tool authorization, policy, context, provider routing, observability and audit services through explicit adapters.
- Do not store per-workflow state on an `@ApplicationScoped` agent instance.
- Workflow context and LLM conversation state must be isolated and safely propagated across execution boundaries; a plain thread-local is not sufficient as a general context-propagation strategy.
- Do not expose Gamelan or Aqli types through the Jakarta-facing API.
- The extension must be removable without missing CDI beans, classpath linkage failures, startup network/process side effects, or changes to native Andalus behavior.

## 6. Implementation work plan

### JAI-0 — Specification and compatibility baseline

- Pin the exact RC1 API, specification and TCK coordinates.
- Record all normative annotation, lifecycle, ordering, parameter resolution, validation, exception, CDI scope, event and LLM requirements.
- Identify the license/notice obligations for any material derived from the specification.
- Add an explicit compatibility policy for RC-to-final upgrades.

### JAI-1 — Quarkus extension feasibility prototype

- Verify Quarkus 4.0.2.1 extension packaging and runtime/deployment module conventions.
- Prototype `@WorkflowScoped` context registration and activation/deactivation.
- Prototype `@Trigger` discovery and CDI event dispatch for trigger methods with and without explicit `@Observes`.
- Verify bean discovery, inherited lifecycle methods, interceptors and `@ApplicationScoped` concurrent invocation behavior.
- Record any CDI Lite or Quarkus-specific compatibility limitations before implementing the full runtime.

### JAI-2 — Lifecycle metadata and sequential runner

- Build-time discover `@Agent` beans and lifecycle methods.
- Validate cardinality, method signatures, phase annotation exclusivity, method inheritance and ordering consistency at build time.
- Implement deterministic sequential invocation, parameter resolution, result propagation, decision termination, outcome and exception handler selection.
- Apply Jakarta Validation before invocation.
- Preserve CDI-managed bean invocation so interceptors and transactions apply normally.
- Do not claim durable/restartable execution as part of the 1.0 synchronous lifecycle.

### JAI-3 — Andalus capability adapters

- Implement the Jakarta `LargeLanguageModel` CDI bean over the canonical Andalus inference dispatch boundary.
- Implement JSON-B prompt parameter serialization and typed result deserialization.
- Preserve workflow-local conversation state, provider/model selection, usage telemetry, deadlines and cancellation behavior where supported.
- Integrate authorized tools and skills through existing Andalus capability and policy boundaries, not by granting permissions merely because a method is annotated `@Action`.
- Propagate trusted tenant, principal and execution context.
- Integrate observability without logging prompts, secrets or full tool payloads by default.

### JAI-4 — TCK and compatibility verification

- Run the Jakarta Agentic AI TCK against the extension and Quarkus 4.0.2.1.
- Keep TCK failures visible; do not exclude or weaken tests to obtain a green build.
- Add focused tests for workflow-scope lifecycle, concurrent workflows, event observation, ordering, parameter resolution, validation, exception specificity, inherited methods, JSON-B conversion and LLM conversation isolation.
- Add a minimal host test proving Andalus starts without the optional extension.
- Add a host test proving Jakarta agents and native Andalus agents can coexist without sharing incompatible lifecycle state.
- Run focused module tests, then root reactor verification and native-image checks where supported.
- Publish a compatibility matrix that distinguishes specification/TCK status from ordinary unit-test status.

### JAI-5 — Documentation and adoption

- Add extension README, installation instructions, configuration reference and compiling examples.
- Document the supported Quarkus version, Jakarta API version, TCK result, known limitations and migration path from RC1 to the final specification.
- Document that dynamic/programmatic workflow composition and additional trigger types are future specification capabilities until standardized and implemented.

## 7. Acceptance criteria

The integration is not complete until all of the following are true:

- A consumer can add the optional extension and write an agent using only the standard Jakarta Agentic AI API.
- The agent is CDI-managed and its interceptors/transactions behave correctly.
- CDI events trigger the correct agent workflow.
- The default `@WorkflowScoped` agent instance and workflow context are isolated per invocation.
- `@ApplicationScoped` agents remain safe under concurrent workflows, with no cross-workflow state leakage.
- The specified phase ordering, parameter resolution, validation, termination and exception behavior are covered by tests.
- The Jakarta `LargeLanguageModel` implementation obeys JSON-B conversion and per-workflow conversational-state requirements.
- Andalus security, tenant isolation, policy, provider routing and observability are reused rather than bypassed.
- The official Jakarta Agentic AI TCK passes for the supported compatibility target, or remaining failures are explicitly documented and compatibility is not claimed.
- The optional extension can be removed without breaking native Andalus applications.
- Existing modules, published coordinates, public APIs and tests remain intact.

## 8. Explicit non-goals

- Replacing the native Andalus `Agent` interface.
- Converting `AgentDefinition` into a Jakarta CDI bean.
- Replacing the ReAct execution path.
- Replacing Gamelan or adding a competing general-purpose workflow engine.
- Making Jakarta Agentic AI mandatory in Framework, Runtime Core or the default Runtime distribution.
- Making Aqli, LangChain4j, MCP, a database, or any one provider mandatory.
- Implementing future Jakarta Agentic AI APIs before they are standardized.
- Claiming TCK compatibility based only on compiling against the API.

## 9. Initial implementation tranche

The first additive implementation has now been added to the audit branch:

- Root reactor entries for `runtime/andalus-jakarta-agentic-ai` and `runtime/andalus-jakarta-agentic-ai-deployment`.
- Runtime extension POM with the centrally pinned Jakarta Agentic AI 1.0.0-RC1 API, explicit Quarkus runtime dependencies and extension descriptor generation.
- Quarkus extension annotation processing configured in both runtime and deployment modules, as required by the Quarkus extension build guide.
- Build-time indexing of the Jakarta Agentic AI API dependency so ArC can discover its stereotype and scope metadata.
- A focused CI verify gate, including packaging and tests, for the Jakarta runtime and deployment modules, ahead of the full reactor build.
- Deployment processor registering `@WorkflowScoped` through Quarkus ArC `ContextRegistrationPhaseBuildItem` and `CustomScopeBuildItem`.
- Runtime `WorkflowContext` and `WorkflowScopeController` with per-activation instance storage, nested-scope isolation, LIFO closure, owner-thread enforcement, reverse-order destruction, and cleanup of the outermost thread-local.
- Focused unit tests for inactive context, instance reuse/destruction, nested isolation, LIFO enforcement, cross-thread close rejection, reverse-order destruction and best-effort destruction.
- A Quarkus 4 `QuarkusExtensionTest` in the deployment module verifying actual ArC scope registration, CDI bean resolution, per-activation instance reuse, nested workflow isolation and inactive-scope failure.
- Maven Surefire 3.6.1 pinned in both extension modules so JUnit 5 execution does not depend on Maven's legacy default lifecycle plugin version.
- Module README and Jakarta-specific repository engineering guardrails.

**Important limitation:** this remains an incremental prototype, not a complete Jakarta Agentic AI implementation. Build-time `@Agent` discovery and structural validation are merged. This PR adds synthetic CDI trigger observers for trigger parameters without an explicit CDI `@Observes` annotation; explicit `@Observes` is rejected at augmentation for now to prevent duplicate dispatch while the native observer transformation path is unresolved. The synthetic observer uses an ArC-generated method invoker and activates `@WorkflowScoped` around the call. The sequential lifecycle runner, full parameter resolution, LLM facade, async context propagation and Jakarta TCK are not implemented or claimed. The current main CI baseline passed the focused extension verification before this PR; this PR's observer changes still require their own CI run.

The implementation deliberately avoids hand-maintaining Quarkus-generated build-step metadata. Quarkus extension tooling must generate the extension descriptors/indexes during build. The focused Maven gate is configured in `.github/workflows/jakarta-agentic-ai.yml`. The current main commit `30c5cd75b4549b85c60213bcadee8b6097764a96` passed the full CI workflow, including the Jakarta extension verification step (run 52858295858); the observer increment in this PR is awaiting its own result.

## 10. Current status

| Area | Status |
|---|---|
| Architectural direction | Accepted |
| Repository baseline inspected | Initial audit complete |
| Native Agent / AgentDefinition distinction | Verified |
| Runtime Core / ReAct distinction | Verified |
| Workflow / Gamelan boundary | Verified |
| Quarkus CDI extension constraint | Verified |
| Canonical inference dispatch contract | Identified; model-plan and conversation mapping remain open |
| Quarkus custom context | Implemented; main CI focused extension gate passed |
| Synthetic trigger observer prototype | Added in this PR for unannotated trigger parameters; PR CI pending |
| Extension runtime/deployment modules | Added to reactor; main CI focused verification passed |
| Focused workflow-scope unit tests | Added and executed successfully in main CI |
| Quarkus augmentation test | Added with QuarkusExtensionTest and passed in main CI |
| TCK execution | Not run |
| Compatibility claim | Not made |

The implementation tranche adds two optional runtime modules and focused scope code/tests. Existing modules, public coordinates and native behavior are preserved. The merged scope/discovery baseline has passed the focused extension verification on main; the synthetic observer increment remains unverified until this PR's focused workflow completes. Do not treat the prototype as production-ready or TCK-compatible until the full lifecycle and TCK gates pass.


## 9. Incremental implementation status — 2026-12-30

The optional extension now contains the following implementation increments:

| Capability | Current state | Evidence / limitation |
|---|---|---|
| Quarkus `@WorkflowScoped` registration | Implemented as a prototype | Custom ArC context registration and thread-confined activation controller exist. |
| Scope teardown resilience | Implemented in an open PR | Reverse-order destruction continues after ordinary failures; VM-fatal errors are not delayed. |
| Build-time `@Agent` discovery | Implemented in an open PR | Uses `CombinedIndexBuildItem` and Jandex; no reflective classpath scan. |
| Structural declaration validation | Implemented in an open PR | Trigger cardinality, outcome cardinality, phase annotation exclusivity, trigger parameter count, static phase methods, and void-only outcome/exception methods are checked. |
| Inherited phase methods | Implemented in an open PR | Superclass methods are collected; unannotated overrides suppress inherited phase annotations. |
| Agent metadata handoff | Implemented in an open PR | Internal `AgentDefinitionBuildItem` exposes agent class, trigger method, and event type to later deployment steps. |
| Synthetic CDI trigger observers | Implemented in this PR for unannotated trigger parameters | Uses ArC observer registration and generated method invokers; explicit CDI `@Observes` parameters are rejected pending native-observer transformation. PR CI pending. |
| Lifecycle phase runner | Not implemented | No trigger-to-outcome invocation or parameter resolution is active. |
| Full method contract validation | Not implemented | Complete exception hierarchy resolution for external/unindexed types, all parameter resolution rules, return-type rules, sorted execution-plan generation, and Jakarta Validation integration remain open. The first `@OnException` parameter is now checked where its Throwable ancestry can be proven from the index or the known JDK hierarchy table. Decision/Action ordering consistency is now validated at augmentation. |
| Jakarta LLM facade | Not implemented | Must use explicit Andalus inference planning, JSON-B conversion, and workflow-isolated conversation state. |
| Jakarta Agentic AI TCK | Not run | No conformance claim is made. |

The discovery validator is intentionally an initial structural gate, not a complete implementation of the normative lifecycle rules. The metadata build item is internal and does not create a new public Andalus API.

### JAI-2 implementation boundaries

The discovery step:

1. Reads only the Quarkus combined Jandex index.
2. Selects class-level `jakarta.ai.agent.Agent` declarations.
3. Traverses indexed superclass metadata to collect inherited lifecycle methods.
4. Applies the specified unannotated-override suppression rule.
5. Rejects zero or multiple effective triggers, multiple outcomes, multiple lifecycle annotations on one method, static lifecycle methods, invalid trigger parameter counts, and non-void outcome/exception handlers.
6. Emits internal metadata for each valid agent.

It does not register observers, instantiate agents, invoke lifecycle methods, or resolve method parameters. Those responsibilities remain in later increments so that discovery can be independently tested and failures remain attributable.

### Verification gate

The branch adds Jandex unit tests for discovery, cardinality, phase exclusivity, terminal return types, and inherited overrides, plus a valid agent fixture in the Quarkus extension test archive. The GitHub Actions workflow must execute the focused command:

```bash
./mvnw -B -ntp -Pci -pl runtime/andalus-jakarta-agentic-ai-deployment -am verify
```

The current main commit passed this focused command as part of CI run 52858295858. The synthetic observer changes in the current PR must pass the same gate before merge. Keep the extension optional and do not merge based solely on a mergeable PR state.


## 11. JAI-2 ordering validation increment

The build-time validator now enforces the RC1 Decision/Action ordering consistency rule across the combined sequence of inherited and locally declared phase methods:

- If no Decision or Action method declares explicit ordering, declaration-order fallback remains available.
- If any such method declares an explicit order member or method-level @Priority, every Decision/Action method must declare at least one of those mechanisms.
- An explicitly supplied order = 0 is distinguished from the annotation's omitted default by inspecting the class-file annotation values through Jandex.
- Method-level @Priority is recognized as an ordering declaration. Priority takes precedence over an annotation's order value, as specified by RC1.

Focused tests cover mixed ordered/unordered methods, inherited-versus-declared ordering consistency, explicit zero, and Priority mixed with an implicit method. This is a consistency validation increment only; it does not yet produce a sorted execution plan or claim source-order portability.

Normative reference: Jakarta Agentic AI 1.0.0-RC1, sections 3.7 and 3.7.1. The specification remains a draft.


## 12. JAI-2 exception-handler parameter validation

The build-time validator now checks the first parameter of each `@OnException` method against the Throwable hierarchy without loading application classes:

- It follows indexed application superclass metadata, allowing application-defined exception classes to be checked through their indexed ancestry.
- It recognizes a deliberately small set of common JDK exception hierarchy edges when `java.base` classes are not present in the combined index.
- It rejects types that are provably not `Throwable` (including primitive and known non-throwable indexed types), and accepts types whose indexed/known ancestry reaches `java.lang.Throwable`.
- If an ancestor is absent and is not in the known JDK hierarchy table, assignability is unresolved. The validator does not guess based on a class-name suffix or package name and does not reject that declaration solely because the hierarchy is unavailable.

This is an incremental safety check, not yet complete assignability proof for every possible JDK or third-party exception type. The focused tests cover a common JDK runtime exception, an indexed application-defined exception, and a definitely non-Throwable parameter. Complete resolution of external dependency hierarchies remains open until the build-time index contract is verified across the supported Quarkus application/dependency indexing modes.

The focused Maven verification gate remains mandatory before merge:
`./mvnw -B -ntp -Pci -pl runtime/andalus-jakarta-agentic-ai-deployment -am verify`.
