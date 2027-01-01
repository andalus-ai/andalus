# Aqli provider compatibility and discovery audit

**Status:** Source-level compatibility audit; no provider activation authorized.
**Date:** 2027-01-01
**Working repository:** `andalus-ai/andalus`
**External Aqli source inspected:** `andalus-ai/aqli`, main tree `8dcbb965d9ae9392600c6809804b5a29f035a37b`
**Architecture constraint:** Follow the inventory-first, bounded-consolidation direction in Andalus PR #25. Do not add a second provider registry, plugin system, classloader, or speculative SPI.

## 1. Decision

Do not enable additional cloud provider modules and do not enable the Aqli provider module yet.

The source tree contains multiple provider contracts and discovery mechanisms. A provider implementation, a service descriptor, a plugin manifest, a Maven module, and a Runtime registration are not interchangeable evidence. The current tree does not prove that all provider artifacts can be built, discovered, initialized, and dispatched through the same supported path.

The next implementation step is to verify the exact published Aqli SPI artifacts consumed by these modules, then make only the smallest compatibility correction backed by that artifact and a runnable integration test.

## 2. Andalus inference contracts

The inspected Andalus contracts are distinct:

| Contract | Source | Responsibility |
|---|---|---|
| Legacy `tech.kayys.andalus.inference.InferenceProvider` | `framework/andalus-provider` | Completion generation, streaming, model inventory and extension identity |
| Framework `InferenceProviderAdapter` | `framework/andalus-inference-api` | Provider ID, model support and asynchronous inference dispatch |
| `AndalusInferenceProviderAdapter` | `framework/andalus-inference-provider-bridge` | Adapts the legacy provider to Framework dispatch |
| `InferenceRuntime` / `DefaultInferenceRuntime` | `framework/andalus-inference-api` | Dispatches planned provider/model requests |
| `tech.kayys.andalus.provider.Provider` | `framework/andalus-provider` | Separate agent-execution provider contract; not an inference adapter |

The Quarkus `AndalusInferenceRuntimeProducer` composes CDI `InferenceProvider` beans. It excludes provider instances already owned by registered plugins and rejects duplicate logical provider IDs. A ServiceLoader descriptor alone does not make a provider a CDI bean or prove it enters this producer.

The Runtime lifecycle documents already distinguish plugin activation from inference adapter registration. Preserve that boundary; do not claim dynamic plugin registration is complete merely because a provider class or descriptor exists.

## 3. Provider module inventory

| Module | Implementation contract observed | Discovery/build evidence | Current status |
|---|---|---|---|
| `andalus-plugin-openai` | `OpenAiCloudProvider implements tech.kayys.andalus.inference.InferenceProvider` | Maven module is enabled in `modules/provider/pom.xml`; POM declares `Plugin-Class`; implementation is CDI `@ApplicationScoped`; no provider ServiceLoader descriptor found in the module tree | Only provider module currently enabled in the Maven aggregator; runtime composition still depends on the consuming Quarkus application including it |
| `andalus-plugin-aqli` | `AqliInferenceProvider implements tech.kayys.andalus.inference.InferenceProvider`; separate `AqliProvider implements tech.kayys.andalus.provider.Provider` | Service descriptor names `tech.kayys.andalus.inference.InferenceProvider`; POM depends on Aqli SDK/SPI artifacts at `0.1.0-SNAPSHOT`; module remains commented out in provider aggregator | Not enabled; compile/runtime compatibility and discovery wiring remain unproven |
| `andalus-plugin-anthropic` | `AnthropicProvider implements tech.kayys.andalus.inference.InferenceProvider` | Gradle build; ServiceLoader descriptor names `tech.kayys.aqli.spi.provider.LLMProvider`; manifest `Plugin-Class` names the provider | Not in Maven aggregator; declared Aqli service type needs exact artifact verification |
| `andalus-plugin-gemini` | `GeminiProvider implements tech.kayys.andalus.inference.InferenceProvider` | Gradle build; ServiceLoader descriptor names `tech.kayys.aqli.spi.provider.LLMProvider`; manifest `Plugin-Class` names the provider | Not in Maven aggregator; declared Aqli service type needs exact artifact verification |
| `andalus-plugin-mistral` | `MistralProvider implements tech.kayys.andalus.inference.InferenceProvider` | Gradle build; no provider ServiceLoader descriptor found in the module tree | Not in Maven aggregator; no verified discovery route |
| `andalus-plugin-cerebras` | `CerebrasProvider implements tech.kayys.andalus.inference.InferenceProvider` | Gradle build; ServiceLoader descriptor names `tech.kayys.aqli.spi.provider.LLMProvider`; manifest `Plugin-Class` names the provider | Not in Maven aggregator; declared Aqli service type needs exact artifact verification |

