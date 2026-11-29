package tech.kayys.andalus.model.catalog;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import tech.kayys.andalus.telemetry.Metrics;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/**
 * Bounded-cardinality metrics facade for model orchestration.
 *
 * <p>Callers provide normalized outcomes, never provider IDs, model IDs,
 * tenant IDs, request IDs, prompts, or arbitrary exception text as metric
 * labels. Detailed decision context belongs in access-controlled traces/events.</p>
 */
@ApplicationScoped
public class ModelOrchestrationMetrics {
    private static final String PREFIX = "andalus.inference.";
    private final Instance<Metrics> metrics;

    @Inject
    public ModelOrchestrationMetrics(Instance<Metrics> metrics) {
        this.metrics = metrics;
    }

    public void routingDecision(RoutingMode mode, RoutingOutcome outcome) {
        counter("routing.decisions", Map.of(
                "mode", Objects.requireNonNull(mode, "mode is required").tag(),
                "outcome", Objects.requireNonNull(outcome, "outcome is required").tag()));
    }

    public void dispatch(DispatchOutcome outcome, Duration duration) {
        DispatchOutcome safeOutcome = Objects.requireNonNull(outcome, "outcome is required");
        counter("dispatches", Map.of("outcome", safeOutcome.tag()));
        if (duration != null && !duration.isNegative()) {
            histogram("dispatch.duration", duration.toNanos() / 1_000_000.0,
                    Map.of("outcome", safeOutcome.tag()));
        }
    }

    public void timeToFirstToken(Duration duration) {
        if (duration != null && !duration.isNegative()) {
            histogram("time_to_first_token", duration.toNanos() / 1_000_000.0, Map.of());
        }
    }

    public void tokenUsage(long inputTokens, long outputTokens) {
        if (inputTokens < 0 || outputTokens < 0) {
            throw new IllegalArgumentException("token usage must not be negative");
        }
        counter("tokens.input", inputTokens, Map.of());
        counter("tokens.output", outputTokens, Map.of());
    }

    public void budgetDecision(BudgetOutcome outcome) {
        counter("budget.decisions", Map.of(
                "outcome", Objects.requireNonNull(outcome, "outcome is required").tag()));
    }

    private void counter(String name, Map<String, String> tags) {
        counter(name, 1, tags);
    }

    private void counter(String name, long amount, Map<String, String> tags) {
        withMetrics(sink -> sink.counter(PREFIX + name, amount, tags));
    }

    public void agentExecution(ExecutionOutcome outcome, Duration duration) {
        ExecutionOutcome safeOutcome = Objects.requireNonNull(outcome, "outcome is required");
        counter("agent.executions", Map.of("outcome", safeOutcome.tag()));
        if (duration != null && !duration.isNegative()) {
            histogram("agent.execution.duration", duration.toNanos() / 1_000_000.0,
                    Map.of("outcome", safeOutcome.tag()));
        }
    }

    private void histogram(String name, double value, Map<String, String> tags) {
        withMetrics(sink -> sink.histogram(PREFIX + name, value, tags));
    }

    private void withMetrics(java.util.function.Consumer<Metrics> action) {
        try {
            if (metrics != null && metrics.isResolvable()) {
                Metrics sink = metrics.get();
                if (sink != null) {
                    action.accept(sink);
                }
            }
        } catch (RuntimeException ignored) {
            // Instrumentation is diagnostic and must never change routing or dispatch behavior.
        }
    }

    public enum RoutingMode {
        AUTO("auto"), CAPABILITY("capability"), PINNED_MODEL("pinned_model"), PREFERRED_MODEL("preferred_model"), RUNTIME("runtime");
        private final String tag;
        RoutingMode(String tag) { this.tag = tag; }
        String tag() { return tag; }
    }

    public enum RoutingOutcome {
        SELECTED("selected"), NO_CANDIDATE("no_candidate"), POLICY_DENIED("policy_denied"),
        BUDGET_DENIED("budget_denied"), FALLBACK("fallback"), PIN_REJECTED("pin_rejected"), ROUTING_ERROR("routing_error");
        private final String tag;
        RoutingOutcome(String tag) { this.tag = tag; }
        String tag() { return tag; }
    }

    public enum DispatchOutcome {
        SUCCESS("success"), FAILURE("failure"), TIMEOUT("timeout"),
        CANCELLED("cancelled"), REJECTED("rejected");
        private final String tag;
        DispatchOutcome(String tag) { this.tag = tag; }
        String tag() { return tag; }
    }

    public enum ExecutionOutcome {
        SUCCESS("success"), FAILURE("failure"), TIMEOUT("timeout"), CANCELLED("cancelled");
        private final String tag;
        ExecutionOutcome(String tag) { this.tag = tag; }
        String tag() { return tag; }
    }

    public enum BudgetOutcome {
        RESERVED("reserved"), REJECTED("rejected"), RECONCILED("reconciled");
        private final String tag;
        BudgetOutcome(String tag) { this.tag = tag; }
        String tag() { return tag; }
    }
}
