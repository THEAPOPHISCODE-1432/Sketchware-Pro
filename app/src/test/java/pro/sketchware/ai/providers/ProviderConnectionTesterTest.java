package pro.sketchware.ai.providers;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.ProviderPreset;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class ProviderConnectionTesterTest {

    @Test
    public void testConnection_discoversOpenAiModelsAndSendsBearerAndCustomHeaders() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"data\":[{\"id\":\"gpt-4o\"},{\"id\":\"gpt-4o-mini\"}]}")
                    .build());
            server.start();

            AiProviderConfig config = new AiProviderConfig.Builder()
                    .name("Test OpenAI")
                    .preset(ProviderPreset.OPENAI_COMPATIBLE)
                    .baseUrl(server.url("/v1").toString())
                    .allowLocalCleartext(true)
                    .authType(AuthType.BEARER_TOKEN)
                    .modelId("gpt-4o")
                    .build();

            ProviderConnectionTester tester = new ProviderConnectionTester();
            ProviderConnectionTester.ConnectionResult result = tester.testConnection(
                    config, "sk-test-token-9999", Map.of("X-App", "SketchwarePro"));

            assertTrue(result.isSuccess());
            assertEquals(200, result.getHttpCode());
            assertEquals(List.of("gpt-4o", "gpt-4o-mini"), result.getDiscoveredModels());

            RecordedRequest req = server.takeRequest(2, TimeUnit.SECONDS);
            assertNotNull(req);
            assertEquals("GET", req.getMethod());
            assertEquals("/v1/models", req.getTarget());
            assertEquals("Bearer sk-test-token-9999", req.getHeaders().get("Authorization"));
            assertEquals("SketchwarePro", req.getHeaders().get("X-App"));
        }
    }

    @Test
    public void testConnection_fallsBackToChatEndpointWhenModelsReturns404() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder().code(404).body("{\"error\":\"not found\"}").build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}")
                    .build());
            server.start();

            AiProviderConfig config = new AiProviderConfig.Builder()
                    .name("Custom Server")
                    .preset(ProviderPreset.CUSTOM_URL)
                    .baseUrl(server.url("/custom").toString())
                    .chatCompletionsPath("inference/chat")
                    .modelsPath("models")
                    .allowLocalCleartext(true)
                    .authType(AuthType.API_KEY_HEADER)
                    .authHeaderName("x-api-key")
                    .modelId("custom-1")
                    .build();

            ProviderConnectionTester.ConnectionResult result =
                    new ProviderConnectionTester().testConnection(config, "key-abc-1234", null);

            assertTrue(result.isSuccess());
            assertEquals(200, result.getHttpCode());

            RecordedRequest first = server.takeRequest(2, TimeUnit.SECONDS);
            RecordedRequest second = server.takeRequest(2, TimeUnit.SECONDS);
            assertNotNull(first);
            assertNotNull(second);
            assertEquals("/custom/models", first.getTarget());
            assertEquals("POST", second.getMethod());
            assertEquals("/custom/inference/chat", second.getTarget());
            assertEquals("key-abc-1234", second.getHeaders().get("x-api-key"));
        }
    }

    @Test
    public void testConnection_redactsSecretFromServerErrorResponse() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(401)
                    .body("{\"error\":{\"message\":\"Invalid key sk-secret-leak-9999\"}}")
                    .build());
            server.start();

            AiProviderConfig config = new AiProviderConfig.Builder()
                    .name("Unauthorized")
                    .baseUrl(server.url("/v1").toString())
                    .allowLocalCleartext(true)
                    .build();

            ProviderConnectionTester.ConnectionResult result =
                    new ProviderConnectionTester().testConnection(config, "sk-secret-leak-9999", null);

            assertFalse(result.isSuccess());
            assertEquals(401, result.getHttpCode());
            assertFalse(result.getMessage().contains("sk-secret-leak-9999"));
            assertTrue(result.getMessage().contains("[REDACTED]"));
        }
    }

    @Test
    public void testConnection_blocksRemoteCleartextHttp() {
        AiProviderConfig config = new AiProviderConfig.Builder()
                .name("Insecure Remote")
                .baseUrl("http://api.example.com/v1")
                .allowLocalCleartext(true)
                .build();

        ProviderConnectionTester.ConnectionResult result =
                new ProviderConnectionTester().testConnection(config, "sk-token-1234", null);

        assertFalse(result.isSuccess());
        assertEquals(0, result.getHttpCode());
        assertTrue(result.getMessage().contains("HTTPS"));
    }
}
