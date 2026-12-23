package pro.sketchware.ai.accounts;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import pro.sketchware.ai.auth.OAuthPkceUtil;
import pro.sketchware.ai.security.EndpointValidator;
import pro.sketchware.ai.security.LogRedactor;

/**
 * Clean OkHttp JSON client implementing AntiGem's agy_ide_bridge endpoints so Sketchware Pro can
 * trigger direct Bridge browser sign-ins (Antigravity, Claude Code, Codex, OpenCode, DeepSeek),
 * inspect live CLI status/versions/logs, and start/stop/restart Bridge-hosted agent runtimes.
 */
public final class BridgeHubClient {

    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    public static final String[] COMMON_BRIDGE_URLS = {
            "http://127.0.0.1:1238",
            "http://127.0.0.1:1236",
            "http://127.0.0.1:1240",
            "http://127.0.0.1:1239",
            "http://127.0.0.1:1234"
    };

    private static final class BridgeHttpException extends IOException {
        final int httpCode;

        BridgeHttpException(int httpCode, String message) {
            super(message);
            this.httpCode = httpCode;
        }
    }

    public static final class BridgeStatus {
        public final boolean reachable;
        public final boolean authRequired;
        public final String version;
        public final boolean hubActive;
        public final String hubStatus;
        public final String hubPort;
        public final String error;

        public BridgeStatus(boolean reachable, String version, boolean hubActive,
                            String hubStatus, String hubPort, String error) {
            this(reachable, false, version, hubActive, hubStatus, hubPort, error);
        }

        public BridgeStatus(boolean reachable, boolean authRequired, String version, boolean hubActive,
                            String hubStatus, String hubPort, String error) {
            this.reachable = reachable;
            this.authRequired = authRequired;
            this.version = version != null ? version : "";
            this.hubActive = hubActive;
            this.hubStatus = hubStatus != null ? hubStatus : "";
            this.hubPort = hubPort != null ? hubPort : "";
            this.error = error != null ? error : "";
        }
    }

    public static final class AutoScanResult {
        public final String baseUrl;
        public final BridgeStatus status;

        public AutoScanResult(String baseUrl, BridgeStatus status) {
            this.baseUrl = baseUrl;
            this.status = status;
        }
    }

    public static final class AntigravityAccountEntry {
        public final String email;
        public final String name;
        public final boolean active;
        public final String method;

        public AntigravityAccountEntry(String email, String name, boolean active, String method) {
            this.email = email != null ? email : "";
            this.name = name != null ? name : "";
            this.active = active;
            this.method = method != null ? method : "";
        }
    }

    public static final class AntigravityAccountsState {
        public final boolean success;
        public final boolean signedIn;
        public final String activeEmail;
        public final String activeName;
        public final List<AntigravityAccountEntry> accounts;
        public final String error;

        public AntigravityAccountsState(boolean success, boolean signedIn, String activeEmail,
                                         String activeName, List<AntigravityAccountEntry> accounts, String error) {
            this.success = success;
            this.signedIn = signedIn;
            this.activeEmail = activeEmail != null ? activeEmail : "";
            this.activeName = activeName != null ? activeName : "";
            this.accounts = accounts != null ? Collections.unmodifiableList(accounts) : Collections.emptyList();
            this.error = error != null ? error : "";
        }
    }

    public static final class ClaudeLoginState {
        public final boolean success;
        public final String loginId;
        public final String state;
        public final String automaticUrl;
        public final String manualUrl;
        public final String error;

        public ClaudeLoginState(boolean success, String loginId, String state,
                                String automaticUrl, String manualUrl, String error) {
            this.success = success;
            this.loginId = loginId != null ? loginId : "";
            this.state = state != null ? state : "";
            this.automaticUrl = automaticUrl != null ? automaticUrl : "";
            this.manualUrl = manualUrl != null ? manualUrl : "";
            this.error = error != null ? error : "";
        }
    }

