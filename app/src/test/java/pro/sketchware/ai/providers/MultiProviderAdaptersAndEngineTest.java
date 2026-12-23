package pro.sketchware.ai.providers;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.OkHttpClient;
import pro.sketchware.ai.auth.AuthenticationManager;
import pro.sketchware.ai.auth.OAuthManager;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.ProviderAuthMethod;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.network.AiChatHandle;
import pro.sketchware.ai.network.AiChatListener;
import pro.sketchware.ai.network.AiChatRequest;
import pro.sketchware.ai.security.SecretStore;
import pro.sketchware.ai.security.SecureCredentialStore;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MultiProviderAdaptersAndEngineTest {

    private static final class MemConfig implements AiProviderRepository.ConfigStorage {
        final Map<String, String> values = new HashMap<>();

        @Nullable
        @Override
        public String readString(@NonNull String key) {
            return values.get(key);
        }

        @Override
        public void writeString(@NonNull String key, @NonNull String value) {
            values.put(key, value);
        }
    }

    private static final class MemSecret implements SecretStore {
        final Map<String, String> map = new HashMap<>();

        @Override
        public void putSecret(@NonNull String key, @NonNull String value) {
            map.put(key, value);
        }

        @Nullable
        @Override
        public String getSecret(@NonNull String key) {
            return map.get(key);
        }

        @Override
        public void removeSecret(@NonNull String key) {
            map.remove(key);
        }

        @Override
        public void removeSecretsByPrefix(@NonNull String prefix) {
            Iterator<String> it = map.keySet().iterator();
            while (it.hasNext()) {
                if (it.next().startsWith(prefix)) it.remove();
            }
        }

        @Override
        public boolean containsSecret(@NonNull String key) {
            return map.containsKey(key);
        }
    }

    private AIProviderManager createManager(MemConfig cfg, MemSecret sec) {
        SecureCredentialStore cred = new SecureCredentialStore(sec);
        AiProviderRepository repo = new AiProviderRepository(cfg, sec);
        OAuthManager oauth = new OAuthManager(new OkHttpClient());
        AuthenticationManager auth = new AuthenticationManager(repo, cred, cfg, oauth);
        return new AIProviderManager(
                repo, cred, auth, new ProviderRegistry(),
                new ModelRegistry(), new StreamingManager(), oauth, new OkHttpClient());
    }

    @Test
    public void anthropicAdapter_streamsNativeSseAndToolUseAndUsage() throws Exception {
        String sse = ""
                + "event: message_start\n"
                + "data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":21}}}\n\n"
                + "event: content_block_start\n"
                + "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n"
                + "event: content_block_delta\n"
                + "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Hello Claude\"}}\n\n"
                + "event: content_block_stop\n"
                + "data: {\"type\":\"content_block_stop\",\"index\":0}\n\n"
                + "event: content_block_start\n"
                + "data: {\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"tu_1\",\"name\":\"read_file\"}}\n\n"
                + "event: content_block_delta\n"
                + "data: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"path\\\":\\\"MainActivity.java\\\"}\"}}\n\n"
                + "event: content_block_stop\n"
                + "data: {\"type\":\"content_block_stop\",\"index\":1}\n\n"
                + "event: message_delta\n"
                + "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"},\"usage\":{\"output_tokens\":9}}\n\n"
                + "event: message_stop\n"
                + "data: {\"type\":\"message_stop\"}\n\n";

        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "text/event-stream")
                    .body(sse)
                    .build());
            server.start();

            AIProviderManager mgr = createManager(new MemConfig(), new MemSecret());
            AiProviderConfig cfg = mgr.getAuthenticationManager().connectApiKeyAccount(
                    new AiProviderConfig.Builder()
                            .id("claude-1")
                            .name("Anthropic")
                            .providerType(ProviderType.ANTHROPIC_CLAUDE)
                            .authMethod(ProviderAuthMethod.API_KEY)
                            .authType(AuthType.API_KEY_HEADER)
                            .authHeaderName("x-api-key")
                            .baseUrl(server.url("").toString())
                            .chatCompletionsPath("v1/messages")
                            .modelsPath("v1/models")
                            .modelId("claude-sonnet-4-20250514")
                            .allowLocalCleartext(true)
                            .build(),
                    "sk-ant-test-key",
                    false,
                    null,
                    "Console Org"
            );

            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<ChatMessage> msgRef = new AtomicReference<>();
            AtomicReference<AiChatListener.UsageInfo> usageRef = new AtomicReference<>();

            AiChatRequest req = new AiChatRequest.Builder()
                    .messages(List.of(ChatMessage.system("Be Android expert"), ChatMessage.user("Hi")))
                    .build();

            mgr.sendChat(cfg, req, new AiChatListener() {
                @Override
                public void onDelta(@NonNull String textDelta) {
                }

                @Override
                public void onComplete(@NonNull ChatMessage assistantMessage, @NonNull UsageInfo usage) {
                    msgRef.set(assistantMessage);
                    usageRef.set(usage);
                    done.countDown();
                }

                @Override
                public void onCancelled(@NonNull String partialContent) {
                    done.countDown();
                }

                @Override
                public void onError(@NonNull String sanitizedError, int httpCode) {
                    done.countDown();
                }
            });

            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertNotNull(msgRef.get());
            assertEquals("Hello Claude", msgRef.get().getContent());
            assertEquals(1, msgRef.get().getToolCalls().size());
            assertEquals("read_file", msgRef.get().getToolCalls().get(0).getName());
            assertEquals(21, usageRef.get().promptTokens);
            assertEquals(9, usageRef.get().completionTokens);

            RecordedRequest reqSent = server.takeRequest(2, TimeUnit.SECONDS);
            assertEquals("/v1/messages", reqSent.getTarget());
            assertEquals("sk-ant-test-key", reqSent.getHeaders().get("x-api-key"));
            assertEquals("2023-06-01", reqSent.getHeaders().get("anthropic-version"));
            assertTrue(reqSent.getBody().utf8().contains("\"system\":\"Be Android expert\""));
        }
    }

    @Test
    public void anthropicAdapter_detectsStreamInterruptionAndInvalidAuth() throws Exception {
        String truncatedSse = ""
                + "event: message_start\n"
                + "data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":5}}}\n\n"
                + "event: content_block_delta\n"
                + "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Partial\"}}\n\n";

        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "text/event-stream")
                    .body(truncatedSse)
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(401)
                    .body("{\"error\":{\"message\":\"invalid x-api-key\"}}")
                    .build());
            server.start();

            AIProviderManager mgr = createManager(new MemConfig(), new MemSecret());
            AiProviderConfig cfg = mgr.getAuthenticationManager().connectApiKeyAccount(
                    new AiProviderConfig.Builder()
                            .id("claude-err")
                            .name("Anthropic")
                            .providerType(ProviderType.ANTHROPIC_CLAUDE)
                            .authMethod(ProviderAuthMethod.API_KEY)
                            .authType(AuthType.API_KEY_HEADER)
                            .authHeaderName("x-api-key")
                            .baseUrl(server.url("").toString())
                            .chatCompletionsPath("v1/messages")
                            .modelId("claude-sonnet-4-20250514")
                            .allowLocalCleartext(true)
                            .build(),
                    "sk-ant-wrong",
                    false,
                    null,
                    null
            );

            CountDownLatch l1 = new CountDownLatch(1);
            AtomicReference<String> err1 = new AtomicReference<>();
            mgr.sendChat(cfg, new AiChatRequest.Builder().messages(List.of(ChatMessage.user("hi"))).build(),
                    new AiChatListener() {
                        @Override public void onDelta(@NonNull String d) {}
                        @Override public void onComplete(@NonNull ChatMessage m, @NonNull UsageInfo u) { l1.countDown(); }
                        @Override public void onCancelled(@NonNull String p) { l1.countDown(); }
                        @Override public void onError(@NonNull String e, int code) { err1.set(e); l1.countDown(); }
                    });
            assertTrue(l1.await(5, TimeUnit.SECONDS));
            assertNotNull(err1.get());
            assertTrue(err1.get().contains("message_stop"));

            CountDownLatch l2 = new CountDownLatch(1);
            AtomicInteger code2 = new AtomicInteger();
            AtomicReference<String> err2 = new AtomicReference<>();
            mgr.sendChat(cfg, new AiChatRequest.Builder().messages(List.of(ChatMessage.user("hi"))).build(),
                    new AiChatListener() {
                        @Override public void onDelta(@NonNull String d) {}
                        @Override public void onComplete(@NonNull ChatMessage m, @NonNull UsageInfo u) { l2.countDown(); }
                        @Override public void onCancelled(@NonNull String p) { l2.countDown(); }
                        @Override public void onError(@NonNull String e, int code) { code2.set(code); err2.set(e); l2.countDown(); }
                    });
            assertTrue(l2.await(5, TimeUnit.SECONDS));
            assertEquals(401, code2.get());
            assertFalse(err2.get().contains("sk-ant-wrong"));
        }
    }

    @Test
    public void geminiOAuthAndAntigravityAndCopilotCompliance_workAsDocumented() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            // 1. Gemini models discovery + Interactions Antigravity JSON + 401 refresh retry
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"models\":[{\"name\":\"models/gemini-2.5-flash\",\"supportedGenerationMethods\":[\"generateContent\"]}]}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"interaction\":{\"status\":\"completed\",\"steps\":[{\"text\":\"Antigravity ready\"}],\"usage\":{\"total_input_tokens\":10,\"total_output_tokens\":4,\"total_tokens\":14}}}")
                    .build());
            server.enqueue(new MockResponse.Builder().code(401).body("{\"error\":\"expired\"}").build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"access_token\":\"ya29.fresh\",\"expires_in\":3600}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"Refreshed Gemini OK\"}]}}]}")
                    .build());
            server.start();

            MemConfig memCfg = new MemConfig();
            MemSecret memSec = new MemSecret();
            AIProviderManager mgr = createManager(memCfg, memSec);

            AiProviderConfig gemCfg = new AiProviderConfig.Builder()
                    .id("gem-1")
                    .name("Gemini PKCE")
                    .providerType(ProviderType.GOOGLE_GEMINI)
                    .authMethod(ProviderAuthMethod.OAUTH2_PKCE)
                    .authType(AuthType.BEARER_TOKEN)
                    .baseUrl(server.url("").toString())
                    .chatCompletionsPath("v1beta/models/{model}:generateContent")
                    .modelsPath("v1beta/models")
                    .modelId("gemini-2.5-flash")
                    .googleCloudProject("proj-123")
                    .oauthClientId("client-gem")
                    .oauthTokenUrl(server.url("/oauth/token").toString())
                    .streamingEnabled(false)
                    .allowLocalCleartext(true)
                    .build();
            mgr.getRepository().saveProvider(gemCfg, null, false, null);
            mgr.getCredentialStore().saveOAuthTokens("gem-1", "ya29.stale", "1//rt-99", "Bearer", 0L);

            ProviderConnectionTester.ConnectionResult probe = mgr.testProviderConnection(gemCfg);
            assertTrue(probe.isSuccess());
            assertEquals(List.of("gemini-2.5-flash"), probe.getDiscoveredModels());

            // Unsupported model check against cached catalog
            CountDownLatch unsupportedLatch = new CountDownLatch(1);
            AtomicReference<String> unsupportedErr = new AtomicReference<>();
            mgr.sendChat(gemCfg, new AiChatRequest.Builder()
                            .modelOverride("nonexistent-model")
                            .messages(List.of(ChatMessage.user("hi"))).build(),
                    new AiChatListener() {
                        @Override public void onDelta(@NonNull String d) {}
                        @Override public void onComplete(@NonNull ChatMessage m, @NonNull UsageInfo u) { unsupportedLatch.countDown(); }
                        @Override public void onCancelled(@NonNull String p) { unsupportedLatch.countDown(); }
                        @Override public void onError(@NonNull String e, int c) { unsupportedErr.set(e); unsupportedLatch.countDown(); }
                    });
            assertTrue(unsupportedLatch.await(3, TimeUnit.SECONDS));
            assertTrue(unsupportedErr.get().contains("unsupported"));

            // Antigravity Interactions API
            AiProviderConfig agCfg = mgr.getAuthenticationManager().connectApiKeyAccount(
                    new AiProviderConfig.Builder()
                            .id("ag-1")
                            .name("Google Antigravity")
                            .providerType(ProviderType.GOOGLE_ANTIGRAVITY)
                            .authMethod(ProviderAuthMethod.API_KEY)
                            .authType(AuthType.API_KEY_HEADER)
                            .authHeaderName("x-goog-api-key")
                            .baseUrl(server.url("").toString())
                            .chatCompletionsPath("v1beta/interactions")
                            .modelId("antigravity-preview-09-2026")
                            .streamingEnabled(false)
                            .allowLocalCleartext(true)
                            .build(),
                    "AIzaGeminiDevKey1234567890", false, null, null);
            CountDownLatch agLatch = new CountDownLatch(1);
            AtomicReference<ChatMessage> agMsg = new AtomicReference<>();
            mgr.sendChat(agCfg, new AiChatRequest.Builder().messages(List.of(ChatMessage.user("Plan app"))).build(),
                    new AiChatListener() {
                        @Override public void onDelta(@NonNull String d) {}
                        @Override public void onComplete(@NonNull ChatMessage m, @NonNull UsageInfo u) { agMsg.set(m); agLatch.countDown(); }
                        @Override public void onCancelled(@NonNull String p) { agLatch.countDown(); }
                        @Override public void onError(@NonNull String e, int c) { agLatch.countDown(); }
                    });
            assertTrue(agLatch.await(5, TimeUnit.SECONDS));
            assertEquals("Antigravity ready", agMsg.get().getContent());

            // Verify 401 -> refresh -> transparent retry on same Gemini OAuth account
            CountDownLatch retryLatch = new CountDownLatch(1);
            AtomicReference<ChatMessage> retryMsg = new AtomicReference<>();
            mgr.sendChat(gemCfg, new AiChatRequest.Builder().messages(List.of(ChatMessage.user("hello"))).build(),
                    new AiChatListener() {
                        @Override public void onDelta(@NonNull String d) {}
                        @Override public void onComplete(@NonNull ChatMessage m, @NonNull UsageInfo u) { retryMsg.set(m); retryLatch.countDown(); }
                        @Override public void onCancelled(@NonNull String p) { retryLatch.countDown(); }
                        @Override public void onError(@NonNull String e, int c) { retryLatch.countDown(); }
                    });
            assertTrue(retryLatch.await(5, TimeUnit.SECONDS));
            assertEquals("Refreshed Gemini OK", retryMsg.get().getContent());

            // GitHub Copilot internal endpoint prohibition & explicit fallback checks
            AiProviderConfig copilotSpoof = mgr.getAuthenticationManager().connectApiKeyAccount(
                    new AiProviderConfig.Builder()
                            .id("gh-spoof")
                            .name("Copilot Internal")
                            .providerType(ProviderType.GITHUB_COPILOT)
                            .authMethod(ProviderAuthMethod.BEARER_TOKEN)
                            .baseUrl("https://api.githubcopilot.com")
                            .chatCompletionsPath("chat/completions")
                            .modelId("gpt-4o")
                            .build(),
                    "gho_token", false, null, "@dev");
            CountDownLatch ghLatch = new CountDownLatch(1);
            AtomicInteger ghCode = new AtomicInteger();
            mgr.sendChat(copilotSpoof, new AiChatRequest.Builder().messages(List.of(ChatMessage.user("hi"))).build(),
                    new AiChatListener() {
                        @Override public void onDelta(@NonNull String d) {}
                        @Override public void onComplete(@NonNull ChatMessage m, @NonNull UsageInfo u) { ghLatch.countDown(); }
                        @Override public void onCancelled(@NonNull String p) { ghLatch.countDown(); }
                        @Override public void onError(@NonNull String e, int c) { ghCode.set(c); ghLatch.countDown(); }
                    });
            assertTrue(ghLatch.await(3, TimeUnit.SECONDS));
            assertEquals(403, ghCode.get());

            // Explicit fallback policy: off by default -> null
            assertNull(mgr.findAuthorizedFallback(gemCfg));
            AiStudioSettings enabledFallback = mgr.getRepository().getSettings().toBuilder()
                    .allowProviderFallback(true)
                    .requireFallbackConfirmation(true)
                    .fallbackProviderIds(List.of("ag-1"))
                    .build();
            mgr.getRepository().saveSettings(enabledFallback);
            assertEquals("ag-1", mgr.findAuthorizedFallback(gemCfg).getId());
        }
    }

    @Test
    public void providerUnavailableAndNetworkFailure_returnSanitizedErrors() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder().code(503).body("{\"error\":\"overloaded\"}").build());
            server.enqueue(new MockResponse.Builder().code(503).body("{\"error\":\"overloaded\"}").build());
            server.enqueue(new MockResponse.Builder().code(503).body("{\"error\":\"overloaded\"}").build());
            server.start();

            AIProviderManager mgr = createManager(new MemConfig(), new MemSecret());
            AiProviderConfig cfg = mgr.getAuthenticationManager().connectApiKeyAccount(
                    new AiProviderConfig.Builder()
                            .id("oa-503")
                            .name("OpenAI")
                            .providerType(ProviderType.OPENAI)
                            .authMethod(ProviderAuthMethod.BEARER_TOKEN)
                            .baseUrl(server.url("/v1").toString())
                            .modelId("gpt-4o-mini")
                            .streamingEnabled(false)
                            .allowLocalCleartext(true)
                            .build(),
                    "sk-secret-503", false, null, null);

            CountDownLatch l1 = new CountDownLatch(1);
            AtomicInteger code503 = new AtomicInteger();
            AtomicReference<String> err503 = new AtomicReference<>();
            mgr.sendChat(cfg, new AiChatRequest.Builder().messages(List.of(ChatMessage.user("hi"))).build(),
                    new AiChatListener() {
                        @Override public void onDelta(@NonNull String d) {}
                        @Override public void onComplete(@NonNull ChatMessage m, @NonNull UsageInfo u) { l1.countDown(); }
                        @Override public void onCancelled(@NonNull String p) { l1.countDown(); }
                        @Override public void onError(@NonNull String e, int c) { code503.set(c); err503.set(e); l1.countDown(); }
                    });
            assertTrue(l1.await(8, TimeUnit.SECONDS));
            assertEquals(503, code503.get());
            assertTrue(err503.get().contains("unavailable"));

            // Shutdown server -> network error
            server.close();
            CountDownLatch l2 = new CountDownLatch(1);
            AtomicReference<String> netErr = new AtomicReference<>();
            mgr.sendChat(cfg, new AiChatRequest.Builder().messages(List.of(ChatMessage.user("hi"))).build(),
                    new AiChatListener() {
                        @Override public void onDelta(@NonNull String d) {}
                        @Override public void onComplete(@NonNull ChatMessage m, @NonNull UsageInfo u) { l2.countDown(); }
                        @Override public void onCancelled(@NonNull String p) { l2.countDown(); }
                        @Override public void onError(@NonNull String e, int c) { netErr.set(e); l2.countDown(); }
                    });
            assertTrue(l2.await(5, TimeUnit.SECONDS));
            assertTrue(netErr.get().contains("Network error"));
        }
    }
}