This table records observed source facts only. It does not certify provider behavior, security, streaming correctness, credential isolation, or API compatibility.

## 4. Aqli SPI compatibility finding

Three cloud-provider service descriptors currently name:

```
tech.kayys.aqli.spi.provider.LLMProvider
```

Their provider implementation classes inspected in this repository implement:

```
tech.kayys.andalus.inference.InferenceProvider
```

The current `andalus-ai/aqli` main tree inspected for this audit contains `framework/spi/aqli-spi-inference` contracts under `tech.kayys.aqli.spi.inference`, but the recursive tree did not contain a `tech/kayys/aqli/spi/provider/LLMProvider.java` source file.

This is a **compatibility blocker requiring artifact-level verification**, not yet proof that the descriptors fail at runtime: the Andalus Gradle modules may be consuming a previously published Aqli artifact whose contents differ from current Aqli main. Before changing descriptors or implementation interfaces:

1. Resolve the exact Aqli artifact coordinates and versions used by each provider.
2. Inspect the resolved JAR contents and the exact `LLMProvider` class, if present.
3. Verify that each declared service implementation is assignable to the declared service type.
4. Verify the intended plugin loader and classloader actually invoke that ServiceLoader.
5. Only then align the descriptor to the supported SPI or add an explicit compatibility adapter.

Do not rename or delete these descriptors based only on the current Aqli main source tree.

## 5. Dependency and reactor findings

### Maven aggregator

`modules/provider/pom.xml` enables only `andalus-plugin-openai`. The Aqli module and Anthropic/Gemini/Mistral/Cerebras modules are not reactor members.

The Aqli provider POM uses Aqli dependencies at `0.1.0-SNAPSHOT` (`aqli-sdk-core`, `aqli-spi`, `aqli-spi-inference`, `aqli-tokenizer-core`, `aqli-sdk`, `aqli-sdk-protobuf`). Those are external artifacts, not modules demonstrated as part of the Andalus Maven reactor.

### Gradle provider modules

The cloud provider Gradle builds are not included in the Maven provider aggregator. Their dependency declarations are inconsistent with the current Andalus root version:

- The inspected Anthropic and Gemini Gradle builds depend on Andalus artifacts at `1.0.0-SNAPSHOT`.
- The Andalus root POM is `0.1.3-SNAPSHOT`.
- Gemini also references Aqli Gradle project paths such as `:spi:aqli-spi-plugin`, `:spi:aqli-spi`, and `:spi:aqli-spi-inference`; no root Gradle settings/build that wires these paths into the Andalus repository was found in the inspected tree.
- OpenAI has both Maven and Gradle build metadata. Its `plugin.json` declares Aqli dependency coordinates at `1.0.0-SNAPSHOT`, while its Maven POM declares the Andalus Framework dependencies and does not declare those Aqli dependencies.

These mismatches must be resolved by inspecting the intended build entrypoint and actual artifact repositories, not by bulk version replacement.

## 6. Separate Aqli backend adapter

`runtime/andalus-backend-aqli` is a separate backend adapter with a ServiceLoader descriptor for Andalus `BackendProvider`. It is not the same thing as the Aqli inference provider plugin or the cloud provider modules.

Keep these paths distinct:

- Backend selection: `tech.kayys.andalus.agent.spi.BackendProvider`.
- Legacy inference provider: `tech.kayys.andalus.inference.InferenceProvider`.
- Framework inference dispatch: `tech.kayys.andalus.harness.inference.InferenceProviderAdapter`.
- Cloud provider Aqli SPI declaration: `tech.kayys.aqli.spi.provider.LLMProvider` (exact artifact compatibility unresolved).

