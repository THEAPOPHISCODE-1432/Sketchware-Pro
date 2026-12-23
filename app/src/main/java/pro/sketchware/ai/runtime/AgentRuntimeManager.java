package pro.sketchware.ai.runtime;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import pro.sketchware.ai.accounts.BridgeHubClient;
import pro.sketchware.ai.agents.AgentConfigState;
import pro.sketchware.ai.agents.AgentKind;
import pro.sketchware.ai.agents.AgentRegistry;
import pro.sketchware.ai.model.AccountSession;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.ProviderConnectionStatus;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.providers.AIProviderManager;

/**
 * Unified Agent Runtime Manager (Module 3) inspecting real installation, authentication, and
 * process/endpoint readiness across Android-native APIs and AntiGem Bridge CLI targets.
 * Never simulates unavailable CLIs as installed or authenticated.
 */
public final class AgentRuntimeManager {

    private static final int MAX_LOG_LINES = 60;

    private final AIProviderManager providerManager;
    private final AgentRegistry agentRegistry;
    private final BridgeHubClient bridgeClient;
    private final Map<AgentKind, AgentRuntimeStatus> statusCache = new ConcurrentHashMap<>();
    private final Map<AgentKind, List<String>> runtimeLogs = new ConcurrentHashMap<>();

    public AgentRuntimeManager(@NonNull Context context) {
        this(new AIProviderManager(context), new AgentRegistry(context), new BridgeHubClient());
    }

    public AgentRuntimeManager(@NonNull AIProviderManager providerManager,
                               @NonNull AgentRegistry agentRegistry,
                               @NonNull BridgeHubClient bridgeClient) {
        this.providerManager = providerManager;
        this.agentRegistry = agentRegistry;
        this.bridgeClient = bridgeClient;
    }

    public AgentRegistry getAgentRegistry() {
        return agentRegistry;
    }

    public BridgeHubClient getBridgeClient() {
        return bridgeClient;
    }

    @NonNull
    public AgentRuntimeStatus getCachedOrInitialStatus(@NonNull AgentKind kind) {
        AgentRuntimeStatus cached = statusCache.get(kind);
        if (cached != null) return cached;
        return refreshStatus(kind, false);
    }

    @NonNull
    public AgentRuntimeStatus refreshStatus(@NonNull AgentKind kind, boolean probeNetwork) {
        AgentConfigState cfg = agentRegistry.getAgent(kind);
        RuntimeTargetMode mode = cfg.getRuntimeTarget();

        if (mode == RuntimeTargetMode.ANDROID_NATIVE_API) {
            return inspectNativeApiStatus(kind, cfg, probeNetwork);
        }
        return inspectBridgeOrServerStatus(kind, cfg, probeNetwork);
    }

    @NonNull
    public AgentRuntimeStatus startAgent(@NonNull AgentKind kind) {
        AgentConfigState cfg = agentRegistry.getAgent(kind);
        appendLog(kind, "Starting " + kind.getDisplayName() + " in " + cfg.getRuntimeTarget().getDisplayName() + " mode...");

        if (cfg.getRuntimeTarget() == RuntimeTargetMode.ANDROID_NATIVE_API) {
            AiProviderConfig provider = findMatchingProvider(kind, cfg);
            if (provider == null) {
                appendLog(kind, "Start blocked: no matching account connected in Accounts tab.");
                return refreshStatus(kind, false);
            }
            providerManager.setActiveProvider(provider.getId());
            appendLog(kind, "Active provider switched to " + provider.getName() + " (" + provider.getModelId() + ")");
            return refreshStatus(kind, kind == AgentKind.ON_DEVICE_AI);
        }

        String bridgeUrl = providerManager.getRepository().getSettings().getBridgeBaseUrl();
        String slug = kind.getBridgeSlug();
        if (slug.isEmpty()) {
            appendLog(kind, "Bridge lifecycle control is not applicable to " + kind.getDisplayName());
            return refreshStatus(kind, true);
        }
        if ("agy".equals(slug)) {
            appendLog(kind, "AGY Hub starts automatically with Bridge (/api/status). Probing accounts...");
            return refreshStatus(kind, true);
        }
        BridgeHubClient.ActionResult res = bridgeClient.controlAgent(
                bridgeUrl, findBridgeSecret(), slug, "start", isLoopbackUrl(bridgeUrl));
        appendLog(kind, res.success ? "Bridge start accepted" : "Bridge start failed: " + res.message);
        return refreshStatus(kind, true);
    }

