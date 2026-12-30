package tech.kayys.andalus.embedding;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.embedding.executor.EmbeddingNodeExecutor;
import tech.kayys.andalus.embedding.node.EmbeddingNodeProvider;
import tech.kayys.andalus.plugin.spi.node.NodeProvider;
import tech.kayys.gamelan.executor.NodeExecutor;

import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Protects the existing service-loader contracts while the embedding module
 * is prepared for optional adapter extraction.
 */
class EmbeddingServiceRegistrationTest {

    @Test
    void registersAndalusNodeProvider() {
        assertTrue(ServiceLoader.load(NodeProvider.class)
                .stream()
                .anyMatch(provider -> provider.type().equals(EmbeddingNodeProvider.class)));
    }

    @Test
    void registersGamelanNodeExecutor() {
        assertTrue(ServiceLoader.load(NodeExecutor.class)
                .stream()
                .anyMatch(provider -> provider.type().equals(EmbeddingNodeExecutor.class)));
    }
}
