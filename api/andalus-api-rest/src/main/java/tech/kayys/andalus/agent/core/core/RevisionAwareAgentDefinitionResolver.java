package tech.kayys.andalus.agent.core.core;

import java.util.Optional;
import tech.kayys.andalus.agent.spi.AgentRequest;
import tech.kayys.andalus.core.AgentDefinition;
import tech.kayys.andalus.execution.AgentCallerContext;
import tech.kayys.andalus.execution.AgentDefinitionRevision;

/**
 * Optional resolver capability for hosts that own immutable published agent revisions.
 *
 * <p>The original {@link AgentDefinitionResolver} remains the compatibility contract.
 * Implementations that can capture a revision in the same tenant-authorized lookup
 * may implement this interface; legacy resolver lambdas remain valid.</p>
 */
@FunctionalInterface
public interface RevisionAwareAgentDefinitionResolver extends AgentDefinitionResolver {

    Optional<Resolution> resolveWithRevision(
            String agentId, AgentRequest request, AgentCallerContext caller);

    @Override
    default Optional<AgentDefinition> resolve(
            String agentId, AgentRequest request, AgentCallerContext caller) {
        return resolveWithRevision(agentId, request, caller).map(Resolution::definition);
    }

    /**
     * Result of one host-owned resolution operation. A null revision is permitted
     * only for definitions that are not backed by an immutable published revision.
     */
    record Resolution(AgentDefinition definition, AgentDefinitionRevision revision) {
        public Resolution {
            java.util.Objects.requireNonNull(definition, "definition");
        }
    }
}