    @NonNull
    public AgentRuntimeStatus stopAgent(@NonNull AgentKind kind) {
        AgentConfigState cfg = agentRegistry.getAgent(kind);
        appendLog(kind, "Stopping " + kind.getDisplayName() + "...");
        if (cfg.getRuntimeTarget() == RuntimeTargetMode.ANDROID_NATIVE_API) {
            providerManager.getStreamingManager().cancelAll();
            appendLog(kind, "Cancelled in-flight in-app AI streams.");
            return refreshStatus(kind, false);
        }
        String bridgeUrl = providerManager.getRepository().getSettings().getBridgeBaseUrl();
        String slug = kind.getBridgeSlug();
        if ("dsh".equals(slug)) {
            BridgeHubClient.ActionResult res = bridgeClient.controlAgent(
                    bridgeUrl, findBridgeSecret(), slug, "stop", isLoopbackUrl(bridgeUrl));
            appendLog(kind, res.success ? "Stopped via Bridge" : "Stop error: " + res.message);
        } else {
            appendLog(kind, "Agent stops cleanly via Bridge hub lifecycle.");
        }
        return refreshStatus(kind, true);
    }

    @NonNull
    public AgentRuntimeStatus restartAgent(@NonNull AgentKind kind) {
        AgentConfigState cfg = agentRegistry.getAgent(kind);
        appendLog(kind, "Restarting " + kind.getDisplayName() + "...");
        if (cfg.getRuntimeTarget() == RuntimeTargetMode.ANDROID_NATIVE_API) {
            providerManager.getStreamingManager().cancelAll();
            return startAgent(kind);
        }
        String bridgeUrl = providerManager.getRepository().getSettings().getBridgeBaseUrl();
        String slug = kind.getBridgeSlug();
        if (!slug.isEmpty() && !"agy".equals(slug)) {
            BridgeHubClient.ActionResult res = bridgeClient.controlAgent(
                    bridgeUrl, findBridgeSecret(), slug, "restart", isLoopbackUrl(bridgeUrl));
            appendLog(kind, res.success ? "Bridge restart accepted" : "Bridge restart failed: " + res.message);
        }
        return refreshStatus(kind, true);
    }

    @NonNull
    public List<String> getLogs(@NonNull AgentKind kind) {
        List<String> list = runtimeLogs.get(kind);
        return list != null ? new ArrayList<>(list) : Collections.emptyList();
    }

    @Nullable
    public AiProviderConfig findMatchingProvider(@NonNull AgentKind kind, @NonNull AgentConfigState cfg) {
        List<AiProviderConfig> all = providerManager.getRepository().listProviders();
        if (!cfg.getLinkedProviderId().isEmpty()) {
            for (AiProviderConfig p : all) {
                if (p.getId().equals(cfg.getLinkedProviderId())) {
                    return p;
                }
            }
        }
        for (AiProviderConfig p : all) {
            if (matchesAgent(kind, p)) {
                return p;
            }
        }
        return null;
    }