    public static final class AgentBridgeStatus {
        public final boolean reachable;
        public final boolean installed;
        public final boolean running;
        public final String version;
        public final String binaryPath;
        public final List<String> recentLogs;
        public final String error;

        public AgentBridgeStatus(boolean reachable, boolean installed, boolean running,
                                 String version, String binaryPath, List<String> recentLogs, String error) {
            this.reachable = reachable;
            this.installed = installed;
            this.running = running;
            this.version = version != null ? version : "";
            this.binaryPath = binaryPath != null ? binaryPath : "";
            this.recentLogs = recentLogs != null ? Collections.unmodifiableList(recentLogs) : Collections.emptyList();
            this.error = error != null ? error : "";
        }
    }

    public static final class QuotaSnapshot {
        public final boolean available;
        public final String planLabel;
        public final String summary;

        public QuotaSnapshot(boolean available, String planLabel, String summary) {
            this.available = available;
            this.planLabel = planLabel != null ? planLabel : "";
            this.summary = summary != null ? summary : "";
        }
    }

    public static final class ActionResult {
        public final boolean success;
        public final String url;
        public final String message;

        public ActionResult(boolean success, String url, String message) {
            this.success = success;
            this.url = url != null ? url : "";
            this.message = message != null ? message : "";
        }
    }

    private final OkHttpClient httpClient;

    public BridgeHubClient() {
        this(new OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .build());
    }

    public BridgeHubClient(@NonNull OkHttpClient httpClient) {
        this.httpClient = httpClient;
    }

