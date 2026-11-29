package tech.kayys.andalus.execution;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.concurrent.atomic.AtomicReference;
import tech.kayys.andalus.execution.governance.PolicyDecision;
import tech.kayys.andalus.execution.governance.PolicyEvaluationContext;
import tech.kayys.andalus.execution.governance.ToolPermissionContext;
import tech.kayys.andalus.execution.governance.ToolPolicy;
import tech.kayys.andalus.tool.ToolInvocation;

/** Captures the complete policy context so the integration test can verify identity propagation. */
@ApplicationScoped
public class WorkspacePolicyProbe implements ToolPolicy {
    static final AtomicReference<PolicyEvaluationContext> LAST = new AtomicReference<>();

    @Override public String id() { return "workspace-integration-context-probe"; }
    @Override public int priority() { return 1; }

    @Override
    public PolicyDecision evaluate(ToolInvocation invocation, ToolPermissionContext context) {
        return PolicyDecision.allow(id(), "integration probe");
    }

    @Override
    public PolicyDecision evaluate(PolicyEvaluationContext context) {
        LAST.set(context);
        return PolicyDecision.allow(id(), "integration probe");
    }
}