    private AgentRuntimeStatus inspectNativeApiStatus(AgentKind kind, AgentConfigState cfg, boolean probeNetwork) {
        AiProviderConfig matched = findMatchingProvider(kind, cfg);
        if (kind == AgentKind.ON_DEVICE_AI) {
            String localUrl = matched != null && !matched.getBaseUrl().isEmpty()
                    ? matched.getBaseUrl() : "http://127.0.0.1:11434";
            if (probeNetwork) {
                BridgeHubClient.AgentBridgeStatus local =
                        bridgeClient.probeLocalOllama(localUrl, isLoopbackUrl(localUrl));
                for (String line : local.recentLogs) appendLog(kind, line);
                AgentRuntimeStatus st = new AgentRuntimeStatus(
                        kind, RuntimeTargetMode.ANDROID_NATIVE_API,
                        local.installed, local.installed, local.running,
                        local.version.isEmpty() ? "Local HTTP" : local.version,
                        local.installed ? "Local engine online at " + localUrl
                                : "No local inference daemon reachable at " + localUrl,
                        getLogs(kind));
                statusCache.put(kind, st);
                return st;
            }
            boolean hasCfg = matched != null;
            AgentRuntimeStatus st = new AgentRuntimeStatus(
                    kind, RuntimeTargetMode.ANDROID_NATIVE_API,
                    hasCfg, hasCfg, false,
                    hasCfg ? matched.getModelId() : "Not configured",
                    hasCfg ? "Configured local endpoint: " + matched.getBaseUrl() + " (tap Refresh to probe)"
                            : "Add Ollama or LM Studio URL in Accounts to run On-Device / Local inference.",
                    getLogs(kind));
            statusCache.put(kind, st);
            return st;
        }

        if (matched == null) {
            AgentRuntimeStatus st = new AgentRuntimeStatus(
                    kind, RuntimeTargetMode.ANDROID_NATIVE_API,
                    true, false, false,
                    "In-App Adapter",
                    "In-app HTTP adapter ready — sign in under Accounts to authenticate.",
                    getLogs(kind));
            statusCache.put(kind, st);
            return st;
        }

        AccountSession session = providerManager.getAuthenticationManager().getSession(matched.getId());
        boolean authOk = session.getStatus() == ProviderConnectionStatus.CONNECTED
                && !session.isTokenExpired(System.currentTimeMillis(), 0L);
        String ver = !session.getAgentVersion().isEmpty()
                ? session.getAgentVersion() : "In-App API (" + matched.getModelId() + ")";
        String summary = authOk
                ? "Authenticated via " + matched.getName() + " (" + matched.getModelId() + ")"
                : "Needs authentication: " + session.getStatusMessage();
        AgentRuntimeStatus st = new AgentRuntimeStatus(
                kind, RuntimeTargetMode.ANDROID_NATIVE_API,
                true, authOk, authOk, ver, summary, getLogs(kind));
        statusCache.put(kind, st);
        return st;
    }

