package pro.sketchware.ai.accounts;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonObject;

import org.junit.Test;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.OkHttpClient;
import pro.sketchware.ai.agents.AgentConfigState;
import pro.sketchware.ai.agents.AgentKind;
import pro.sketchware.ai.agents.AgentRegistry;
import pro.sketchware.ai.auth.AuthenticationManager;
import pro.sketchware.ai.auth.OAuthManager;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSection;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.ProviderAuthMethod;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.model.ReasoningEffort;
import pro.sketchware.ai.network.AiChatRequest;
import pro.sketchware.ai.providers.AIProviderManager;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.providers.ModelRegistry;
import pro.sketchware.ai.providers.ProviderRegistry;
import pro.sketchware.ai.providers.StreamingManager;
import pro.sketchware.ai.providers.adapters.AnthropicClaudeAdapter;
import pro.sketchware.ai.providers.adapters.GoogleGeminiAdapter;
import pro.sketchware.ai.providers.adapters.OpenAiProviderAdapter;
import pro.sketchware.ai.runtime.AgentRuntimeManager;
import pro.sketchware.ai.runtime.AgentRuntimeStatus;
import pro.sketchware.ai.runtime.RuntimeTargetMode;
import pro.sketchware.ai.security.SecretStore;
import pro.sketchware.ai.security.SecureCredentialStore;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class Phase2AgentHubAndBridgeTest {

    private static final class MemCfg implements AiProviderRepository.ConfigStorage {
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

    private static final class MemSec implements SecretStore {
        final Map<String, String> map = new HashMap<>();

        @Override public void putSecret(@NonNull String k, @NonNull String v) { map.put(k, v); }
        @Nullable @Override public String getSecret(@NonNull String k) { return map.get(k); }
        @Override public void removeSecret(@NonNull String k) { map.remove(k); }
        @Override public void removeSecretsByPrefix(@NonNull String prefix) {
            Iterator<String> it = map.keySet().iterator();
            while (it.hasNext()) if (it.next().startsWith(prefix)) it.remove();
        }
        @Override public boolean containsSecret(@NonNull String k) { return map.containsKey(k); }
    }

    @Test
    public void bridgeHubClient_handlesAntigravityClaudeCodexOpenCodeAndOllama() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"status\":\"ok\",\"version\":\"2.4.0\",\"hub\":{\"active\":true,\"status\":\"running\",\"port\":\"1235\"}}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"success\":true,\"message\":\"Login initiated\"}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"loginUrl\":\"https://accounts.google.com/o/oauth2/v2/auth?client_id=demo\",\"active\":true}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"current\":{\"email\":\"dev@example.com\",\"name\":\"Dev User\"},"
                            + "\"accounts\":[{\"email\":\"dev@example.com\",\"name\":\"Dev User\",\"active\":true}]}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"plan\":\"Google AI Pro\",\"promptCredits\":\"500 Available\"}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"success\":true,\"login\":{\"login_id\":\"cl-1\",\"state\":\"pending\","
                            + "\"automatic_url\":\"https://claude.ai/oauth/authorize\",\"manual_url\":\"https://claude.ai/oauth/code\"}}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"success\":true,\"installed\":true,\"running\":true,\"version\":\"0.9.5\",\"logs\":[\"Ready\"]}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"models\":[{\"name\":\"qwen2.5-coder:7b\"}]}")
                    .build());
            server.start();

            BridgeHubClient client = new BridgeHubClient(new OkHttpClient());
            String base = server.url("").toString();

            BridgeHubClient.BridgeStatus st = client.probeBridge(base, "tok", true);
            assertTrue(st.reachable);
            assertEquals("2.4.0", st.version);
            assertTrue(st.hubActive);

            BridgeHubClient.ActionResult loginStart = client.startAntigravityLogin(base, "tok", true);
            assertTrue(loginStart.success);
            assertTrue(loginStart.url.contains("accounts.google.com"));

            BridgeHubClient.AntigravityAccountsState agy = client.fetchAntigravityAccounts(base, "tok", true);
            assertTrue(agy.signedIn);
            assertEquals("dev@example.com", agy.activeEmail);

            BridgeHubClient.QuotaSnapshot quota = client.fetchQuotas(base, "tok", true);
            assertTrue(quota.available);
            assertEquals("Google AI Pro", quota.planLabel);
            assertTrue(quota.summary.contains("500 Available"));

            BridgeHubClient.ClaudeLoginState cl = client.startClaudeLogin(base, "tok", "claudeai", true);
            assertTrue(cl.success);
            assertEquals("cl-1", cl.loginId);
            assertTrue(cl.automaticUrl.contains("claude.ai"));

            BridgeHubClient.AgentBridgeStatus codexSt = client.fetchAgentStatus(base, "tok", "codex", true);
            assertTrue(codexSt.installed);
            assertTrue(codexSt.running);
            assertEquals("0.9.5", codexSt.version);

            BridgeHubClient.AgentBridgeStatus ollamaSt = client.probeLocalOllama(base, true);
            assertTrue(ollamaSt.installed);
            assertTrue(ollamaSt.recentLogs.get(0).contains("qwen2.5-coder:7b"));

            // Non-loopback forward rejected cleanly
            BridgeHubClient.ActionResult badFwd =
                    client.forwardAntigravityCallback(base, "tok", "https://evil.example/cb?code=1", true);
            assertFalse(badFwd.success);

            RecordedRequest req1 = server.takeRequest(2, TimeUnit.SECONDS);
            assertEquals("/api/status", req1.getTarget());
            assertEquals("Bearer tok", req1.getHeaders().get("Authorization"));
        }
    }

    @Test
    public void bridgeHubClient_buildsFramedHeaders_detects401WithHealth_andAutoScans() throws Exception {
        assertEquals("x-agabcdef123456_9qx", BridgeHubClient.buildFramedHeaderName("abcdef123456"));
        assertNull(BridgeHubClient.buildFramedHeaderName("tok"));
        assertEquals("x-agabcdef123456_9qx", BridgeHubClient.buildFramedHeaderName("x-agabcdef123456_9qx"));

        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(401)
                    .body("{\"error\":\"unauthorized\"}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"status\":\"ok\",\"version\":\"3.0.1\"}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"status\":\"ok\",\"version\":\"3.0.1\",\"hub\":{\"active\":true}}")
                    .build());
            server.start();

            BridgeHubClient client = new BridgeHubClient(new OkHttpClient());
            String base = server.url("").toString();

            BridgeHubClient.BridgeStatus unauth = client.probeBridge(base, null, true);
            assertTrue(unauth.reachable);
            assertTrue(unauth.authRequired);
            assertEquals("3.0.1", unauth.version);

            BridgeHubClient.AutoScanResult scan = client.probeBridgeAutoScan(base, "abcdef123456");
            assertTrue(scan.status.reachable);
            assertFalse(scan.status.authRequired);
            assertTrue(scan.status.hubActive);

            // Consume the first 2 probe requests, then verify 3rd request carried AntiGem's framed header
            server.takeRequest(1, TimeUnit.SECONDS);
            server.takeRequest(1, TimeUnit.SECONDS);
            RecordedRequest authedReq = server.takeRequest(1, TimeUnit.SECONDS);
            assertEquals("true", authedReq.getHeaders().get("x-agabcdef123456_9qx"));
        }
    }

    @Test
    public void agentRuntimeManager_reportsHonestAvailability_andPersistsThemeAndNoMcpTabs() {
        MemCfg cfgStore = new MemCfg();
        MemSec secStore = new MemSec();
        AiProviderRepository repo = new AiProviderRepository(cfgStore, secStore);
        SecureCredentialStore cred = new SecureCredentialStore(secStore);
        AuthenticationManager auth = new AuthenticationManager(repo, cred, cfgStore, new OAuthManager());
        AIProviderManager mgr = new AIProviderManager(
                repo, cred, auth, new ProviderRegistry(),
                new ModelRegistry(), new StreamingManager(), new OAuthManager(), new OkHttpClient());

        // Theme & no-MCP verification
        AiStudioSettings defaults = repo.getSettings();
        assertTrue(defaults.isLightTheme());
        assertEquals(AiStudioSettings.DEFAULT_BRIDGE_URL, defaults.getBridgeBaseUrl());
        repo.saveSettings(defaults.toBuilder()
                .themeMode(AiStudioSettings.THEME_DARK_NEON)
                .savedGoogleClientId("client-abc")
                .build());
        assertFalse(repo.getSettings().isLightTheme());
        assertEquals("client-abc", repo.getSettings().getSavedGoogleClientId());
        assertFalse(AiStudioSection.visibleTabs().contains(AiStudioSection.MCP_SERVERS));
        assertTrue(AiStudioSection.visibleTabs().contains(AiStudioSection.AI_PROVIDERS));
        assertTrue(AiStudioSection.visibleTabs().contains(AiStudioSection.AGENTS));

        // Agent Registry & Runtime honest status
        AgentRegistry registry = new AgentRegistry(cfgStore);
        AgentRuntimeManager runtime = new AgentRuntimeManager(mgr, registry, new BridgeHubClient());
        assertEquals(6, registry.listAgents().size());

        AgentRuntimeStatus unauthClaude = runtime.refreshStatus(AgentKind.CLAUDE_CODE, false);
        assertFalse(unauthClaude.authenticated);

        auth.connectApiKeyAccount(new AiProviderConfig.Builder()
                .id("cl-1")
                .name("Claude")
                .providerType(ProviderType.ANTHROPIC_CLAUDE)
                .authMethod(ProviderAuthMethod.API_KEY)
                .authType(AuthType.API_KEY_HEADER)
                .modelId("claude-sonnet-4-20250514")
                .build(), "sk-ant-demo-key", false, null, "dev@anthropic");

        AgentRuntimeStatus authClaude = runtime.refreshStatus(AgentKind.CLAUDE_CODE, false);
        assertTrue(authClaude.installed);
        assertTrue(authClaude.authenticated);

        // Switching to Bridge mode without network probe never pretends CLI is installed
        AgentConfigState updated = registry.getAgent(AgentKind.CODEX).toBuilder()
                .runtimeTarget(RuntimeTargetMode.ANTIGEM_BRIDGE)
                .enabled(false)
                .build();
        registry.saveAgent(updated);
        AgentRuntimeStatus bridgeCodex = runtime.refreshStatus(AgentKind.CODEX, false);
        assertFalse(bridgeCodex.installed);
        assertFalse(registry.getAgent(AgentKind.CODEX).isEnabled());
    }

    @Test
    public void antigravityDefaultsUseLiveGemini_andAdaptersSkipFailedErrorTurns() {
        assertEquals("gemini-2.5-flash", ProviderType.GOOGLE_ANTIGRAVITY.getDefaultModelId());
        assertEquals("v1beta/models/{model}:generateContent", ProviderType.GOOGLE_ANTIGRAVITY.getDefaultChatPath());
        assertEquals("http://127.0.0.1:1238", AiStudioSettings.DEFAULT_BRIDGE_URL);

        ChatMessage failedAssistant = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, "")
                .status(ChatMessage.Status.ERROR)
                .errorMessage("HTTP 503")
                .build();
        ChatMessage emptyAssistant = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, "")
                .status(ChatMessage.Status.COMPLETE)
                .build();
        AiChatRequest req = new AiChatRequest.Builder()
                .messages(List.of(
                        ChatMessage.user("First prompt"),
                        failedAssistant,
                        emptyAssistant,
                        ChatMessage.user("Second prompt")
                ))
                .build();

        JsonObject gemPayload = GoogleGeminiAdapter.buildGenerateContentPayload(
                req, 0.2, 1024, ReasoningEffort.DEFAULT);
        assertEquals(2, gemPayload.getAsJsonArray("contents").size());

        JsonObject claudePayload = AnthropicClaudeAdapter.buildMessagesPayload(
                req, "claude-sonnet-4-20250514", 0.2, 1024, false, ReasoningEffort.DEFAULT);
        assertEquals(2, claudePayload.getAsJsonArray("messages").size());

        JsonObject openAiPayload = OpenAiProviderAdapter.buildChatPayload(
                req, "gpt-4o-mini", 0.2, 1024, false, ReasoningEffort.DEFAULT);
        assertEquals(2, openAiPayload.getAsJsonArray("messages").size());
    }
}
