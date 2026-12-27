# Runtime Provider Registration Path Audit

**Status:** Source-path audit complete; implementation remains gated on contract/build reconciliation.
**Date:** 2026-12-17
**Related:** Framework Provider SPI Source Audit and Provider Registry Contract.

## 1. Decision

Do not implement the provider inventory or lifecycle coordinator as a wrapper around one existing registry yet. The current Runtime tree contains several distinct provider families with different purposes and discovery mechanisms. They must not be conflated.

The immediate N1.4 implementation target is narrower:

1. Make the agent-execution inference provider path explicit and deterministic.
2. Keep the legacy TUI provider factory separate until it is migrated or retired.
3. Keep backend providers (workflow/inference backend factories) distinct from inference model providers.
4. Connect plugin lifecycle only for provider implementations that are genuinely loaded as plugins.
5. Treat the Gollek/AQLI and vendor LLMProvider ServiceLoader paths as separate integration ecosystems pending dependency and package validation.

## 2. Registration path inventory

| Path | Discovery / construction | Consumer | Meaning | Finding |
|---|---|---|---|---|
| Agent execution Provider | CDI Instance<Provider> | AgentExecutionService builds a provider list for DefaultAgentExecution | Legacy agent chat/stream invocation provider | Runtime execution path; first path to normalize |
| TUI provider family | ProviderFactory.create(Config, Profile) switch on configured string type | Andalus TUI agent | Direct construction of AnthropicProvider, OpenAiProvider, DemoProvider, AgentEngineProvider | Separate CLI/TUI path; not a generic plugin registry |
| Backend provider SPI | Java ServiceLoader via META-INF/services/tech.kayys.andalus.agent.spi.BackendProvider | Backend selection/factory (consumer must be traced in follow-up) | Creates inference and/or workflow backend adapters | Aqli and Gamelan are backend factories, not LLM model providers |
| Legacy InferenceProvider | Java ServiceLoader via META-INF/services/tech.kayys.andalus.inference.InferenceProvider | Consumer not yet located in Runtime tree | Legacy completion/generation SPI | Gollek/AQLI adapter; separate from Framework InferenceProviderAdapter |
| Gollek LLMProvider | Java ServiceLoader via META-INF/services/tech.kayys.gollek.spi.provider.LLMProvider | Gollek/AQLI provider ecosystem | Vendor-specific provider implementations | Separate upstream provider SPI; not Andalus Framework SPI |
| OpenAI plugin metadata | JAR manifest entries Plugin-Class, Plugin-Id, Plugin-Version; Quarkus Arc/Jandex dependency | Plugin/runtime loading path requires further trace | Plugin packaging metadata | Not proof that class is discovered or lifecycle-managed by DefaultPluginWrapper |
| Generic plugin lifecycle | Framework Plugin/Manifest SPI wrapped by Runtime DefaultPluginWrapper | Plugin operator service | Initialize/start/stop/unload extensions | Current wrapper start does not invoke extension start; stop swallows extension shutdown failures |

## 3. Source evidence and observations

### 3.1 CDI agent execution

runtime/andalus-runtime-core/.../execution/AgentExecutionService.java injects Instance<Provider>, iterates all CDI beans into a List<Provider>, then passes that list into DefaultAgentExecution.

Implications:
- CDI bean discovery is currently the effective registration mechanism for this path.
- The shown code does not establish an explicit stable ordering, duplicate-ID rejection, registration identity, configuration state, or per-provider lifecycle status at the composition boundary.
- This list must be checked against the exact Provider contract and DefaultAgentExecution selection semantics before replacing it.
- Optional provider modules must not become mandatory CDI beans for zero-provider deployments.

### 3.2 TUI direct factory

cli/andalus-tui/.../provider/ProviderFactory.java uses a hard-coded switch on configuration type and constructs providers directly. It supports anthropic, openai, demo, and engine.

Implications:
- This is not the same runtime path as CDI Provider.
- Provider construction is coupled to TUI profile configuration and should remain a CLI concern unless the TUI is deliberately migrated to a shared configuration service.
- Do not force the TUI into the new Runtime operator inventory simply because the classes share the word Provider.

### 3.3 Backend ServiceLoader

Two service descriptors are present:
- runtime/andalus-backend-gollek/.../META-INF/services/tech.kayys.andalus.agent.spi.BackendProvider -> tech.kayys.andalus.agent.backend.aqli.AqliBackendProvider
- runtime/andalus-backend-gamelan/.../META-INF/services/tech.kayys.andalus.agent.spi.BackendProvider -> tech.kayys.andalus.agent.backend.gamelan.GamelanBackendProvider

The implementations create InferenceBackend and/or WorkflowBackend adapters from a config map. Gamelan is workflow-only; AQLI is inference-only. They are factory extensions for execution backends, not provider/model inventory entries.

The AQLI implementation also uses a static class-availability probe and a priority value. Do not infer readiness from isAvailable() alone: actual configuration, successful initialization, connectivity and health are different states.

### 3.4 Legacy inference and Gollek provider SPI

