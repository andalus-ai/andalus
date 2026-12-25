# Provider Invocation Context

**Status:** Additive candidate API  
**Owner:** Andalus Framework provider SPI; Runtime supplies trusted execution identity

## Purpose

A single agent execution can produce several actual provider calls, including ReAct follow-up turns and tool-use rounds. Accounting, usage attribution and provider diagnostics therefore need identity at the provider-call boundary rather than only at the outer agent-execution boundary.

`ProviderInvocationContext` identifies one provider stream call:
- provider ID (required and checked against the receiving provider);
- model ID and revision (optional when the caller cannot establish them; unknown remains unknown);
- execution ID (optional for standalone Framework agents that do not run inside an execution host);
- unique invocation ID (required, generated for every call);
- start timestamp.

`BaseReActAgent` creates a fresh invocation ID each time it starts a provider stream. It supplies the current execution ID when configured through the checkpoint bridge and the current model ID when known.

## Compatibility

The new `Provider.streamChatCancellable(ProviderInvocationContext, ...)` overload is additive. Its default implementation validates provider identity and delegates to the existing cancellable overload. Existing provider implementations remain source-compatible and retain their existing stream/cancellation behavior.

Provider adapters that need to propagate invocation identity to remote request metadata, usage callbacks, traces or provider billing should override the context-aware overload. Implementations must not infer missing model IDs or revisions. The existing `StreamEvent.Usage` callback emitted during a context-aware stream is scoped to that stream invocation by the callback boundary; aggregate agent-level usage callbacks are not a substitute.

## Security and accounting constraints

- Runtime hosts construct execution identity from trusted authenticated execution context; prompt, model output, tool arguments and arbitrary attributes are not identity sources.
- Invocation IDs are correlation/idempotency keys, not authorization credentials.
- Context must not carry prompts, secrets, provider credentials, tenant claims, or budget scope lists.
- Optional identity fields are explicitly unknown; consumers must not synthesize them from provider names or model aliases.
- A context-aware overload alone does not prove provider-reported usage or hard-budget enforcement. A provider must supply authoritative per-call usage and exact model identity before the runtime may reconcile actual monetary cost.
- Legacy providers continue to work, but their usage and model revision evidence remains limited. Deployments requiring strict billing must use adapters that explicitly support the invocation-aware contract.

## Sequence

```mermaid
sequenceDiagram
  participant Agent as ReAct Agent
  participant Context as Invocation Context
  participant Provider as Provider Adapter
  participant Events as Invocation-scoped Stream Events
  Agent->>Context: Generate unique invocation ID
  Note over Context: Execution/model identity may be explicitly unknown
  Agent->>Provider: streamChatCancellable(context, request)
  Provider->>Provider: Propagate context where supported
  Provider-->>Events: Usage and stream events on this call's callback
  Events-->>Agent: Existing normalized event flow
  Provider-->>Agent: Completion/cancellation
```

## Rollout

1. Adopt the additive Framework API.
2. Update Andalus Runtime to pass its trusted execution identity and exact selected model where available.
3. Update provider adapters to propagate context and report invocation-scoped usage.
4. Build the reservation estimator and budget decorator only after the usage envelope and conservative cost bound are validated.
