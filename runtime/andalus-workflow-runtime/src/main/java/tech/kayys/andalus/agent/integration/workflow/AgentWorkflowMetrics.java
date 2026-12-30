package tech.kayys.andalus.agent.integration.workflow;

/**
 * Backend-neutral metrics for a bounded sample of an agent's workflow runs.
 *
 * @param totalRuns number of sampled runs attributed to the agent
 * @param completedRuns sampled runs completed successfully
 * @param failedRuns sampled runs that failed
 * @param averageDurationMs average duration across the sampled runs
 * @param successRate completed runs divided by sampled runs, or zero for an empty sample
 */
public record AgentWorkflowMetrics(
        int totalRuns,
        int completedRuns,
        int failedRuns,
        double averageDurationMs,
        double successRate) {
}