Do not merge these interfaces or treat backend registration as inference provider registration.

## 7. Safe next implementation sequence

1. Capture resolved dependency coordinates and JAR contents for every provider module.
2. Verify the service type and provider class assignability for Anthropic, Gemini and Cerebras.
3. Verify whether Mistral is intentionally CDI-only, plugin-manifest-only, or missing a descriptor.
4. Verify OpenAI plugin manifest semantics against the actual Andalus plugin loader; do not assume `Plugin-Class` is consumed by the Framework plugin lifecycle.
5. Verify the Aqli provider module's complete compile classpath, especially generated protobuf/gRPC classes and SDK compatibility.
6. Verify the Aqli backend adapter's dependency and reactor status independently.
7. Add integration tests at the actual composition root for provider discovery, initialization, model inventory, duplicate IDs, failure isolation, shutdown and credential redaction.
8. Enable one additional provider only after its artifact, discovery, lifecycle and tests are verified.

## 8. Explicit non-goals

- No new provider registry or provider SPI.
- No replacement classloader or plugin manager.
- No speculative migration of Aqli SDK package names.
- No provider activation in this audit.
- No changes to existing provider behavior, credential handling or streaming code.
- No removal of existing provider modules, descriptors, source files or build metadata.

## 9. Verification status

This is a source and Git-tree audit. No Maven or Gradle build was run, no dependency artifact was resolved, and no provider integration test or CI result is claimed. The next change must close the artifact-level compatibility questions before any provider is enabled.

## 10. Follow-up verification: current Aqli source tree (2027-01-02)

A second inspection of the complete Aqli recursive Git tree and its Gradle settings narrows the unresolved service-interface finding:

- The current Aqli main tree inspected for this follow-up does **not** contain a source file for `tech.kayys.aqli.spi.provider.LLMProvider`, a `framework/spi/aqli-spi-provider` module directory, or a `ProviderRegistry` source file under that package.
- The current `settings.gradle.kts` does not include an `spi:aqli-spi-provider` Gradle project. It includes selected SPI projects, including `spi:aqli-spi-runner`, but not the provider SPI named by the cloud-provider descriptors.
- Aqli's `framework/spi/README.md` still documents an `aqli-spi-provider` module. That documentation is not backed by the current recursive source tree. Treat it as stale or aspirational until a concrete module or published artifact is identified.
- Aqli's current `aqli-sdk-core` Gradle build depends on `aqli-spi`, `aqli-spi-inference`, `aqli-spi-multimodal`, and `aqli-spi-plugin`; it does not declare `aqli-spi-provider`.
- The current Aqli repository has no GitHub releases. This audit did not resolve any Maven snapshot artifact, so it cannot establish whether an older locally or privately published `0.1.0-SNAPSHOT` artifact contains the missing type.

This strengthens the blocker but does not justify changing the service descriptors yet. A previously published snapshot or private Maven repository could contain an older binary contract. Artifact resolution is still required to prove what the Andalus build would consume.

### Cloud provider descriptor/build mismatch

The descriptors for Anthropic, Gemini and Cerebras name `tech.kayys.aqli.spi.provider.LLMProvider`, but the corresponding provider classes implement Andalus `tech.kayys.andalus.inference.InferenceProvider`.

The inspected Gradle dependency declarations also do not supply a current source-backed Aqli provider SPI:

- Anthropic declares no Aqli SDK/SPI dependency at all.
- Gemini, Mistral and Cerebras declare Aqli `aqli-spi-plugin`, `aqli-spi`, and `aqli-spi-inference` project dependencies; none is the provider SPI named by the descriptors.
- Mistral has no `LLMProvider` service descriptor.
- The cloud provider modules use `tech.kayys.andalus` artifacts at `1.0.0-SNAPSHOT`, while the current Andalus root Maven version is `0.1.3-SNAPSHOT`. Their group and version declarations do not prove a resolvable artifact set.

The descriptors are therefore unverified metadata, not evidence of a functioning Aqli provider integration. Do not add replacement descriptors or alter implementation interfaces until the supported provider-loading owner and exact artifact contract are established.