    /**
     * Constructs AntiGem Bridge's 20-byte framed CSRF header name ({@code x-ag<12char>_9qx})
     * matching {@code agy_ide_bridge/pkg/security/security.go#BuildFramedHeader} whenever the secret
     * is a valid 12-character AntiGem CSRF token (or already framed). Returns {@code null} for
     * Bearer/proxy secrets of other lengths so OkHttp never receives whitespace in HTTP header names.
     */
    @Nullable
    public static String buildFramedHeaderName(@NonNull String rawToken) {
        String token = rawToken.trim();
        String lower = token.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("x-ag") && lower.endsWith("_9qx") && token.length() == 20
                && isValidHeaderTokenChars(token)) {
            return token;
        }
        if (token.length() == 12 && isValidHeaderTokenChars(token)) {
            return "x-ag" + token + "_9qx";
        }
        return null;
    }

    public static void applyBridgeAuthHeaders(@NonNull Request.Builder rb, @Nullable String token) {
        if (token == null || token.trim().isEmpty()) {
            return;
        }
        String trimmed = token.trim();
        String framedHeader = buildFramedHeaderName(trimmed);
        if (framedHeader != null) {
            rb.header(framedHeader, "true");
        } else {
            rb.header("Authorization", "Bearer " + trimmed);
        }
    }

    private static boolean isValidHeaderTokenChars(@NonNull String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || c == '_' || c == '-';
            if (!ok) return false;
        }
        return true;
    }

    @NonNull
    public AutoScanResult probeBridgeAutoScan(@Nullable String configuredUrl, @Nullable String token) {
        List<String> candidates = new ArrayList<>();
        if (configuredUrl != null && !configuredUrl.trim().isEmpty()) {
            candidates.add(configuredUrl.trim());
        }
        for (String common : COMMON_BRIDGE_URLS) {
            boolean seen = false;
            for (String existing : candidates) {
                if (existing.equalsIgnoreCase(common)) {
                    seen = true;
                    break;
                }
            }
            if (!seen) candidates.add(common);
        }
        OkHttpClient quickClient = httpClient.newBuilder()
                .connectTimeout(1500, TimeUnit.MILLISECONDS)
                .readTimeout(2500, TimeUnit.MILLISECONDS)
                .build();
        BridgeHubClient quickProbe = new BridgeHubClient(quickClient);
        AutoScanResult firstAuthRequired = null;
        BridgeStatus firstErr = null;
        for (String url : candidates) {
            String lower = url.toLowerCase(java.util.Locale.ROOT);
            boolean allowLocal = lower.startsWith("http://127.0.0.1") || lower.startsWith("http://localhost");
            BridgeStatus st = quickProbe.probeBridge(url, token, allowLocal);
            if (st.reachable && !st.authRequired) {
                return new AutoScanResult(url, st);
            }
            if (st.reachable && firstAuthRequired == null) {
                firstAuthRequired = new AutoScanResult(url, st);
            }
            if (firstErr == null) {
                firstErr = st;
            }
        }
        if (firstAuthRequired != null) {
            return firstAuthRequired;
        }
        String fallbackUrl = !candidates.isEmpty() ? candidates.get(0) : COMMON_BRIDGE_URLS[0];
        return new AutoScanResult(fallbackUrl,
                firstErr != null ? firstErr : new BridgeStatus(false, "", false, "unreachable", "", "No bridge found"));
    }

    @NonNull
    public BridgeStatus probeBridge(@NonNull String baseUrl,
                                    @Nullable String token,
                                    boolean allowLocalCleartext) {
        try {
            JsonObject status = getJson(baseUrl, "api/status", token, allowLocalCleartext);
            if (status == null) {
                JsonObject health = getJson(baseUrl, "api/health", null, allowLocalCleartext);
                if (health == null) {
                    return new BridgeStatus(false, "", false, "offline", "", "Bridge did not return JSON");
                }
                return new BridgeStatus(true, str(health, "version"), false, "ok", "", "");
            }
            String ver = str(status, "version");
            boolean hubActive = false;
            String hubState = "";
            String hubPort = "";
            if (status.has("hub") && status.get("hub").isJsonObject()) {
                JsonObject hub = status.getAsJsonObject("hub");
                hubActive = bool(hub, "active");
                hubState = str(hub, "status");
                hubPort = str(hub, "port");
            }
            return new BridgeStatus(true, ver, hubActive, hubState, hubPort, "");
        } catch (BridgeHttpException authEx) {
            if (authEx.httpCode == 401 || authEx.httpCode == 403 || authEx.httpCode == 429) {
                try {
                    JsonObject health = getJson(baseUrl, "api/health", null, allowLocalCleartext);
                    String ver = health != null ? str(health, "version") : "";
                    return new BridgeStatus(true, true, ver, false, "auth_required", "",
                            "Bridge reachable (HTTP " + authEx.httpCode
                                    + ") — enter the 12-char AntiGem Bridge CSRF token in Bridge Settings.");
                } catch (IOException | IllegalArgumentException ignored) {
                    return new BridgeStatus(true, true, "", false, "auth_required", "", authEx.getMessage());
                }
            }
            return new BridgeStatus(false, "", false, "error", "",
                    LogRedactor.redact(authEx.getMessage(), token != null ? List.of(token) : List.of()));
        } catch (IOException | IllegalArgumentException e) {
            try {
                JsonObject health = getJson(baseUrl, "api/health", null, allowLocalCleartext);
                if (health != null) {
                    return new BridgeStatus(true, str(health, "version"), false, "ok", "", "");
                }
            } catch (IOException | IllegalArgumentException ignored) {
            }
            return new BridgeStatus(false, "", false, "unreachable", "",
                    LogRedactor.redact(e.getMessage(), token != null ? List.of(token) : List.of()));
        }
    }

    @NonNull
    public ActionResult startAntigravityLogin(@NonNull String baseUrl,
                                              @Nullable String token,
                                              boolean allowLocalCleartext) {
        try {
            JsonObject res = postJson(baseUrl, "api/auth/start-login", new JsonObject(), token, allowLocalCleartext);
            boolean ok = res != null && (res.has("success") ? bool(res, "success") : true);
            String msg = res != null ? str(res, "message") : "Started";
            if (!ok) {
                return new ActionResult(false, "", res != null ? str(res, "error") : "Login start rejected");
            }
            // Brief short poll for login URL if hub emits asynchronously
            for (int i = 0; i < 6; i++) {
                JsonObject u = getJson(baseUrl, "api/auth/login-url", token, allowLocalCleartext);
                if (u != null && !str(u, "loginUrl").isEmpty()) {
                    return new ActionResult(true, str(u, "loginUrl"), msg);
                }
                try {
                    Thread.sleep(250L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return new ActionResult(true, "", msg);
        } catch (IOException | IllegalArgumentException e) {
            return new ActionResult(false, "", safeErr(e, token));
        }
    }

    @NonNull
    public ActionResult pollAntigravityLoginUrl(@NonNull String baseUrl,
                                                @Nullable String token,
                                                boolean allowLocalCleartext) {
        try {
            JsonObject res = getJson(baseUrl, "api/auth/login-url", token, allowLocalCleartext);
            String url = res != null ? str(res, "loginUrl") : "";
            return new ActionResult(!url.isEmpty(), url, url.isEmpty() ? "Waiting for AGY login URL..." : "Ready");
        } catch (IOException | IllegalArgumentException e) {
            return new ActionResult(false, "", safeErr(e, token));
        }
    }

    @NonNull
    public ActionResult forwardAntigravityCallback(@NonNull String baseUrl,
                                                   @Nullable String token,
                                                   @NonNull String callbackUrl,
                                                   boolean allowLocalCleartext) {
        if (!OAuthPkceUtil.isLoopbackCallbackString(callbackUrl)) {
            return new ActionResult(false, "", "Only http://localhost or http://127.0.0.1 callback URLs are valid.");
        }
        try {
            JsonObject body = new JsonObject();
            body.addProperty("url", callbackUrl.trim());
            JsonObject res = postJson(baseUrl, "api/auth/forward-callback", body, token, allowLocalCleartext);
            boolean ok = res != null && bool(res, "success");
            String msg = res != null ? (str(res, "error").isEmpty() ? str(res, "message") : str(res, "error")) : "No response";
            return new ActionResult(ok, "", msg.isEmpty() ? (ok ? "Forwarded callback" : "Callback rejected") : msg);
        } catch (IOException | IllegalArgumentException e) {
            return new ActionResult(false, "", safeErr(e, token));
        }
    }

    @NonNull
    public AntigravityAccountsState fetchAntigravityAccounts(@NonNull String baseUrl,
                                                             @Nullable String token,
                                                             boolean allowLocalCleartext) {
        try {
            JsonObject res = getJson(baseUrl, "api/agy/accounts", token, allowLocalCleartext);
            if (res == null) {
                return new AntigravityAccountsState(false, false, "", "", Collections.emptyList(), "Empty response");
            }
            List<AntigravityAccountEntry> list = new ArrayList<>();
            String activeEmail = "";
            String activeName = "";
            if (res.has("current") && res.get("current").isJsonObject()) {
                JsonObject cur = res.getAsJsonObject("current");
                activeEmail = str(cur, "email");
                activeName = str(cur, "name");
            } else {
                activeEmail = str(res, "email");
                activeName = str(res, "name");
            }
            if (res.has("accounts") && res.get("accounts").isJsonArray()) {
                for (JsonElement el : res.getAsJsonArray("accounts")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject a = el.getAsJsonObject();
                    String email = str(a, "email");
                    String name = str(a, "name");
                    boolean active = bool(a, "active") || (!activeEmail.isEmpty() && activeEmail.equalsIgnoreCase(email));
                    String method = str(a, "method");
                    if (active && activeEmail.isEmpty()) {
                        activeEmail = email;
                        activeName = name;
                    }
                    list.add(new AntigravityAccountEntry(email, name, active, method));
                }
            }
            boolean signedIn = !activeEmail.isEmpty() || !list.isEmpty() || bool(res, "signedIn");
            return new AntigravityAccountsState(true, signedIn, activeEmail, activeName, list, "");
        } catch (IOException | IllegalArgumentException e) {
            return new AntigravityAccountsState(false, false, "", "", Collections.emptyList(), safeErr(e, token));
        }
    }

    @NonNull
    public ActionResult switchAntigravityAccount(@NonNull String baseUrl,
                                                 @Nullable String token,
                                                 @NonNull String email,
                                                 boolean allowLocalCleartext) {
        try {
            JsonObject body = new JsonObject();
            body.addProperty("email", email.trim());
            body.addProperty("saveCurrent", true);
            JsonObject res = postJson(baseUrl, "api/agy/accounts/switch", body, token, allowLocalCleartext);
            boolean ok = res != null && (!res.has("success") || bool(res, "success"));
            return new ActionResult(ok, "", res != null ? str(res, "error") : "No response");
        } catch (IOException | IllegalArgumentException e) {
            return new ActionResult(false, "", safeErr(e, token));
        }
    }

    @NonNull
    public QuotaSnapshot fetchQuotas(@NonNull String baseUrl,
                                     @Nullable String token,
                                     boolean allowLocalCleartext) {
        try {
            JsonObject res = getJson(baseUrl, "api/quotas", token, allowLocalCleartext);
            if (res == null || res.entrySet().isEmpty()) {
                return new QuotaSnapshot(false, "", "");
            }
            String plan = str(res, "plan");
            if (plan.isEmpty()) plan = str(res, "tier");
            String promptCredits = str(res, "promptCredits");
            String flowCredits = str(res, "flowCredits");
            StringBuilder sum = new StringBuilder();
            if (!promptCredits.isEmpty()) sum.append("Prompt credits: ").append(promptCredits);
            if (!flowCredits.isEmpty()) {
                if (sum.length() > 0) sum.append(" · ");
                sum.append("Flow credits: ").append(flowCredits);
            }
            if (sum.length() == 0 && res.has("summary")) {
                sum.append(str(res, "summary"));
            }
            return new QuotaSnapshot(!plan.isEmpty() || sum.length() > 0, plan, sum.toString());
        } catch (IOException | IllegalArgumentException e) {
            return new QuotaSnapshot(false, "", "");
        }
    }

    @NonNull
    public ClaudeLoginState startClaudeLogin(@NonNull String baseUrl,
                                             @Nullable String token,
                                             @NonNull String method,
                                             boolean allowLocalCleartext) {
        try {
            JsonObject body = new JsonObject();
            body.addProperty("method", method);
            JsonObject res = postJson(baseUrl, "api/claude/auth/login", body, token, allowLocalCleartext);
            if (res == null || !bool(res, "success")) {
                return new ClaudeLoginState(false, "", "error", "", "",
                        res != null ? str(res, "error") : "Claude login unavailable on Bridge");
            }
            return parseClaudeLogin(res.getAsJsonObject("login"));
        } catch (IOException | IllegalArgumentException e) {
            return new ClaudeLoginState(false, "", "error", "", "", safeErr(e, token));
        }
    }

    @NonNull
    public ClaudeLoginState pollClaudeLogin(@NonNull String baseUrl,
                                            @Nullable String token,
                                            @NonNull String loginId,
                                            boolean allowLocalCleartext) {
        try {
            JsonObject res = getJson(baseUrl, "api/claude/auth/login/" + loginId, token, allowLocalCleartext);
            if (res == null || !bool(res, "success")) {
                return new ClaudeLoginState(false, loginId, "error", "", "",
                        res != null ? str(res, "error") : "Status check failed");
            }
            return parseClaudeLogin(res.getAsJsonObject("login"));
        } catch (IOException | IllegalArgumentException e) {
            return new ClaudeLoginState(false, loginId, "error", "", "", safeErr(e, token));
        }
    }

    @NonNull
    public ClaudeLoginState submitClaudeLoginCode(@NonNull String baseUrl,
                                                  @Nullable String token,
                                                  @NonNull String loginId,
                                                  @NonNull String code,
                                                  boolean allowLocalCleartext) {
        try {
            JsonObject body = new JsonObject();
            body.addProperty("code", code.trim());
            JsonObject res = postJson(baseUrl, "api/claude/auth/login/" + loginId + "/code",
                    body, token, allowLocalCleartext);
            if (res == null || !bool(res, "success")) {
                return new ClaudeLoginState(false, loginId, "error", "", "",
                        res != null ? str(res, "error") : "Code submission rejected");
            }
            return parseClaudeLogin(res.getAsJsonObject("login"));
        } catch (IOException | IllegalArgumentException e) {
            return new ClaudeLoginState(false, loginId, "error", "", "", safeErr(e, token));
        }
    }

    @NonNull
    public ActionResult forwardOpenCodeCallback(@NonNull String baseUrl,
                                                @Nullable String token,
                                                @NonNull String callbackUrl,
                                                boolean allowLocalCleartext) {
        if (!OAuthPkceUtil.isLoopbackCallbackString(callbackUrl)) {
            return new ActionResult(false, "", "Expected loopback callback URL (http://127.0.0.1 or localhost).");
        }
        try {
            JsonObject body = new JsonObject();
            body.addProperty("url", callbackUrl.trim());
            JsonObject res = postJson(baseUrl, "api/opencode/oauth-callback", body, token, allowLocalCleartext);
            boolean ok = res != null && bool(res, "success");
            return new ActionResult(ok, "", res != null ? str(res, "error") : "No response");
        } catch (IOException | IllegalArgumentException e) {
            return new ActionResult(false, "", safeErr(e, token));
        }
    }

    @NonNull
    public AgentBridgeStatus fetchAgentStatus(@NonNull String baseUrl,
                                              @Nullable String token,
                                              @NonNull String agentSlug,
                                              boolean allowLocalCleartext) {
        try {
            JsonObject res = getJson(baseUrl, "api/" + agentSlug + "/status", token, allowLocalCleartext);
            if (res == null) {
                return new AgentBridgeStatus(false, false, false, "", "", Collections.emptyList(), "Empty response");
            }
            boolean installed = bool(res, "installed");
            boolean running = bool(res, "running");
            String version = str(res, "version");
            String binary = str(res, "binary");
            String error = str(res, "error");
            List<String> logs = new ArrayList<>();
            if (res.has("logs") && res.get("logs").isJsonArray()) {
                for (JsonElement el : res.getAsJsonArray("logs")) {
                    if (el.isJsonPrimitive()) logs.add(el.getAsString());
                }
            }
            return new AgentBridgeStatus(true, installed, running, version, binary, logs, error);
        } catch (IOException | IllegalArgumentException e) {
            return new AgentBridgeStatus(false, false, false, "", "", Collections.emptyList(), safeErr(e, token));
        }
    }

    @NonNull
    public ActionResult controlAgent(@NonNull String baseUrl,
                                     @Nullable String token,
                                     @NonNull String agentSlug,
                                     @NonNull String action,
                                     boolean allowLocalCleartext) {
        try {
            JsonObject res = postJson(baseUrl, "api/" + agentSlug + "/" + action, new JsonObject(), token, allowLocalCleartext);
            boolean ok = res != null && (!res.has("success") || bool(res, "success"));
            String err = res != null ? str(res, "error") : "Empty response";
            return new ActionResult(ok, "", err);
        } catch (IOException | IllegalArgumentException e) {
            return new ActionResult(false, "", safeErr(e, token));
        }
    }

    @NonNull
    public AgentBridgeStatus probeLocalOllama(@NonNull String baseUrl, boolean allowLocalCleartext) {
        try {
            JsonObject res = getJson(baseUrl, "api/tags", null, allowLocalCleartext);
            if (res == null || !res.has("models") || !res.get("models").isJsonArray()) {
                return new AgentBridgeStatus(false, false, false, "", baseUrl, Collections.emptyList(),
                        "Local inference endpoint did not return Ollama /api/tags");
            }
            JsonArray arr = res.getAsJsonArray("models");
            List<String> names = new ArrayList<>();
            for (JsonElement el : arr) {
                if (el.isJsonObject()) {
                    String n = str(el.getAsJsonObject(), "name");
                    if (!n.isEmpty()) names.add("Model: " + n);
                }
            }
            return new AgentBridgeStatus(true, true, true, arr.size() + " local models", baseUrl, names, "");
        } catch (IOException | IllegalArgumentException e) {
            return new AgentBridgeStatus(false, false, false, "", baseUrl, Collections.emptyList(), safeErr(e, null));
        }
    }

    @Nullable
    private JsonObject getJson(String baseUrl, String path, @Nullable String token, boolean allowLocal) throws IOException {
        String url = EndpointValidator.resolveEndpointUrl(baseUrl, path, allowLocal);
        Request.Builder rb = new Request.Builder().url(url).header("Accept", "application/json").get();
        applyBridgeAuthHeaders(rb, token);
        try (Response resp = httpClient.newCall(rb.build()).execute()) {
            ResponseBody body = resp.body();
            String raw = body != null ? body.string() : "";
            JsonObject parsed = parseObject(raw);
            if (!resp.isSuccessful()) {
                String msg = parsed != null && !str(parsed, "message").isEmpty()
                        ? str(parsed, "message")
                        : (parsed != null && !str(parsed, "error").isEmpty()
                                ? str(parsed, "error") : ("HTTP " + resp.code()));
                throw new BridgeHttpException(resp.code(), msg);
            }
            return parsed;
        }
    }

    @Nullable
    private JsonObject postJson(String baseUrl, String path, JsonObject payload,
                                @Nullable String token, boolean allowLocal) throws IOException {
        String url = EndpointValidator.resolveEndpointUrl(baseUrl, path, allowLocal);
        Request.Builder rb = new Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .post(RequestBody.create(payload.toString(), JSON));
        applyBridgeAuthHeaders(rb, token);
        try (Response resp = httpClient.newCall(rb.build()).execute()) {
            ResponseBody body = resp.body();
            String raw = body != null ? body.string() : "";
            JsonObject parsed = parseObject(raw);
            if (!resp.isSuccessful()) {
                String msg = parsed != null && !str(parsed, "message").isEmpty()
                        ? str(parsed, "message")
                        : (parsed != null && !str(parsed, "error").isEmpty()
                                ? str(parsed, "error") : ("HTTP " + resp.code()));
                throw new BridgeHttpException(resp.code(), msg);
            }
            return parsed;
        }
    }

    private static ClaudeLoginState parseClaudeLogin(@Nullable JsonObject login) {
        if (login == null) {
            return new ClaudeLoginState(false, "", "error", "", "", "Missing login payload");
        }
        return new ClaudeLoginState(
                true,
                str(login, "login_id"),
                str(login, "state"),
                str(login, "automatic_url"),
                str(login, "manual_url"),
                str(login, "error")
        );
    }

    @Nullable
    private static JsonObject parseObject(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            JsonElement el = JsonParser.parseString(raw);
            return el.isJsonObject() ? el.getAsJsonObject() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String safeErr(Exception e, @Nullable String secret) {
        String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        return secret != null && !secret.isEmpty() ? LogRedactor.redact(msg, List.of(secret)) : LogRedactor.redact(msg);
    }

    private static String str(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonPrimitive()) return "";
        return obj.get(key).getAsString();
    }

    private static boolean bool(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonPrimitive()) return false;
        try {
            return obj.get(key).getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }
}