    private AgentRuntimeStatus inspectBridgeOrServerStatus(AgentKind kind, AgentConfigState cfg, boolean probeNetwork) {
        AiStudioSettings settings = providerManager.getRepository().getSettings();
        String bridgeUrl = settings.getBridgeBaseUrl();
        if (!probeNetwork) {
            AgentRuntimeStatus st = new AgentRuntimeStatus(
                    kind, cfg.getRuntimeTarget(),
                    false, false, false, "Bridge (Unchecked)",
                    "Uses " + bridgeUrl + " — tap Refresh Status to verify CLI installation.",
                    getLogs(kind));
            statusCache.put(kind, st);
            return st;
        }
        String secret = findBridgeSecret();
        boolean allowLocal = isLoopbackUrl(bridgeUrl);
        if (kind == AgentKind.ANTIGRAVITY) {
            BridgeHubClient.BridgeStatus bs = bridgeClient.probeBridge(bridgeUrl, secret, allowLocal);
            BridgeHubClient.AntigravityAccountsState agy = bs.reachable
                    ? bridgeClient.fetchAntigravityAccounts(bridgeUrl, secret, allowLocal)
                    : new BridgeHubClient.AntigravityAccountsState(false, false, "", "", Collections.emptyList(), bs.error);
            String ver = !bs.version.isEmpty() ? "Bridge " + bs.version : "Bridge";
            String summary = !bs.reachable
                    ? "Bridge offline at " + bridgeUrl + ": " + bs.error
                    : (agy.signedIn ? "AGY signed in: " + agy.activeEmail : "Bridge online (" + bs.hubStatus + "); sign in via Accounts.");
            AgentRuntimeStatus st = new AgentRuntimeStatus(
                    kind, cfg.getRuntimeTarget(),
                    bs.reachable && bs.hubActive, agy.signedIn, bs.hubActive, ver, summary, getLogs(kind));
            statusCache.put(kind, st);
            return st;
        }

        if (kind.getBridgeSlug().isEmpty()) {
            return inspectNativeApiStatus(kind, cfg, true);
        }

        BridgeHubClient.AgentBridgeStatus stBridge =
                bridgeClient.fetchAgentStatus(bridgeUrl, secret, kind.getBridgeSlug(), allowLocal);
        for (String line : stBridge.recentLogs) appendLog(kind, line);
        AiProviderConfig matched = findMatchingProvider(kind, cfg);
        boolean authOk = matched != null
                && providerManager.getAuthenticationManager().getSession(matched.getId()).getStatus()
                == ProviderConnectionStatus.CONNECTED;
        String summary;
        if (!stBridge.reachable) {
            summary = "Bridge unreachable at " + bridgeUrl + ": " + stBridge.error;
        } else if (!stBridge.installed) {
            summary = kind.getDisplayName() + " CLI is not installed on Bridge host.";
        } else {
            summary = stBridge.running
                    ? "Running on Bridge (" + stBridge.version + ")"
                    : "Installed (" + stBridge.version + "), stopped";
        }
        AgentRuntimeStatus out = new AgentRuntimeStatus(
                kind, cfg.getRuntimeTarget(),
                stBridge.installed, stBridge.installed || authOk, stBridge.running,
                stBridge.version.isEmpty() ? "CLI" : stBridge.version,
                summary, getLogs(kind));
        statusCache.put(kind, out);
        return out;
    }

    private static boolean matchesAgent(AgentKind kind, AiProviderConfig p) {
        String nameLower = p.getName().toLowerCase(Locale.ROOT);
        String urlLower = p.getBaseUrl().toLowerCase(Locale.ROOT);
        return switch (kind) {
            case ANTIGRAVITY -> p.getProviderType() == ProviderType.GOOGLE_ANTIGRAVITY;
            case CLAUDE_CODE -> p.getProviderType() == ProviderType.ANTHROPIC_CLAUDE;
            case CODEX -> p.getProviderType() == ProviderType.OPENAI;
            case DEEPSEEK_HARNESS -> nameLower.contains("deepseek") || urlLower.contains("deepseek");
            case OPENCODE -> nameLower.contains("opencode") || nameLower.contains("openrouter")
                    || p.getProviderType() == ProviderType.CUSTOM_COMPATIBLE;
            case ON_DEVICE_AI -> p.isAllowLocalCleartext()
                    && (urlLower.contains("127.0.0.1") || urlLower.contains("localhost"))
                    && p.getProviderType() != ProviderType.ANTIGEM_BRIDGE;
        };
    }

    @Nullable
    private String findBridgeSecret() {
        String hostToken = providerManager.getCredentialStore().getBridgeToken();
        if (hostToken != null && !hostToken.trim().isEmpty()) {
            return hostToken.trim();
        }
        for (AiProviderConfig p : providerManager.getRepository().listProviders()) {
            if (p.getProviderType() == ProviderType.ANTIGEM_BRIDGE) {
                return providerManager.getCredentialStore().getApiKey(p.getId());
            }
        }
        return null;
    }

    private static boolean isLoopbackUrl(String url) {
        String l = url != null ? url.toLowerCase(Locale.ROOT) : "";
        return l.startsWith("http://127.0.0.1") || l.startsWith("http://localhost");
    }

    private void appendLog(AgentKind kind, String line) {
        if (line == null || line.trim().isEmpty()) return;
        runtimeLogs.compute(kind, (k, existing) -> {
            List<String> list = existing != null ? new ArrayList<>(existing) : new ArrayList<>();
            list.add(line);
            if (list.size() > MAX_LOG_LINES) {
                return new ArrayList<>(list.subList(list.size() - MAX_LOG_LINES, list.size()));
            }
            return list;
        });
    }
}
