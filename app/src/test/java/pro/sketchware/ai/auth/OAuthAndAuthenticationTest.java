package pro.sketchware.ai.auth;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.junit.Test;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.OkHttpClient;
import pro.sketchware.ai.model.AccountSession;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.ProviderAuthMethod;
import pro.sketchware.ai.model.ProviderConnectionStatus;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.security.LogRedactor;
import pro.sketchware.ai.security.SecretStore;
import pro.sketchware.ai.security.SecureCredentialStore;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class OAuthAndAuthenticationTest {

    private static final class InMemoryConfigStorage implements AiProviderRepository.ConfigStorage {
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

    private static final class InMemorySecretStore implements SecretStore {
        final Map<String, String> secrets = new HashMap<>();

        @Override
        public void putSecret(@NonNull String key, @NonNull String value) {
            secrets.put(key, value);
        }

        @Nullable
        @Override
        public String getSecret(@NonNull String key) {
            return secrets.get(key);
        }

        @Override
        public void removeSecret(@NonNull String key) {
            secrets.remove(key);
        }

        @Override
        public void removeSecretsByPrefix(@NonNull String prefix) {
            Iterator<String> it = secrets.keySet().iterator();
            while (it.hasNext()) {
                if (it.next().startsWith(prefix)) it.remove();
            }
        }

        @Override
        public boolean containsSecret(@NonNull String key) {
            return secrets.containsKey(key);
        }
    }

    @Test
    public void pkceCallbackValidation_handlesSuccessCancelledStateMismatchAndWrongRedirect() {
        String verifier = OAuthPkceUtil.generateCodeVerifier();
        String challenge = OAuthPkceUtil.computeS256Challenge(verifier);
        String state = OAuthPkceUtil.generateState();

        assertTrue(verifier.length() >= 43 && verifier.length() <= 128);
        assertFalse(challenge.contains("="));
        assertTrue(OAuthPkceUtil.isValidRedirectUri(OAuthPkceUtil.DEFAULT_REDIRECT_URI));
        assertFalse(OAuthPkceUtil.isValidRedirectUri("http://evil.example.com/callback"));

        String authUrl = OAuthPkceUtil.buildAuthorizationUrl(
                OAuthManager.GOOGLE_AUTH_URL, "client-123", OAuthPkceUtil.DEFAULT_REDIRECT_URI,
                OAuthManager.GOOGLE_DEFAULT_SCOPES, state, challenge, null, false);
        assertTrue(authUrl.contains("code_challenge_method=S256"));
        assertTrue(authUrl.contains("client_id=client-123"));

        OAuthPkceUtil.CallbackParseResult ok = OAuthPkceUtil.parseCallback(
                "pro.sketchware://oauth/callback?code=auth-code-99&state=" + state,
                state, OAuthPkceUtil.DEFAULT_REDIRECT_URI);
        assertEquals(OAuthPkceUtil.CallbackParseResult.Status.SUCCESS, ok.getStatus());
        assertEquals("auth-code-99", ok.getCode());

        OAuthPkceUtil.CallbackParseResult cancelled = OAuthPkceUtil.parseCallback(
                "pro.sketchware://oauth/callback?error=access_denied&state=" + state,
                state, OAuthPkceUtil.DEFAULT_REDIRECT_URI);
        assertEquals(OAuthPkceUtil.CallbackParseResult.Status.CANCELLED, cancelled.getStatus());

        OAuthPkceUtil.CallbackParseResult csrf = OAuthPkceUtil.parseCallback(
                "pro.sketchware://oauth/callback?code=hijack&state=wrong-state",
                state, OAuthPkceUtil.DEFAULT_REDIRECT_URI);
        assertEquals(OAuthPkceUtil.CallbackParseResult.Status.STATE_MISMATCH, csrf.getStatus());

        OAuthPkceUtil.CallbackParseResult wrongUri = OAuthPkceUtil.parseCallback(
                "https://attacker.test/cb?code=1&state=" + state,
                state, OAuthPkceUtil.DEFAULT_REDIRECT_URI);
        assertEquals(OAuthPkceUtil.CallbackParseResult.Status.INVALID_REDIRECT, wrongUri.getStatus());
    }

    @Test
    public void completePkceAndRefreshAndDisconnect_isolatesTokensFromPlaintext() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"access_token\":\"ya29.initial-secret\",\"refresh_token\":\"1//refresh-secret\",\"expires_in\":3600,\"token_type\":\"Bearer\",\"scope\":\"openid email\"}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"email\":\"dev@example.com\",\"name\":\"Sketch Developer\"}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"access_token\":\"ya29.refreshed-secret\",\"expires_in\":3600,\"token_type\":\"Bearer\"}")
                    .build());
            server.start();

            InMemoryConfigStorage cfgStorage = new InMemoryConfigStorage();
            InMemorySecretStore rawSecrets = new InMemorySecretStore();
            SecureCredentialStore credStore = new SecureCredentialStore(rawSecrets);
            AiProviderRepository repo = new AiProviderRepository(cfgStorage, rawSecrets);
            OAuthManager oauth = new OAuthManager(new OkHttpClient());
            AuthenticationManager authMgr = new AuthenticationManager(repo, credStore, cfgStorage, oauth);

            String state = "state_xyz";
            String verifier = OAuthPkceUtil.generateCodeVerifier();

            AiProviderConfig draft = new AiProviderConfig.Builder()
                    .id("gem-oauth-1")
                    .name("Gemini OAuth")
                    .providerType(ProviderType.GOOGLE_GEMINI)
                    .authMethod(ProviderAuthMethod.OAUTH2_PKCE)
                    .authType(AuthType.BEARER_TOKEN)
                    .baseUrl(server.url("/gemini").toString())
                    .chatCompletionsPath("v1beta/models/{model}:generateContent")
                    .modelsPath("v1beta/models")
                    .modelId("gemini-2.5-flash")
                    .oauthClientId("android-client-id.apps.googleusercontent.com")
                    .oauthTokenUrl(server.url("/token").toString())
                    .oauthRedirectUri(OAuthPkceUtil.DEFAULT_REDIRECT_URI)
                    .allowLocalCleartext(true)
                    .build();

            AuthenticationManager.AuthFlowOutcome outcome = authMgr.completePkceCallback(
                    draft,
                    "pro.sketchware://oauth/callback?code=code-42&state=" + state,
                    state,
                    verifier,
                    server.url("/userinfo").toString()
            );

            assertTrue(outcome.isSuccess());
            assertNotNull(outcome.getSavedConfig());
            assertEquals("dev@example.com", outcome.getSavedConfig().getAccountLabel());
            assertEquals("ya29.initial-secret", credStore.getOAuthAccessToken("gem-oauth-1"));
            assertEquals("1//refresh-secret", credStore.getOAuthRefreshToken("gem-oauth-1"));

            // Ensure plaintext prefs contain ZERO tokens
            String allPrefs = cfgStorage.values.toString();
            assertFalse(allPrefs.contains("ya29.initial-secret"));
            assertFalse(allPrefs.contains("1//refresh-secret"));

            // Simulate expiry and test refresh
            credStore.saveOAuthTokens("gem-oauth-1", "ya29.initial-secret", "1//refresh-secret",
                    "Bearer", System.currentTimeMillis() - 10_000L);
            AuthenticationManager.TokenResolution res = authMgr.resolveAndRefreshCredential(outcome.getSavedConfig());
            assertTrue(res.isAvailable());
            assertTrue(res.isRefreshed());
            assertEquals("ya29.refreshed-secret", res.getSecret());

            // Disconnect account and verify full secret wipe
            authMgr.disconnectAccount("gem-oauth-1", false);
            assertNull(credStore.getOAuthAccessToken("gem-oauth-1"));
            assertNull(credStore.getOAuthRefreshToken("gem-oauth-1"));
            AccountSession postDisconnect = authMgr.getSession("gem-oauth-1");
            assertEquals(ProviderConnectionStatus.DISCONNECTED, postDisconnect.getStatus());
        }
    }

    @Test
    public void githubDeviceFlow_handlesPendingSlowDownSuccessAndCancel() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"device_code\":\"dev_123\",\"user_code\":\"ABCD-EFGH\",\"verification_uri\":\"https://github.com/login/device\",\"expires_in\":900,\"interval\":1}")
                    .build());
            server.enqueue(new MockResponse.Builder().code(200).body("{\"error\":\"authorization_pending\"}").build());
            server.enqueue(new MockResponse.Builder().code(200).body("{\"error\":\"slow_down\"}").build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"access_token\":\"gho_test_token_12345\",\"token_type\":\"bearer\",\"scope\":\"read:user\"}")
                    .build());
            server.enqueue(new MockResponse.Builder()
                    .code(200)
                    .body("{\"login\":\"octocat\",\"name\":\"The Octocat\"}")
                    .build());
            server.start();

            InMemoryConfigStorage cfgStorage = new InMemoryConfigStorage();
            InMemorySecretStore rawSecrets = new InMemorySecretStore();
            SecureCredentialStore credStore = new SecureCredentialStore(rawSecrets);
            AiProviderRepository repo = new AiProviderRepository(cfgStorage, rawSecrets);
            OAuthManager oauth = new OAuthManager(new OkHttpClient());
            AuthenticationManager authMgr = new AuthenticationManager(repo, credStore, cfgStorage, oauth);

            OAuthManager.DeviceCodeResult codeRes = oauth.requestGitHubDeviceCode(
                    server.url("/login/device/code").toString(), "gh-client-1", "read:user", true);
            assertTrue(codeRes.isSuccess());
            assertEquals("ABCD-EFGH", codeRes.getUserCode());

            AiProviderConfig draft = new AiProviderConfig.Builder()
                    .id("gh-1")
                    .name("GitHub Dev")
                    .providerType(ProviderType.GITHUB_COPILOT)
                    .authMethod(ProviderAuthMethod.GITHUB_DEVICE_FLOW)
                    .baseUrl(server.url("/api").toString())
                    .chatCompletionsPath("")
                    .oauthClientId("gh-client-1")
                    .allowLocalCleartext(true)
                    .build();

            AuthenticationManager.AuthFlowOutcome outcome = authMgr.completeGitHubDeviceFlow(
                    draft,
                    codeRes,
                    server.url("/login/oauth/access_token").toString(),
                    server.url("/user").toString(),
                    () -> false
            );
            assertTrue(outcome.isSuccess());
            assertEquals("@octocat", outcome.getSavedConfig().getAccountLabel());
            assertEquals("gho_test_token_12345", credStore.getOAuthAccessToken("gh-1"));

            // Cancellation check before polling starts
            AtomicBoolean cancelled = new AtomicBoolean(true);
            OAuthManager.TokenResult cancelledRes = oauth.pollGitHubDeviceToken(
                    server.url("/login/oauth/access_token").toString(),
                    "gh-client-1", "dev_123", 1, 60, true, cancelled::get, ms -> {
                    });
            assertFalse(cancelledRes.isSuccess());
            assertTrue(cancelledRes.isCancelled());
        }
    }

    @Test
    public void logRedactor_sanitizesOAuthAndAnthropicTokens() {
        String raw = "Error gho_abc12345678 sk-ant-secret98765 ya29.oauthTokenXYZ {\"refresh_token\":\"1//superSecret\"}";
        String safe = LogRedactor.redact(raw);
        assertFalse(safe.contains("gho_abc12345678"));
        assertFalse(safe.contains("sk-ant-secret98765"));
        assertFalse(safe.contains("ya29.oauthTokenXYZ"));
        assertFalse(safe.contains("superSecret"));
    }
}
