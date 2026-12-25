# Andalus Orchestration

The `andalus-orchestration` module coordinates agent execution across plans,
tasks, providers, tools, and workflow boundaries. It contains orchestration
contracts and default coordination support for multi-step agent work.

Use the orchestration API when a request spans multiple agent operations or
requires centralized lifecycle and result handling.


## Decision architecture

This module may host portable orchestration contracts only after existing API ownership and runtime call paths are reviewed. The repository already has domain-specific `DecisionEngine` contracts in `andalus-harness` (agent-turn action selection) and `andalus-knowledge` (knowledge reasoning); do not create another unqualified `DecisionEngine` or broaden those contracts into model routing. Keep model resolution/routing distinct from agent-turn decisions. An optional Decision Model is advisory: its structured proposal must be validated and approved by deterministic policy, authorization and budget enforcement before a workflow is executable.

Do not duplicate existing inference/provider, workflow DAG, capability, security, or policy contracts. Keep deployment-specific bootstrap configuration and concrete inference adapters in the Andalus runtime. See [Decision Engine architecture](../../docs/architecture/DECISION_ENGINE.md).