The Gollek provider module registers AqliInferenceProvider under the legacy Andalus InferenceProvider service descriptor. This implementation delegates to an AQLI gRPC service and contains a default local target. It is not the same contract as Framework InferenceProviderAdapter.

Vendor provider modules register classes under tech.kayys.gollek.spi.provider.LLMProvider. This is a Gollek-owned extension SPI and must be managed by Gollek's own discovery/lifecycle contract unless an explicit bridge is implemented.

A package-name discrepancy requires investigation before enabling these modules:
- Service descriptors for Anthropic/Gemini/Cerebras name implementations under tech.kayys.aqli.provider.*.
- Their Java package declarations also use tech.kayys.aqli.provider.*, while their source paths previously used tech/kayys/gollek/provider/.
- N1.5 corrected the three source paths to match their declared packages. The AQLI adapter source path was likewise aligned to its declared package. Maven compilation and packaged-JAR ServiceLoader verification remain required before declaring these providers loadable.

### 3.5 Generic plugin wrapper

runtime/andalus-runtime/.../plugin/DefaultPluginWrapper.java:
- initialize() invokes Extension.initialize().
- start() changes wrapper state to STARTING then ACTIVE without invoking an extension start hook.
- stop() invokes Extension.shutdown() but catches and ignores each exception, then marks STOPPED.

Therefore plugin lifecycle cannot yet be treated as a reliable provider lifecycle boundary. Provider contributions must not be published merely because the wrapper reports ACTIVE, and must not be silently withdrawn/marked STOPPED when extension shutdown fails. This defect is broader than inference providers and needs its own lifecycle correction with tests.

## 4. Consolidation map

| Existing mechanism | Keep? | Required action |
|---|---|---|
| CDI Provider for agent execution | Yes, short term | Add deterministic composition/validation at the host boundary after contract and consumer trace |
| TUI ProviderFactory | Yes, isolated | Keep as TUI-owned; later decide whether to delegate to common config without making CLI depend on Quarkus |
| BackendProvider ServiceLoader | Yes | Keep workflow/inference backend factory semantics distinct; audit actual loader/selection consumer |
| Legacy InferenceProvider ServiceLoader | Transitional | Locate consumers and establish deprecation/migration plan to canonical Framework inference API or explicit adapter |
| Gollek LLMProvider ServiceLoader | Yes, in Gollek | Keep owned by Gollek; fix/verify service descriptors and do not duplicate it in Runtime |
| Generic Plugin SPI | Yes, after lifecycle fix | Correct extension start/stop semantics and failure reporting before binding providers to it |
| Model descriptor sources/catalog | Yes | Keep independent from invocation and plugin registration |
| Provider health manager | Yes | Keep provider-wide, expiring observations separate from inventory and model catalog |

## 5. Recommended implementation boundary

Create a Runtime-owned, immutable Agent Inference Provider Inventory first, not a universal registry.

It should be an adapter around the CDI Provider set consumed by AgentExecutionService, with:
- stable logical provider ID;
- implementation class/type (diagnostic, not a public classloader handle);
- registration identity scoped to the runtime deployment;
- origin (CDI initially; plugin-backed origin only after lifecycle integration);
- deterministic duplicate-ID rejection;
- immutable published snapshot;
- explicit zero-provider state;
- no credentials or raw configuration exposure.

Do not add lifecycle mutation or dynamic classloading in this first increment. CDI bean lifecycle remains container-owned. Do not try to combine BackendProvider, InferenceProvider, Gollek LLMProvider, embedding providers, tool providers, sandbox providers or TUI providers in this inventory.

After the CDI inventory is tested, a later milestone can introduce an explicit provider-contribution adapter for plugin-backed implementations, with atomic publication after successful start and withdrawal after successful stop/drain.

## 6. Required follow-up before code

- [ ] Locate the exact Framework/runtime Provider type artifact and inspect its full contract.
- [ ] Inspect DefaultAgentExecution provider selection, duplicate handling and invocation context propagation.
- [ ] Locate the BackendProvider ServiceLoader consumer and confirm ordering/duplicate semantics.
- [ ] Locate all consumers of legacy InferenceProvider and decide whether this module is active, transitional or dead.
- [x] Align AQLI/Anthropic/Gemini/Cerebras source paths with their declared Java packages and existing service descriptor names.
- [ ] Compile provider modules and inspect packaged JAR service descriptors to verify ServiceLoader loadability.
- [ ] Trace the JAR manifest plugin loader and prove whether provider plugins enter DefaultPluginWrapper.
- [ ] Correct DefaultPluginWrapper lifecycle semantics separately, including failure aggregation and bounded stop.
- [ ] Retrieve CI build logs/test reports for N1.1; current workflow metadata exposes only aggregate build failures, not the first diagnostic.

## 7. Non-goals

- No new Framework provider SPI.
- No universal registry that mixes inference, workflow backends, tools, embedding, sandbox, node providers and TUI providers.
- No automatic provider-specific CLI invocation, workspace scan, or default provider registration.
- No dynamic plugin lifecycle commands in the inference SDK.
- No claim that a CDI bean, ServiceLoader declaration, plugin manifest or model catalog entry alone proves dispatch readiness.
