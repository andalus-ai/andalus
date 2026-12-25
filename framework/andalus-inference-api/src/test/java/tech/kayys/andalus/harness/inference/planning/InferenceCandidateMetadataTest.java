package tech.kayys.andalus.harness.inference.planning;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.harness.inference.InferenceConstraints;
import tech.kayys.andalus.harness.inference.InferenceInputRequirements;
import tech.kayys.andalus.harness.inference.InferenceOutputRequirements;
import tech.kayys.andalus.harness.inference.InferenceRequirement;
import tech.kayys.andalus.harness.inference.InferenceTask;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InferenceCandidateMetadataTest {

    @Test
    void unknownContextLimitCannotSatisfyEstimatedInputConstraint() {
        InferenceCandidate candidate = unknownCandidate();
        DefaultInferencePlanner planner = new DefaultInferencePlanner(List.of(candidate), PlanningStrategy.DIRECT, DeploymentMode.HYBRID);
        InferenceRequirement requirement = requirement(InferenceInputRequirements.standard(100), InferenceOutputRequirements.text());

        InferencePlanningResult result = planner.plan(requirement).toCompletableFuture().join();

        assertFalse(result.isSuccess());
        assertTrue(result.exclusions().stream().anyMatch(e -> "UNKNOWN_CONTEXT_LIMIT".equals(e.reason())));
    }

    @Test
    void unknownStructuredOutputSupportCannotSatisfyJsonConstraint() {
        InferenceCandidate candidate = unknownCandidate();
        DefaultInferencePlanner planner = new DefaultInferencePlanner(List.of(candidate), PlanningStrategy.DIRECT, DeploymentMode.HYBRID);
        InferenceRequirement requirement = requirement(InferenceInputRequirements.empty(), InferenceOutputRequirements.json(null));

        InferencePlanningResult result = planner.plan(requirement).toCompletableFuture().join();

        assertFalse(result.isSuccess());
        assertTrue(result.exclusions().stream().anyMatch(e -> "UNKNOWN_STRUCTURED_OUTPUT_SUPPORT".equals(e.reason())));
    }

    @Test
    void unknownLocalityCannotSatisfyLocalOnlyConstraint() {
        InferenceCandidate candidate = unknownCandidate();
        DefaultInferencePlanner planner = new DefaultInferencePlanner(List.of(candidate), PlanningStrategy.DIRECT, DeploymentMode.LOCAL_ONLY);
        InferencePlanningResult result = planner.plan(requirement(InferenceInputRequirements.empty(), InferenceOutputRequirements.text()))
                .toCompletableFuture().join();

        assertFalse(result.isSuccess());
        assertTrue(result.exclusions().stream().anyMatch(e -> "UNKNOWN_DEPLOYMENT_LOCATION".equals(e.reason())));
    }

    @Test
    void explicitMetadataAllowsCandidateToSatisfyKnownConstraints() {
        InferenceCandidateMetadata metadata = new InferenceCandidateMetadata(
                Optional.of(true), Optional.of(4096L), Optional.of(1024L), Optional.of(true), Optional.of(true));
        InferenceCandidate candidate = InferenceCandidate.described(
                "known-model", "provider-a", Set.of("text-generation"), metadata);
        DefaultInferencePlanner planner = new DefaultInferencePlanner(List.of(candidate), PlanningStrategy.DIRECT, DeploymentMode.LOCAL_ONLY);

        InferencePlanningResult result = planner.plan(requirement(
                InferenceInputRequirements.standard(100), InferenceOutputRequirements.json(null)))
                .toCompletableFuture().join();

        assertTrue(result.isSuccess());
    }

    @Test
    void candidateIdentityIsUnambiguousForDelimiterContainingIds() {
        String first = InferenceCandidate.candidateIdFor("a:b", "c");
        String second = InferenceCandidate.candidateIdFor("a", "b:c");

        assertFalse(first.equals(second));
        assertTrue(first.startsWith("3:a:b"));
    }

    private static InferenceCandidate unknownCandidate() {
        return InferenceCandidate.described(
                "catalog-model", "provider-a", Set.of("text-generation"), InferenceCandidateMetadata.unknown());
    }

    private static InferenceRequirement requirement(
            InferenceInputRequirements input,
            InferenceOutputRequirements output) {
        return new InferenceRequirement(
                InferenceTask.GENERATION,
                Set.of("text-generation"),
                Optional.empty(),
                Optional.empty(),
                input,
                output,
                InferenceConstraints.defaults(),
                Map.of());
    }
}
