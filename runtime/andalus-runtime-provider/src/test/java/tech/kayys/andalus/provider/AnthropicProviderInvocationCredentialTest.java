package tech.kayys.andalus.provider;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

class AnthropicProviderInvocationCredentialTest {

    @Test
    void clearsCredentialWhenRequestConfigurationIsInvalid() {
        AnthropicProvider provider = new AnthropicProvider("not a valid URI", null, null, "claude-test");
        char[] credential = "short-lived-secret".toCharArray();

        assertThrows(IllegalArgumentException.class, () -> provider.streamChatWithCredential(
                credential, List.of(), null, List.of(), 0.0, 16, event -> { }));

        assertArrayEquals(new char[credential.length], credential);
    }

    @Test
    void clearsCredentialWhenCredentialIsBlank() {
        AnthropicProvider provider = new AnthropicProvider("https://api.example.test", null, null, "claude-test");
        char[] credential = "   ".toCharArray();

        assertThrows(IllegalArgumentException.class, () -> provider.streamChatWithCredential(
                credential, List.of(), null, List.of(), 0.0, 16, event -> { }));

        assertArrayEquals(new char[credential.length], credential);
    }

    @Test
    void sendsInvocationCredentialAndClearsCallerBufferAfterSuccessfulStream() throws Exception {
        AtomicReference<String> apiKey = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", exchange -> {
            apiKey.set(exchange.getRequestHeaders().getFirst("x-api-key"));
            byte[] response = ("event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, response.length);
            try (var output = exchange.getResponseBody()) {
                output.write(response);
            }
        });
        server.start();

        try {
            AnthropicProvider provider = new AnthropicProvider(
                    "http://127.0.0.1:" + server.getAddress().getPort(), null, null, "claude-test");
            char[] credential = "invocation-secret".toCharArray();

            provider.streamChatWithCredential(
                    credential, List.of(), null, List.of(), 0.0, 16, event -> { });

            assertEquals("invocation-secret", apiKey.get());
            assertArrayEquals(new char[credential.length], credential);
        } finally {
            server.stop(0);
        }
    }
}
