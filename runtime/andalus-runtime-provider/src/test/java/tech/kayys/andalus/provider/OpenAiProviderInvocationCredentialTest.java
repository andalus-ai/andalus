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

class OpenAiProviderInvocationCredentialTest {

    @Test
    void clearsCredentialWhenRequestConfigurationIsInvalid() {
        OpenAiProvider provider = new OpenAiProvider("not a valid URI", null, null, "gpt-test");
        char[] credential = "short-lived-secret".toCharArray();

        assertThrows(IllegalArgumentException.class, () -> provider.streamChatWithCredential(
                credential,
                List.of(),
                null,
                List.of(),
                0.0,
                16,
                event -> {
                }));

        assertArrayEquals(new char[credential.length], credential);
    }

    @Test
    void clearsCredentialWhenCredentialIsBlank() {
        OpenAiProvider provider = new OpenAiProvider("https://api.example.test", null, null, "gpt-test");
        char[] credential = "   ".toCharArray();

        assertThrows(IllegalArgumentException.class, () -> provider.streamChatWithCredential(
                credential,
                List.of(),
                null,
                List.of(),
                0.0,
                16,
                event -> {
                }));

        assertArrayEquals(new char[credential.length], credential);
    }

    @Test
    void sendsInvocationCredentialAndClearsCallerBufferAfterSuccessfulStream() throws Exception {
        AtomicReference<String> authorization = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] response = ("data: {\"choices\":[{\"delta\":{\"content\":\"ok\"},"
                    + "\"finish_reason\":\"stop\"}]}\n\n").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, response.length);
            try (var output = exchange.getResponseBody()) {
                output.write(response);
            }
        });
        server.start();

        try {
            OpenAiProvider provider = new OpenAiProvider(
                    "http://127.0.0.1:" + server.getAddress().getPort(), null, null, "gpt-test");
            char[] credential = "invocation-secret".toCharArray();
            AtomicReference<String> streamedText = new AtomicReference<>();

            provider.streamChatWithCredential(
                    credential,
                    List.of(),
                    null,
                    List.of(),
                    0.0,
                    16,
                    event -> {
                        if (event instanceof StreamEvent.TextDelta delta) {
                            streamedText.set(delta.text());
                        }
                    });

            assertEquals("Bearer invocation-secret", authorization.get());
            assertEquals("ok", streamedText.get());
            assertArrayEquals(new char[credential.length], credential);
        } finally {
            server.stop(0);
        }
    }
}
