package tech.kayys.andalus.model.catalog;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.inference.catalog.ModelDescriptor;
import tech.kayys.andalus.inference.catalog.ModelDescriptorBatch;
import tech.kayys.andalus.inference.catalog.ModelDescriptorSource;
import tech.kayys.andalus.inference.catalog.ModelMetadataProvenance;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ModelCatalogManagerTest {

    private static final Instant NOW = Instant.parse("2026-11-29T03:20:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void publishesCompleteSnapshotAndRetainsLastKnownGoodForFailedSource() {
        AtomicBoolean fail = new AtomicBoolean(false);
        ModelDescriptorSource stable = source("provider-source", () ->
                CompletableFuture.completedFuture(batch("provider-source",
                        descriptor("provider-a", "model-a"))));
        ModelDescriptorSource intermittent = source("operator-source", () -> fail.get()
                ? CompletableFuture.failedFuture(new IllegalStateException("private endpoint detail"))
                : CompletableFuture.completedFuture(batch("operator-source",
                        descriptor("provider-b", "model-b"))));

        ModelCatalogManager manager = manager(List.of(stable, intermittent));

        var first = manager.refresh().toCompletableFuture().join();
        assertTrue(first.published());
        assertEquals(1, first.generation());
        assertEquals(2, manager.snapshot().modelCount());

        fail.set(true);
        var second = manager.refresh().toCompletableFuture().join();

        assertTrue(second.published());
        assertEquals(2, second.generation());
        assertEquals(2, manager.snapshot().modelCount());
        assertTrue(second.sources().get("operator-source").hasLastKnownGood());
        assertEquals("IllegalStateException", second.sources().get("operator-source").lastFailureType());
        assertTrue(second.sources().get("provider-source").hasLastKnownGood());
        assertFalse(second.sources().get("operator-source").lastFailureType().contains("private"));
    }

    @Test
    void successfulEmptyBatchRemovesPreviouslyPublishedModels() {
        AtomicBoolean empty = new AtomicBoolean(false);
        ModelDescriptorSource source = source("config", () -> CompletableFuture.completedFuture(
                empty.get()
                        ? batch("config")
                        : batch("config", descriptor("provider-a", "model-a"))));

        ModelCatalogManager manager = manager(List.of(source));
        manager.refresh().toCompletableFuture().join();
        assertEquals(1, manager.snapshot().modelCount());

        empty.set(true);
        var report = manager.refresh().toCompletableFuture().join();

        assertTrue(report.published());
        assertEquals(0, manager.snapshot().modelCount());
        assertTrue(report.sources().get("config").hasLastKnownGood());
    }

    @Test
    void rejectsCrossSourceIdentityConflictWithoutPublishingOrReplacingLastGood() {
        AtomicBoolean conflict = new AtomicBoolean(false);
        ModelDescriptorSource first = source("source-a", () -> CompletableFuture.completedFuture(
                batch("source-a", descriptor("provider-a", "model-a"))));
        ModelDescriptorSource second = source("source-b", () -> CompletableFuture.completedFuture(
                batch("source-b", descriptor(conflict.get() ? "provider-a" : "provider-b",
                        conflict.get() ? "model-a" : "model-b"))));

        ModelCatalogManager manager = manager(List.of(first, second));
        manager.refresh().toCompletableFuture().join();
        var before = manager.snapshot();

        conflict.set(true);
        var report = manager.refresh().toCompletableFuture().join();

        assertFalse(report.published());
        assertEquals("Catalog validation rejected this refresh transaction", report.catalogFailure());
        assertSame(before, manager.snapshot());
        assertEquals(1, report.generation());
        assertEquals("CatalogConflict", report.sources().get("source-a").lastFailureType());
        assertEquals("CatalogConflict", report.sources().get("source-b").lastFailureType());
    }

    @Test
    void concurrentRefreshCallersShareOneInFlightRefresh() {
        AtomicInteger calls = new AtomicInteger();
        CompletableFuture<ModelDescriptorBatch> pending = new CompletableFuture<>();
        ModelDescriptorSource source = source("delayed", () -> {
            calls.incrementAndGet();
            return pending;
        });
        ModelCatalogManager manager = manager(List.of(source));

        CompletionStage<ModelCatalogManager.RefreshReport> first = manager.refresh();
        CompletionStage<ModelCatalogManager.RefreshReport> second = manager.refresh();

        assertSame(first, second);
        assertEquals(1, calls.get());

        pending.complete(batch("delayed", descriptor("provider-a", "model-a")));
        assertTrue(first.toCompletableFuture().join().published());
    }

    @Test
    void timesOutSlowSourcesWithoutBlockingOtherSources() {
        ModelDescriptorSource slow = source("slow", () -> new CompletableFuture<>());
        ModelDescriptorSource fast = source("fast", () -> CompletableFuture.completedFuture(
                batch("fast", descriptor("provider-a", "model-a"))));
        ModelCatalogManager manager = new ModelCatalogManager(
                List.of(slow, fast), Duration.ofMillis(100), CLOCK);

        var report = manager.refresh().toCompletableFuture().join();

        assertTrue(report.published());
        assertEquals(1, manager.snapshot().modelCount());
        assertEquals("TimeoutException", report.sources().get("slow").lastFailureType());
        assertTrue(report.sources().get("fast").hasLastKnownGood());
    }

    @Test
    void rejectsBatchWhoseSourceIdentityDoesNotMatchRegistration() {
        ModelDescriptorSource mismatched = source("registered-source", () ->
                CompletableFuture.completedFuture(batch("different-source",
                        descriptor("provider-a", "model-a"))));
        ModelCatalogManager manager = manager(List.of(mismatched));

        var report = manager.refresh().toCompletableFuture().join();

        assertFalse(report.published());
        assertEquals(0, manager.snapshot().modelCount());
        assertEquals("IllegalArgumentException",
                report.sources().get("registered-source").lastFailureType());
    }

    @Test
    void rejectsDuplicateSourceIdsAndInvalidTimeout() {
        ModelDescriptorSource one = source("duplicate", () -> CompletableFuture.completedFuture(batch("duplicate")));
        ModelDescriptorSource two = source("duplicate", () -> CompletableFuture.completedFuture(batch("duplicate")));

        assertThrows(IllegalArgumentException.class,
                () -> new ModelCatalogManager(List.of(one, two), Duration.ofSeconds(1), CLOCK));
        assertThrows(IllegalArgumentException.class,
                () -> new ModelCatalogManager(List.of(one), Duration.ZERO, CLOCK));
    }

    private static ModelCatalogManager manager(List<ModelDescriptorSource> sources) {
        return new ModelCatalogManager(sources, Duration.ofSeconds(2), CLOCK);
    }

    private static ModelDescriptorSource source(
            String id,
            java.util.function.Supplier<CompletionStage<ModelDescriptorBatch>> supplier) {
        return new ModelDescriptorSource() {
            @Override
            public String sourceId() {
                return id;
            }

            @Override
            public CompletionStage<ModelDescriptorBatch> describeModels() {
                return supplier.get();
            }
        };
    }

    private static ModelDescriptorBatch batch(String sourceId, ModelDescriptor... descriptors) {
        return new ModelDescriptorBatch(sourceId, NOW, List.of(descriptors));
    }

    private static ModelDescriptor descriptor(String providerId, String modelId) {
        return new ModelDescriptor(
                providerId,
                modelId,
                Optional.empty(),
                Optional.empty(),
                Set.of(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                ModelMetadataProvenance.observedFromProvider(NOW));
    }
}
