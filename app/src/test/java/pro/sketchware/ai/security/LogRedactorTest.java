package pro.sketchware.ai.security;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LogRedactorTest {

    @Test
    public void maskSecret_masksShortAndLongSecretsSafely() {
        assertEquals("", LogRedactor.maskSecret(""));
        assertEquals("••••••", LogRedactor.maskSecret("123456"));
        assertEquals("••••7890", LogRedactor.maskSecret("sk-proj-1234567890"));
    }

    @Test
    public void redact_stripsBearerTokensApiKeysAndQuerySecrets() {
        String raw = "Authorization: Bearer my_secret_token_999 failed for sk-abcdef123456 "
                + "at https://example.com/v1?api_key=secret123&mode=fast";
        String redacted = LogRedactor.redact(raw, List.of("custom-secret-value"));
        assertFalse(redacted.contains("my_secret_token_999"));
        assertFalse(redacted.contains("sk-abcdef123456"));
        assertFalse(redacted.contains("secret123"));
        assertTrue(redacted.contains("[REDACTED]"));
    }

    @Test
    public void redact_replacesExplicitKnownSecrets() {
        String redacted = LogRedactor.redact("Error sending token xyz-998877 to server",
                List.of("xyz-998877"));
        assertEquals("Error sending token [REDACTED] to server", redacted);
    }
}
