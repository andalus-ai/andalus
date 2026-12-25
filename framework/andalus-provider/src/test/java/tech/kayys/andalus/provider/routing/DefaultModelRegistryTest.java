package tech.kayys.andalus.provider.routing;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.resource.Modality;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DefaultModelRegistryTest {

    @Test
    void resolvesOnlyExactRegisteredModelIdentifiers() {
        DefaultModelRegistry registry = new DefaultModelRegistry();

        assertTrue(registry.findModel("gpt-4o").isPresent());
        assertTrue(registry.findModel("gpt-4").isEmpty());
        assertTrue(registry.findModel("gpt-4o-unknown").isEmpty());
        assertTrue(registry.findModel("claude-3-5-sonnet").isEmpty());
    }

    @Test
    void doesNotSynthesizeOperationalMetadataForUnknownModels() {
        DefaultModelRegistry registry = new DefaultModelRegistry();

        assertTrue(registry.findModel("some-new-model").isEmpty());
        assertTrue(registry.findModel("local-model-unknown").isEmpty());
    }

    @Test
    void preservesCaseSensitiveModelIdentifiers() {
        DefaultModelRegistry registry = new DefaultModelRegistry();
        ModelSpec spec = new ModelSpec(
                "Vendor/Model-X", "vendor", "vendor",
                Set.of(ModelCapability.TEXT_GENERATION),
                Set.of(Modality.TEXT), Set.of(Modality.TEXT),
                4096, 1024, 0.0, 0.0, 0, 0.0, true);

        registry.registerModel(spec);

        assertEquals(spec, registry.findModel("Vendor/Model-X").orElseThrow());
        assertTrue(registry.findModel("vendor/model-x").isEmpty());
    }

    @Test
    void rejectsInvalidRegistrationRatherThanSilentlyIgnoringIt() {
        DefaultModelRegistry registry = new DefaultModelRegistry();

        assertThrows(IllegalArgumentException.class, () -> registry.registerModel(null));
        assertThrows(IllegalArgumentException.class, () -> registry.registerModel(
                new ModelSpec(" ", "family", "provider", Set.of(), Set.of(), Set.of(),
                        1024, 512, 0.0, 0.0, 0, 0.0, true)));
        assertThrows(IllegalArgumentException.class, () -> registry.registerModel(
                new ModelSpec("valid-model", "family", " ", Set.of(), Set.of(), Set.of(),
                        1024, 512, 0.0, 0.0, 0, 0.0, true)));
    }

    @Test
    void returnsModelsInDeterministicOrder() {
        DefaultModelRegistry registry = new DefaultModelRegistry();
        var models = registry.listModels();

        assertEquals(models.stream().map(ModelSpec::modelId).sorted().toList(),
                models.stream().map(ModelSpec::modelId).toList());
    }
}
