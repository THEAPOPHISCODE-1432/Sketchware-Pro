package pro.sketchware.ai.security;

import org.junit.Test;

import java.util.Collections;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class EndpointValidatorTest {

    @Test
    public void validateBaseUrl_acceptsHttpsAndStripsTrailingSlashes() {
        assertEquals("https://api.openai.com/v1",
                EndpointValidator.validateBaseUrl("https://api.openai.com/v1/", false));
    }

    @Test(expected = IllegalArgumentException.class)
    public void validateBaseUrl_rejectsRemoteHttp() {
        EndpointValidator.validateBaseUrl("http://api.example.com/v1", false);
    }

    @Test(expected = IllegalArgumentException.class)
    public void validateBaseUrl_rejectsRemoteHttpEvenWithLocalhostFlag() {
        EndpointValidator.validateBaseUrl("http://api.example.com/v1", true);
    }

    @Test
    public void validateBaseUrl_allowsLoopbackHttpOnlyWhenOptedIn() {
        assertEquals("http://127.0.0.1:11434/v1",
                EndpointValidator.validateBaseUrl("http://127.0.0.1:11434/v1/", true));
        assertTrue(EndpointValidator.isLoopbackHost("localhost"));
        assertFalse(EndpointValidator.isLoopbackHost("example.com"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void validateBaseUrl_rejectsEmbeddedCredentials() {
        EndpointValidator.validateBaseUrl("https://user:pass@api.openai.com/v1", false);
    }

    @Test
    public void resolveEndpointUrl_handlesV1OverlapAndFullUrls() {
        assertEquals("https://api.openai.com/v1/chat/completions",
                EndpointValidator.resolveEndpointUrl("https://api.openai.com/v1/", "v1/chat/completions", false));
        assertEquals("https://api.openai.com/v1/chat/completions",
                EndpointValidator.resolveEndpointUrl("https://api.openai.com/v1", "/chat/completions", false));
        assertEquals("https://custom.example.com/inference/run",
                EndpointValidator.resolveEndpointUrl("https://api.openai.com/v1", "https://custom.example.com/inference/run", false));
    }

    @Test(expected = IllegalArgumentException.class)
    public void validateHeaders_rejectsCrlfInjection() {
        EndpointValidator.validateHeaders(Map.of("X-Test", "ok\r\nInjected: bad"));
    }

    @Test
    public void validateHeaders_acceptsValidHeader() {
        EndpointValidator.validateHeaders(Collections.singletonMap("X-Title", "Sketchware Pro"));
    }
}
