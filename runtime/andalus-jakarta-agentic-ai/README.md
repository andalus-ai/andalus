# Andalus Jakarta Agentic AI Runtime Extension

Optional Quarkus 4 integration for the Jakarta Agentic AI programming model.

## Current prototype

This first implementation tranche registers the Jakarta WorkflowScoped normal CDI scope with Quarkus ArC and provides a workflow activation controller.

The scope implementation is deliberately synchronous and thread-confined. Jakarta Agentic AI 1.0 RC1 describes CDI-event-triggered workflows as synchronous. This implementation does **not** claim arbitrary asynchronous context propagation, trigger discovery, lifecycle phase execution, LLM integration, or TCK compatibility yet.

## Module boundary

- andalus-jakarta-agentic-ai: runtime context implementation and public extension dependency.
- andalus-jakarta-agentic-ai-deployment: Quarkus build-time scope registration.

The extension depends on the Jakarta API and Quarkus ArC. It is not a dependency of Andalus Framework or Runtime Core. Applications that do not add the extension retain their existing behavior.

## Workflow context lifecycle

The runtime activation controller is intended for the eventual Jakarta lifecycle dispatcher:

    try (WorkflowScopeController.Scope ignored = WorkflowScopeController.activate()) {
        // Resolve/invoke CDI workflow-scoped beans within this synchronous workflow.
    }

The activation handle enforces LIFO closure, rejects cross-thread close, destroys contextual instances in reverse creation order, and removes the thread-local when the outermost workflow ends. Destruction attempts continue after an individual bean's destroy callback fails; failures are reported as suppressed exceptions.

The deployment module also contains a Quarkus 4 `QuarkusExtensionTest` that boots ArC with a test bean using `@WorkflowScoped`. It verifies that the scope is registered, instances are reused within one activation, nested activations are isolated, and scope access fails after deactivation. The test is part of the focused CI verification gate.

Do not use this controller as a general-purpose context propagation mechanism. Async execution requires an explicit, tested context-propagation design before it is supported.

## Next

1. Verify Quarkus 4.0.2 extension augmentation and normal-scope activation in an actual Quarkus test application.
2. Implement build-time Agent discovery and trigger observer registration.
3. Implement the sequential lifecycle runner and TCK-aligned semantics.
4. Implement the Jakarta LLM facade over Andalus inference routing with JSON-B conversion and per-workflow conversation state.
