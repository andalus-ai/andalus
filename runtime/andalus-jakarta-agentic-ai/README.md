# Andalus Jakarta Agentic AI Runtime Extension

Optional Quarkus 4 integration for the Jakarta Agentic AI programming model.

## Current prototype

The extension currently provides:

- Quarkus ArC registration for the Jakarta `@WorkflowScoped` normal CDI scope.
- A synchronous, thread-confined workflow activation controller with nested-scope isolation and reverse-order bean destruction; the scope remains active during destruction callbacks so they can resolve existing workflow beans, while creation of new scoped instances is blocked.
- Build-time discovery of `@Agent` classes through Quarkus's combined Jandex index.
- Synthetic CDI observers for unannotated `@Trigger` event parameters, generated through Quarkus ArC's observer-registration phase.
- Trigger invocation through ArC-generated method invokers, preserving CDI bean lookup and interception.
- Automatic synchronous `@WorkflowScoped` activation around each synthetic trigger invocation.
- Augmentation-time validation of effective trigger/outcome cardinality, phase annotation exclusivity, trigger parameter count, invokable non-private instance methods, void-only terminal methods, and Decision/Action ordering consistency.
- Inherited phase-method discovery with unannotated overrides suppressing inherited annotations, as required by the RC1 draft.
- Build-time metadata preserves the intermixed Decision/Action execution sequence using `@Priority`, explicit `order`, and stable source-declaration fallback; execution remains a separate follow-up.
- An internal `AgentDefinitionBuildItem` carrying the full Jandex trigger event type, including parameterized type arguments, for subsequent observer registration.

This is still an incremental implementation. The trigger adapter currently supports trigger parameters without an explicit CDI `@Observes` annotation; explicit `@Observes` is rejected at augmentation to prevent duplicate dispatch until the adapter can safely transform the native observer. Lifecycle phase invocation, complete exception hierarchy resolution for unindexed external types, remaining method/parameter validation, LLM integration, async context propagation, and TCK compatibility are **not** implemented or claimed. The Jakarta Agentic AI 1.0.0-RC1 specification remains a draft; compatibility must be tracked against the exact pinned API version.

## Module boundary

- andalus-jakarta-agentic-ai: runtime context implementation and public extension dependency.
- andalus-jakarta-agentic-ai-deployment: Quarkus build-time scope registration, agent discovery, and declaration validation.

The extension depends on the Jakarta API and Quarkus ArC. It is not a dependency of Andalus Framework or Runtime Core. Applications that do not add the extension retain their existing behavior.

## Workflow context lifecycle

The runtime activation controller is intended for the eventual Jakarta lifecycle dispatcher:

    try (WorkflowScopeController.Scope ignored = WorkflowScopeController.activate()) {
        // Resolve/invoke CDI workflow-scoped beans within this synchronous workflow.
    }

The activation handle enforces LIFO closure, rejects cross-thread close, destroys contextual instances in reverse creation order, and removes the thread-local when the outermost workflow ends. The workflow remains the active context while `Contextual.destroy()` callbacks execute, allowing `@PreDestroy` methods to resolve already-created beans from their own workflow. New workflow-scoped instances cannot be created during teardown. Cleanup still detaches the activation when a destruction callback fails. Destruction attempts continue after an individual bean's destroy callback fails; failures are reported as suppressed exceptions.

The deployment module contains a Quarkus 4 `QuarkusExtensionTest` that boots ArC with a `@WorkflowScoped` bean and a valid `@Agent` bean. It exercises scope registration, build-time discovery, synthetic CDI event delivery, ArC-generated trigger invocation, and fresh workflow-scope instances across separate events during real Quarkus augmentation. Unit tests cover invalid declarations, cardinality, phase exclusivity, parameterized event metadata, inherited-method override behavior, and explicit ordering consistency across inherited and declared methods (including explicit order = 0 and @Priority). These tests are part of the focused CI verification gate; they must pass before this prototype is treated as verified.

Do not use this controller as a general-purpose context propagation mechanism. Async execution requires an explicit, tested context-propagation design before it is supported.

## Next

1. Verify this trigger-observer increment in the focused Quarkus 4 CI gate.
2. Implement the sequential lifecycle runner, parameter resolution, ordering, validation, and exception handling.
3. Implement the Jakarta LLM facade over Andalus inference routing with JSON-B conversion and per-workflow conversation state.
4. Support explicit `@Observes` trigger parameters without duplicate CDI dispatch.
5. Run the Jakarta Agentic AI TCK and document every unsupported or conditional requirement.
