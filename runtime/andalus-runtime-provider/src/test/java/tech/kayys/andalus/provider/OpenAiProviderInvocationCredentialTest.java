package tech.kayys.andalus.provider;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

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
}
