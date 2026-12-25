package tech.kayys.andalus.harness.inference.planning;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.harness.inference.InferenceConstraints;
import tech.kayys.andalus.harness.inference.InferenceInputRequirements;
import tech.kayys.andalus.harness.inference.InferenceOutputRequirements;
import tech.kayys.andalus.harness.inference.InferenceRequirement;
import tech.kayys.andalus.harness.inference.InferenceTask;
import tech.kayys.andalus.harness.inference.health.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ProviderHealthPlanningTest {

    @Test
    void unpinnedDirectPlanningExcludesUnavailableProvider() {
        var candidates = List.of(
                candidate("model-a", "provider-a"),
                candidate("model-a", "provider-b"));
        var snapshot = snapshot(
                observation("provider-a", ProviderHealthState.UNAVAILABLE),
                observation("provider-b", ProviderHealthState.HEALTHY));
        var planner = new DefaultInferencePlanner(candidates, PlanningStrategy.DIRECT,
                DeploymentMode.HYBRID, () -> snapshot, ProviderHealthPolicy.REQUIRE_KNOWN);

        var result = planner.plan(InferenceRequirement.forGeneration(null)).toCompletableFuture().join();

        assertTrue(result.isSuccess());
        assertEquals("provider-b", result.plan().orElseThrow().providerId().orElseThrow());
        assertTrue(result.exclusions().stream()
                .anyMatch(exclusion -> "PROVIDER_HEALTH_UNAVAILABLE".equals(exclusion.reason())));
    }

    @Test
    void adaptivePlanningRanksHealthyAheadOfDegradedBeforeLatencyAndCost() {
        var candidates = List.of(
                candidate("model-a", "provider-a"),
                candidate("model-a", "provider-b"));
        var snapshot = snapshot(
                observation("provider-a", ProviderHealthState.DEGRADED),
                observation("provider-b", ProviderHealthState.HEALTHY));
        var planner = new DefaultInferencePlanner(candidates, PlanningStrategy.ADAPTIVE,
                DeploymentMode.HYBRID, () -> snapshot, ProviderHealthPolicy.REQUIRE_KNOWN);
        var adaptive = new InferenceRequirement(
                InferenceTask.GENERATION, Set.of("text-generation"),
                Optional.empty(), Optional.empty(),
                InferenceInputRequirements.empty(), InferenceOutputRequirements.text(),
                InferenceConstraints.defaults(), Map.of("strategy", "ADAPTIVE"));

        var result = planner.plan(adaptive).toCompletableFuture().join();

        assertTrue(result.isSuccess());
        assertEquals("provider-b", result.plan().orElseThrow().providerId().orElseThrow());
    }

    @Test
    void unavailablePinnedProviderFailsWithoutSelectingAnotherProvider() {
        var candidates = List.of(
                candidate("model-a", "provider-a"),
                candidate("model-a", "provider-b"));
        var snapshot = snapshot(
                observation("provider-a", ProviderHealthState.UNAVAILABLE),
                observation("provider-b", ProviderHealthState.HEALTHY));
        var planner = new DefaultInferencePlanner(candidates, PlanningStrategy.DIRECT,
                DeploymentMode.HYBRID, () -> snapshot, ProviderHealthPolicy.REQUIRE_KNOWN);
        var pinned = new InferenceRequirement(
                InferenceTask.GENERATION, Set.of("text-generation"),
                Optional.of("model-a"), Optional.of("provider-a"),
                InferenceInputRequirements.empty(), InferenceOutputRequirements.text(),
                InferenceConstraints.defaults(), Map.of());

        var result = planner.plan(pinned).toCompletableFuture().join();

        assertFalse(result.isSuccess());
        assertEquals(InferencePlanningStatus.PROVIDER_UNAVAILABLE, result.status());
        assertTrue(result.exclusions().stream()
                .anyMatch(exclusion -> "PROVIDER_HEALTH_UNAVAILABLE".equals(exclusion.reason())));
    }

    @Test
    void expiredHealthObservationIsUnknownAndCannotSatisfyRequireKnown() {
        var stale = new ProviderHealthObservation("provider-a", ProviderHealthState.HEALTHY,
                Instant.now().minusSeconds(30), Instant.now().minusSeconds(1), Optional.empty());
        var planner = new DefaultInferencePlanner(
                List.of(candidate("model-a", "provider-a")), PlanningStrategy.DIRECT,
                DeploymentMode.HYBRID,
                () -> new ProviderHealthSnapshot(Map.of("provider-a", stale)),
                ProviderHealthPolicy.REQUIRE_KNOWN);

        var result = planner.plan(InferenceRequirement.forGeneration(null)).toCompletableFuture().join();

        assertFalse(result.isSuccess());
        assertTrue(result.exclusions().stream()
                .anyMatch(exclusion -> "PROVIDER_HEALTH_UNKNOWN".equals(exclusion.reason())));
    }

    private static InferenceCandidate candidate(String model, String provider) {
        return InferenceCandidate.described(model, provider, Set.of("text-generation"),
                InferenceCandidateMetadata.unknown());
    }

    private static ProviderHealthObservation observation(String provider, ProviderHealthState state) {
        Instant now = Instant.now();
        return new ProviderHealthObservation(provider, state, now.minusSeconds(1),
                now.plusSeconds(30), Optional.empty());
    }

    private static ProviderHealthSnapshot snapshot(ProviderHealthObservation... observations) {
        Map<String, ProviderHealthObservation> values = new java.util.HashMap<>();
        for (var observation : observations) values.put(observation.providerId(), observation);
        return new ProviderHealthSnapshot(values);
    }
}
