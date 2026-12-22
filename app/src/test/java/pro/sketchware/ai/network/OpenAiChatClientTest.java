package pro.sketchware.ai.network;

import androidx.annotation.NonNull;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiToolDefinition;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.ProviderPreset;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class OpenAiChatClientTest {

    @Test
    public void sendChat_streamsSseDeltasAndUsageAndVerifiesRequestJson() throws Exception {
        String sseBody = ""
                + "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\",\"content\":\"Hello \"}}]}\n\n"
                + ": keepalive comment\n\n"
                + "data: {\"choices\":[{\"delta\":{\"content\":\"Sketchware!\"}}]}\n\n"
                + "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":5,\"total_tokens\":17}}\n\n"
                + "data: [DONE]\n\n";

        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "text/event-stream; charset=utf-8")
                    .body(sseBody)
                    .build());
            server.start();

            AiProviderConfig config = new AiProviderConfig.Builder()
                    .name("Test OpenAI")
                    .preset(ProviderPreset.OPENAI_COMPATIBLE)
                    .baseUrl(server.url("/v1").toString())
                    .allowLocalCleartext(true)
                    .authType(AuthType.BEARER_TOKEN)
                    .modelId("gpt-4o-mini")
                    .temperature(0.3)
                    .maxTokens(2048)
                    .streamingEnabled(true)
                    .build();

            AiToolDefinition readTool = new AiToolDefinition(
                    "read_file",
                    "Read a project source file",
                    "{\"type\":\"object\",\"properties\":{\"path\":{\"type\":\"string\"}},\"required\":[\"path\"]}"
            );

            AiChatRequest chatRequest = new AiChatRequest.Builder()
                    .messages(List.of(
                            ChatMessage.system("Be concise."),
                            ChatMessage.user("Say hi")
                    ))
                    .tools(List.of(readTool))
                    .modelOverride("gpt-4o")
                    .build();

            List<String> deltas = Collections.synchronizedList(new ArrayList<>());
            AtomicReference<ChatMessage> completed = new AtomicReference<>();
            AtomicReference<AiChatListener.UsageInfo> usageRef = new AtomicReference<>();
            AtomicReference<String> errorRef = new AtomicReference<>();
            CountDownLatch startedLatch = new CountDownLatch(1);

            OpenAiChatClient client = new OpenAiChatClient();
            AiChatHandle handle = client.sendChat(
                    config,
                    "sk-stream-secret-1234",
                    Map.of("X-Custom", "hdr-secret-99"),
                    chatRequest,
                    new AiChatListener() {
                        @Override
                        public void onStarted() {
                            startedLatch.countDown();
                        }

                        @Override
                        public void onDelta(@NonNull String textDelta) {
                            deltas.add(textDelta);
                        }

                        @Override
                        public void onComplete(@NonNull ChatMessage assistantMessage, @NonNull UsageInfo usage) {
                            completed.set(assistantMessage);
                            usageRef.set(usage);
                        }

                        @Override
                        public void onCancelled(@NonNull String partialContent) {
                            errorRef.set("unexpected cancel");
                        }

                        @Override
                        public void onError(@NonNull String sanitizedError, int httpCode) {
                            errorRef.set(sanitizedError);
                        }
                    }
            );

            assertTrue(handle.await(5, TimeUnit.SECONDS));
            assertTrue(startedLatch.await(1, TimeUnit.SECONDS));
            assertNull(errorRef.get());
            assertEquals(List.of("Hello ", "Sketchware!"), deltas);
            assertNotNull(completed.get());
            assertEquals("Hello Sketchware!", completed.get().getContent());
            assertEquals("gpt-4o", completed.get().getModelId());
            assertEquals(ChatMessage.Status.COMPLETE, completed.get().getStatus());
            assertNotNull(usageRef.get());
            assertEquals(12, usageRef.get().promptTokens);
            assertEquals(5, usageRef.get().completionTokens);
            assertEquals(17, usageRef.get().totalTokens);

            RecordedRequest req = server.takeRequest(2, TimeUnit.SECONDS);
            assertNotNull(req);
            assertEquals("POST", req.getMethod());
            assertEquals("/v1/chat/completions", req.getTarget());
            assertEquals("Bearer sk-stream-secret-1234", req.getHeaders().get("Authorization"));
            assertEquals("hdr-secret-99", req.getHeaders().get("X-Custom"));

            JsonObject sentJson = JsonParser.parseString(req.getBody().utf8()).getAsJsonObject();
            assertEquals("gpt-4o", sentJson.get("model").getAsString());
            assertTrue(sentJson.get("stream").getAsBoolean());
            assertEquals(0.3, sentJson.get("temperature").getAsDouble(), 0.001);
            assertEquals(2048, sentJson.get("max_tokens").getAsInt());
            JsonArray sentMessages = sentJson.getAsJsonArray("messages");
            assertEquals(2, sentMessages.size());
            assertEquals("system", sentMessages.get(0).getAsJsonObject().get("role").getAsString());
            assertEquals("user", sentMessages.get(1).getAsJsonObject().get("role").getAsString());
            JsonArray sentTools = sentJson.getAsJsonArray("tools");
            assertEquals(1, sentTools.size());
            assertEquals("read_file", sentTools.get(0).getAsJsonObject()
                    .getAsJsonObject("function").get("name").getAsString());
        }
    }

    @Test
    public void sendChat_assemblesStreamingToolCalls() throws Exception {
        String sseBody = ""
                + "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"function\":{\"name\":\"edit_file\",\"arguments\":\"{\\\"path\\\":\\\"Main\"}}]}}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\".java\\\"}\"}}]}}]}\n\n"
                + "data: [DONE]\n\n";

        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "text/event-stream")
                    .body(sseBody)
                    .build());
            server.start();

            AiProviderConfig config = new AiProviderConfig.Builder()
                    .name("Tool Provider")
                    .baseUrl(server.url("/v1").toString())
                    .allowLocalCleartext(true)
                    .authType(AuthType.NONE)
                    .modelId("agent-model")
                    .streamingEnabled(true)
                    .build();

            AtomicReference<ChatMessage> completed = new AtomicReference<>();
            OpenAiChatClient client = new OpenAiChatClient();
            AiChatHandle handle = client.sendChat(
                    config,
                    null,
                    Collections.emptyMap(),
                    new AiChatRequest.Builder().messages(List.of(ChatMessage.user("Fix file"))).build(),
                    new AiChatListener() {
                        @Override
                        public void onDelta(@NonNull String textDelta) {
                        }

                        @Override
                        public void onComplete(@NonNull ChatMessage assistantMessage, @NonNull UsageInfo usage) {
                            completed.set(assistantMessage);
                        }

                        @Override
                        public void onCancelled(@NonNull String partialContent) {
                        }

                        @Override
                        public void onError(@NonNull String sanitizedError, int httpCode) {
                        }
                    }
            );

            assertTrue(handle.await(5, TimeUnit.SECONDS));
            assertNotNull(completed.get());
            assertEquals(1, completed.get().getToolCalls().size());
            assertEquals("call_1", completed.get().getToolCalls().get(0).getId());
            assertEquals("edit_file", completed.get().getToolCalls().get(0).getName());
            assertEquals("{\"path\":\"Main.java\"}", completed.get().getToolCalls().get(0).getArgumentsJson());
        }
    }

    @Test
    public void sendChat_handlesNonStreamingJsonResponse() throws Exception {
        String jsonBody = ""
                + "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Done building XML.\"}}],"
                + "\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":4,\"total_tokens\":14}}";

        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "application/json")
                    .body(jsonBody)
                    .build());
            server.start();

            AiProviderConfig config = new AiProviderConfig.Builder()
                    .name("Custom NonStream")
                    .preset(ProviderPreset.CUSTOM_URL)
                    .baseUrl(server.url("/api").toString())
                    .chatCompletionsPath("generate")
                    .allowLocalCleartext(true)
                    .authType(AuthType.API_KEY_HEADER)
                    .authHeaderName("X-Api-Key")
                    .modelId("custom-1")
                    .streamingEnabled(true)
                    .build();

            AtomicReference<ChatMessage> completed = new AtomicReference<>();
            OpenAiChatClient client = new OpenAiChatClient();
            AiChatHandle handle = client.sendChat(
                    config,
                    "secret-key-xyz",
                    Collections.emptyMap(),
                    new AiChatRequest.Builder()
                            .messages(List.of(ChatMessage.user("Generate XML")))
                            .streamOverride(false)
                            .build(),
                    new AiChatListener() {
                        @Override
                        public void onDelta(@NonNull String textDelta) {
                        }

                        @Override
                        public void onComplete(@NonNull ChatMessage assistantMessage, @NonNull UsageInfo usage) {
                            completed.set(assistantMessage);
                        }

                        @Override
                        public void onCancelled(@NonNull String partialContent) {
                        }

                        @Override
                        public void onError(@NonNull String sanitizedError, int httpCode) {
                        }
                    }
            );

            assertTrue(handle.await(5, TimeUnit.SECONDS));
            assertNotNull(completed.get());
            assertEquals("Done building XML.", completed.get().getContent());

            RecordedRequest req = server.takeRequest(2, TimeUnit.SECONDS);
            assertNotNull(req);
            assertEquals("/api/generate", req.getTarget());
            assertEquals("secret-key-xyz", req.getHeaders().get("X-Api-Key"));
            JsonObject sentJson = JsonParser.parseString(req.getBody().utf8()).getAsJsonObject();
            assertFalse(sentJson.get("stream").getAsBoolean());
        }
    }

    @Test
    public void sendChat_cancelsInFlightStreamAndReportsPartialContent() throws Exception {
        String sseBody = ""
                + "data: {\"choices\":[{\"delta\":{\"content\":\"Partial\"}}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{\"content\":\" ShouldNotAppear\"}}]}\n\n"
                + "data: [DONE]\n\n";

        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "text/event-stream")
                    .body(sseBody)
                    .build());
            server.start();

            AiProviderConfig config = new AiProviderConfig.Builder()
                    .name("Cancel Test")
                    .baseUrl(server.url("/v1").toString())
                    .allowLocalCleartext(true)
                    .authType(AuthType.NONE)
                    .modelId("m1")
                    .streamingEnabled(true)
                    .build();

            AtomicReference<AiChatHandle> handleRef = new AtomicReference<>();
            CountDownLatch handleAssigned = new CountDownLatch(1);
            AtomicReference<String> cancelledPartial = new AtomicReference<>();
            AtomicReference<ChatMessage> completedRef = new AtomicReference<>();

            OpenAiChatClient client = new OpenAiChatClient();
            AiChatHandle handle = client.sendChat(
                    config,
                    null,
                    Collections.emptyMap(),
                    new AiChatRequest.Builder().messages(List.of(ChatMessage.user("Stream"))).build(),
                    new AiChatListener() {
                        @Override
                        public void onDelta(@NonNull String textDelta) {
                            try {
                                handleAssigned.await(2, TimeUnit.SECONDS);
                            } catch (InterruptedException ignored) {
                            }
                            AiChatHandle h = handleRef.get();
                            if (h != null) {
                                h.cancel();
                            }
                        }

                        @Override
                        public void onComplete(@NonNull ChatMessage assistantMessage, @NonNull UsageInfo usage) {
                            completedRef.set(assistantMessage);
                        }

                        @Override
                        public void onCancelled(@NonNull String partialContent) {
                            cancelledPartial.set(partialContent);
                        }

                        @Override
                        public void onError(@NonNull String sanitizedError, int httpCode) {
                        }
                    }
            );
            handleRef.set(handle);
            handleAssigned.countDown();

            assertTrue(handle.await(5, TimeUnit.SECONDS));
            assertNull(completedRef.get());
            assertEquals("Partial", cancelledPartial.get());
            assertTrue(handle.isCancelled());
        }
    }

    @Test
    public void sendChat_redactsSecretsInHttpErrors() throws Exception {
        String apiKey = "sk-ultra-secret-token-777";
        String customSecret = "internal-proxy-secret-888";

        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(401)
                    .addHeader("Content-Type", "application/json")
                    .body("{\"error\":{\"message\":\"Rejected key " + apiKey + " and header " + customSecret + "\"}}")
                    .build());
            server.start();

            AiProviderConfig config = new AiProviderConfig.Builder()
                    .name("Err Test")
                    .baseUrl(server.url("/v1").toString())
                    .allowLocalCleartext(true)
                    .authType(AuthType.BEARER_TOKEN)
                    .modelId("m1")
                    .build();

            AtomicReference<String> errorRef = new AtomicReference<>();
            AtomicInteger codeRef = new AtomicInteger();

            OpenAiChatClient client = new OpenAiChatClient();
            AiChatHandle handle = client.sendChat(
                    config,
                    apiKey,
                    Map.of("X-Proxy-Auth", customSecret),
                    new AiChatRequest.Builder().messages(List.of(ChatMessage.user("Hi"))).build(),
                    new AiChatListener() {
                        @Override
                        public void onDelta(@NonNull String textDelta) {
                        }

                        @Override
                        public void onComplete(@NonNull ChatMessage assistantMessage, @NonNull UsageInfo usage) {
                        }

                        @Override
                        public void onCancelled(@NonNull String partialContent) {
                        }

                        @Override
                        public void onError(@NonNull String sanitizedError, int httpCode) {
                            errorRef.set(sanitizedError);
                            codeRef.set(httpCode);
                        }
                    }
            );

            assertTrue(handle.await(5, TimeUnit.SECONDS));
            assertEquals(401, codeRef.get());
            assertNotNull(errorRef.get());
            assertFalse(errorRef.get().contains(apiKey));
            assertFalse(errorRef.get().contains(customSecret));
            assertTrue(errorRef.get().contains("[REDACTED]"));
        }
    }
}
