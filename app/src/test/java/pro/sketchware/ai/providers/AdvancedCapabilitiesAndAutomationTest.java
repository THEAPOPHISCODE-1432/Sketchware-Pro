package pro.sketchware.ai.providers;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.junit.Test;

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
import pro.sketchware.ai.auth.OAuthPkceUtil;
import pro.sketchware.ai.model.AiGenerationMode;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.ProviderAuthMethod;
import pro.sketchware.ai.model.ProviderModelInfo;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.model.ReasoningEffort;
import pro.sketchware.ai.network.AiChatListener;
import pro.sketchware.ai.network.AiChatRequest;
import pro.sketchware.ai.network.AiHttpHeaders;
import pro.sketchware.ai.prompt.PromptComposer;
import pro.sketchware.ai.prompt.PromptVariableEngine;
import pro.sketchware.ai.prompt.SlashCommand;
import pro.sketchware.ai.prompt.SlashCommandRegistry;
import pro.sketchware.ai.providers.adapters.AnthropicClaudeAdapter;
import pro.sketchware.ai.providers.adapters.AntigemBridgeAdapter;
import pro.sketchware.ai.providers.adapters.GitLabAdapter;
import pro.sketchware.ai.providers.adapters.GoogleGeminiAdapter;
import pro.sketchware.ai.providers.adapters.OpenAiProviderAdapter;
import pro.sketchware.ai.security.SecretStore;
import pro.sketchware.ai.security.SecureCredentialStore;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AdvancedCapabilitiesAndAutomationTest {

    private static final class MemStorage implements AiProviderRepository.ConfigStorage {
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

    @Test
    public void modelCapabilityInspector_parsesOpenRouterGeminiAndOllama() {
        String openRouterJson = "{\"data\":[{\"id\":\"deepseek/deepseek-r1\",\"name\":\"DeepSeek R1\","
                + "\"context_length\":131072,\"top_provider\":{\"max_completion_tokens\":8192},"
                + "\"architecture\":{\"input_modalities\":[\"text\",\"image\"]},"
                + "\"supported_parameters\":[\"tools\",\"reasoning\"],\"supported_reasoning_efforts\":[\"low\",\"high\"]},"
                + "{\"id\":\"meta-llama/basic\",\"supported_parameters\":[\"temperature\"]}]}";

        List<ProviderModelInfo> orModels = ModelCapabilityInspector.inspectModels(
                openRouterJson, ProviderType.CUSTOM_COMPATIBLE);
        assertEquals(2, orModels.size());
        ProviderModelInfo r1 = orModels.get(0);
        assertEquals(131072, r1.getContextWindow());
        assertEquals(8192, r1.getMaxOutputTokens());
        assertTrue(r1.isSupportsVision());
        assertTrue(r1.isSupportsTools());
        assertTrue(r1.isSupportsReasoning());
        assertEquals(List.of("low", "high"), r1.getSupportedEfforts());

        ProviderModelInfo basic = orModels.get(1);
        assertFalse(basic.isSupportsTools());

        String geminiJson = "{\"models\":[{\"name\":\"models/gemini-2.5-pro\",\"displayName\":\"Gemini 2.5 Pro\","
                + "\"inputTokenLimit\":1048576,\"outputTokenLimit\":65536,\"thinking\":true,"
                + "\"supportedGenerationMethods\":[\"generateContent\"]},"
                + "{\"name\":\"models/embedding-001\",\"supportedGenerationMethods\":[\"embedContent\"]}]}";
        List<ProviderModelInfo> gemModels = ModelCapabilityInspector.inspectModels(
                geminiJson, ProviderType.GOOGLE_GEMINI);
        assertEquals(1, gemModels.size());
        assertEquals("gemini-2.5-pro", gemModels.get(0).getId());
        assertEquals(1_048_576, gemModels.get(0).getContextWindow());
        assertEquals(65_536, gemModels.get(0).getMaxOutputTokens());
        assertTrue(gemModels.get(0).isSupportsReasoning());

        ProviderModelInfo ollamaShow = ModelCapabilityInspector.inspectOllamaShow(
                basic, "{\"capabilities\":[\"completion\",\"tools\",\"thinking\",\"vision\"]}");
        assertTrue(ollamaShow.isSupportsTools());
        assertTrue(ollamaShow.isSupportsVision());
        assertTrue(ollamaShow.isSupportsReasoning());
    }

    @Test
    public void reasoningEffort_serializesAcrossOpenAiAnthropicAndGemini() {
        AiChatRequest req = new AiChatRequest.Builder()
                .messages(List.of(ChatMessage.user("Analyze Gradle build")))
                .reasoningEffortOverride(ReasoningEffort.HIGH)
                .build();

        String openAiPayload = OpenAiProviderAdapter.buildChatPayload(
                req, "o3-mini", 0.2, 2048, false, ReasoningEffort.HIGH).toString();
        assertTrue(openAiPayload.contains("\"reasoning_effort\":\"high\""));

        String geminiPayload = GoogleGeminiAdapter.buildGenerateContentPayload(
                req, 0.2, 2048, ReasoningEffort.MEDIUM).toString();
        assertTrue(geminiPayload.contains("\"thinkingBudget\":4096"));

        String claudePayload = AnthropicClaudeAdapter.buildMessagesPayload(
                req, "claude-sonnet-4-20250514", 0.2, 2048, false, ReasoningEffort.HIGH).toString();
        assertTrue(claudePayload.contains("\"budget_tokens\":8192"));
        assertTrue(claudePayload.contains("\"max_tokens\":9216"));
    }

    @Test
    public void gitlabAndAntigemBridgeAdapters_verifyIdentityAndHealth() throws Exception {
        assertEquals("gitlab.example.com", GitLabAdapter.normalizeHost("https://GitLab.Example.COM/group/repo"));
        assertNull(GitLabAdapter.normalizeHost("bad..host/path"));

        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"username\":\"gl_dev\",\"name\":\"GitLab Builder\"}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"ok\":true,\"version\":\"1.0\"}")
                    .build());
            server.start();

            AiProviderConfig glCfg = new AiProviderConfig.Builder()
                    .id("gl-1")
                    .name("GitLab")
                    .providerType(ProviderType.GITLAB)
                    .authMethod(ProviderAuthMethod.BEARER_TOKEN)
                    .baseUrl(server.url("").toString())
                    .allowLocalCleartext(true)
                    .build();
            ProviderConnectionTester.ConnectionResult glRes =
                    new GitLabAdapter().testConnection(glCfg, "glpat-secret-123", null, new OkHttpClient());
            assertTrue(glRes.isSuccess());
            assertTrue(glRes.getMessage().contains("@gl_dev"));

            RecordedRequest req1 = server.takeRequest(2, TimeUnit.SECONDS);
            assertEquals("/api/v4/user", req1.getTarget());

            AiProviderConfig bridgeCfg = new AiProviderConfig.Builder()
                    .id("br-1")
                    .name("Local Bridge")
                    .providerType(ProviderType.ANTIGEM_BRIDGE)
                    .authMethod(ProviderAuthMethod.BEARER_TOKEN)
                    .baseUrl(server.url("").toString())
                    .chatCompletionsPath("api/health")
                    .allowLocalCleartext(true)
                    .build();
            ProviderConnectionTester.ConnectionResult brRes =
                    new AntigemBridgeAdapter().testConnection(bridgeCfg, "bridge-tok", null, new OkHttpClient());
            assertTrue(brRes.isSuccess());
            assertTrue(brRes.getMessage().contains("AntiGem Bridge"));
        }
    }

    @Test
    public void loopbackCallbackValidation_andPresetCatalogWork() {
        assertTrue(OAuthPkceUtil.isLoopbackCallbackString("http://127.0.0.1:1455/auth/callback?code=c1&state=s1"));
        assertFalse(OAuthPkceUtil.isLoopbackCallbackString("http://remote.example.com:1455/auth/callback?code=c1"));

        OAuthPkceUtil.CallbackParseResult res = OAuthPkceUtil.parseCallback(
                "http://localhost:51234/callback?code=loop-42&state=st-9",
                "st-9",
                "http://127.0.0.1:9999/callback"
        );
        assertEquals(OAuthPkceUtil.CallbackParseResult.Status.SUCCESS, res.getStatus());
        assertEquals("loop-42", res.getCode());
        assertTrue(ProviderPresetCatalog.listPresets().size() >= 10);
    }

    @Test
    public void promptVariables_slashCommands_andUsageTracker_workTogether() {
        MemStorage storage = new MemStorage();
        SlashCommandRegistry registry = new SlashCommandRegistry(storage);
        registry.saveCustomCommand(new SlashCommand(
                "audit", "Audit security", "Audit $ARGUMENTS strictly.", false));

        String expanded = registry.expandIfCommand("/audit MainActivity.java");
        assertEquals("Audit MainActivity.java strictly.", expanded);

        String builtInReview = registry.expandIfCommand("/review PaymentActivity");
        assertTrue(builtInReview.contains("PaymentActivity"));
        assertTrue(builtInReview.contains("code review"));

        PromptComposer composer = new PromptComposer(id -> null);
        AiStudioSettings settings = new AiStudioSettings.Builder()
                .systemPrompt("Date={{sent_date}} Target={{target_minsdk}}")
                .promptVariablesEnabled(true)
                .promptVariables(PromptVariableEngine.parseLines("target_minsdk=26\n"))
                .build();

        String sys = composer.buildSystemPrompt(settings, AiGenerationMode.GENERAL_CHAT, "601");
        assertTrue(sys.contains("Target=26"));
        assertFalse(sys.contains("{{sent_date}}"));

        SessionUsageTracker tracker = SessionUsageTracker.getInstance();
        tracker.clear("test-prov");
        tracker.record("test-prov", 500, 250, 750, 320L);
        String summary = tracker.formatCompactSummary("test-prov");
        assertTrue(summary.contains("1 req"));
        assertTrue(summary.contains("750 tok"));
        assertTrue(summary.contains("320 ms"));
    }

    @Test
    public void geminiArray503Error_unwrapsCleanly_andEngineAutoRetriesToSuccess() throws Exception {
        String geminiArray503 = "[{"
                + "\"error\":{"
                + "\"code\":503,"
                + "\"message\":\"This model is currently experiencing high demand. Spikes in demand are usually temporary. Please try again later.\","
                + "\"status\":\"UNAVAILABLE\""
                + "}"
                + "}]";
        String extracted = AiHttpHeaders.extractErrorSummary(geminiArray503, List.of());
        assertEquals("This model is currently experiencing high demand. Spikes in demand are usually temporary. Please try again later.", extracted);

        ModelRegistry reg = new ModelRegistry();
        AiProviderConfig gemCfg = new AiProviderConfig.Builder()
                .id("gem-retry")
                .name("Google Gemini")
                .providerType(ProviderType.GOOGLE_GEMINI)
                .authMethod(ProviderAuthMethod.API_KEY)
                .authType(AuthType.API_KEY_HEADER)
                .authHeaderName("x-goog-api-key")
                .chatCompletionsPath("v1beta/models/{model}:generateContent")
                .modelsPath("v1beta/models")
                .modelId("gemini-2.5-pro")
                .streamingEnabled(false)
                .allowLocalCleartext(true)
                .build();
        ProviderModelInfo alt = reg.findAlternateModel(gemCfg, "gemini-2.5-pro");
        assertEquals("gemini-2.5-flash", alt.getId());

        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder().code(503).body(geminiArray503).build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Recovered after 503\"}]}}],"
                            + "\"usageMetadata\":{\"promptTokenCount\":12,\"candidatesTokenCount\":5,\"totalTokenCount\":17}}")
                    .build());
            server.start();

            MemStorage cfgStore = new MemStorage();
            MemSecret secStore = new MemSecret();
            SecureCredentialStore cred = new SecureCredentialStore(secStore);
            AiProviderRepository repo = new AiProviderRepository(cfgStore, secStore);
            OkHttpClient client = new OkHttpClient();
            AuthenticationManager auth = new AuthenticationManager(repo, cred, cfgStore, new OAuthManager(client));

            AiProviderConfig savedCfg = gemCfg.toBuilder()
                    .baseUrl(server.url("").toString())
                    .build();
            auth.connectApiKeyAccount(savedCfg, "AIzaTestKey123", false, null, null);

            UnifiedChatEngine engine = new UnifiedChatEngine(
                    repo, cred, auth, new ProviderRegistry(), reg, new StreamingManager(), client,
                    new long[]{10L, 10L});

            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<String> reply = new AtomicReference<>("");
            AtomicInteger errors = new AtomicInteger(0);
            engine.sendChat(savedCfg,
                    new AiChatRequest.Builder().messages(List.of(ChatMessage.user("Hello"))).build(),
                    new AiChatListener() {
                        @Override public void onDelta(@NonNull String textDelta) {}
                        @Override public void onComplete(@NonNull ChatMessage msg, @NonNull UsageInfo usage) {
                            reply.set(msg.getContent());
                            done.countDown();
                        }
                        @Override public void onCancelled(@NonNull String partial) { done.countDown(); }
                        @Override public void onError(@NonNull String err, int code) {
                            errors.incrementAndGet();
                            done.countDown();
                        }
                    });
            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertEquals(0, errors.get());
            assertEquals("Recovered after 503", reply.get());
            RecordedRequest r1 = server.takeRequest(2, TimeUnit.SECONDS);
            RecordedRequest r2 = server.takeRequest(2, TimeUnit.SECONDS);
            assertNotNull(r1);
            assertNotNull(r2);
            assertEquals("/v1beta/models/gemini-2.5-pro:generateContent", r1.getTarget());
            assertEquals("/v1beta/models/gemini-2.5-pro:generateContent", r2.getTarget());
            assertNull(server.takeRequest(100, TimeUnit.MILLISECONDS));
        }
    }
}
