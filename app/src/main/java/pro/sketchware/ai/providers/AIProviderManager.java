package pro.sketchware.ai.providers;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import pro.sketchware.ai.auth.AuthenticationManager;
import pro.sketchware.ai.auth.OAuthManager;
import pro.sketchware.ai.model.AccountSession;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.ProviderConnectionStatus;
import pro.sketchware.ai.model.ProviderModelInfo;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.network.AiChatHandle;
import pro.sketchware.ai.network.AiChatListener;
import pro.sketchware.ai.network.AiChatRequest;
import pro.sketchware.ai.security.KeystoreSecretStore;
import pro.sketchware.ai.security.SecureCredentialStore;

/**
 * Top-level Multi-AI Account Manager facade orchestrating providers, official auth flows,
 * credential storage, model discovery, diagnostics, and unified chat execution.
 */
public final class AIProviderManager {

    public static final class ManagedAccountItem {
        private final AiProviderConfig config;
        private final AccountSession session;
        private final ProviderMetadata metadata;
        private final boolean active;
        private final String maskedCredential;
        private final List<ProviderModelInfo> availableModels;

        public ManagedAccountItem(@NonNull AiProviderConfig config,
                                  @NonNull AccountSession session,
                                  @NonNull ProviderMetadata metadata,
                                  boolean active,
                                  @NonNull String maskedCredential,
                                  @NonNull List<ProviderModelInfo> availableModels) {
            this.config = config;
            this.session = session;
            this.metadata = metadata;
            this.active = active;
            this.maskedCredential = maskedCredential;
            this.availableModels = availableModels;
        }

        public AiProviderConfig getConfig() {
            return config;
        }

        public AccountSession getSession() {
            return session;
        }

        public ProviderMetadata getMetadata() {
            return metadata;
        }

        public boolean isActive() {
            return active;
        }

        public String getMaskedCredential() {
            return maskedCredential;
        }

        public List<ProviderModelInfo> getAvailableModels() {
            return availableModels;
        }
    }

    private final AiProviderRepository repository;
    private final SecureCredentialStore credentialStore;
    private final AuthenticationManager authenticationManager;
    private final ProviderRegistry registry;
    private final ModelRegistry modelRegistry;
    private final StreamingManager streamingManager;
    private final UnifiedChatEngine chatEngine;
    private final OAuthManager oauthManager;
    private final OkHttpClient httpClient;

    public AIProviderManager(@NonNull Context context) {
        AiProviderRepository.ConfigStorage cfgStorage = new AiProviderRepository.SharedPrefsConfigStorage(context);
        SecureCredentialStore credStore = new SecureCredentialStore(new KeystoreSecretStore(context));
        AiProviderRepository repo = new AiProviderRepository(cfgStorage, credStore.getBackingStore());
        OAuthManager oauth = new OAuthManager();
        AuthenticationManager authMgr = new AuthenticationManager(repo, credStore, cfgStorage, oauth);
        ProviderRegistry reg = new ProviderRegistry();
        ModelRegistry modReg = new ModelRegistry();
        StreamingManager streamMgr = new StreamingManager();
        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build();

        this.repository = repo;
        this.credentialStore = credStore;
        this.authenticationManager = authMgr;
        this.registry = reg;
        this.modelRegistry = modReg;
        this.streamingManager = streamMgr;
        this.oauthManager = oauth;
        this.httpClient = client;
        this.chatEngine = new UnifiedChatEngine(repo, credStore, authMgr, reg, modReg, streamMgr, client);
    }

    public AIProviderManager(@NonNull AiProviderRepository repository,
                             @NonNull SecureCredentialStore credentialStore,
                             @NonNull AuthenticationManager authenticationManager,
                             @NonNull ProviderRegistry registry,
                             @NonNull ModelRegistry modelRegistry,
                             @NonNull StreamingManager streamingManager,
                             @NonNull OAuthManager oauthManager,
                             @NonNull OkHttpClient httpClient) {
        this.repository = repository;
        this.credentialStore = credentialStore;
        this.authenticationManager = authenticationManager;
        this.registry = registry;
        this.modelRegistry = modelRegistry;
        this.streamingManager = streamingManager;
        this.oauthManager = oauthManager;
        this.httpClient = httpClient;
        this.chatEngine = new UnifiedChatEngine(
                repository, credentialStore, authenticationManager, registry, modelRegistry, streamingManager, httpClient);
    }

    public AiProviderRepository getRepository() {
        return repository;
    }

    public SecureCredentialStore getCredentialStore() {
        return credentialStore;
    }

    public AuthenticationManager getAuthenticationManager() {
        return authenticationManager;
    }

    public ProviderRegistry getRegistry() {
        return registry;
    }

    public ModelRegistry getModelRegistry() {
        return modelRegistry;
    }

    public StreamingManager getStreamingManager() {
        return streamingManager;
    }

    public UnifiedChatEngine getChatEngine() {
        return chatEngine;
    }

    public OAuthManager getOAuthManager() {
        return oauthManager;
    }

    @NonNull
    public List<ProviderMetadata> listAvailableProviders() {
        return registry.listAvailableProviders();
    }

    @NonNull
    public ProviderMetadata getProviderMetadata(@NonNull ProviderType type) {
        return registry.getAdapter(type).getMetadata();
    }

    @NonNull
    public List<ManagedAccountItem> listManagedAccounts() {
        List<AiProviderConfig> providers = repository.listProviders();
        AiProviderConfig active = getActiveOrSelectedProvider();
        String activeId = active != null ? active.getId() : "";
        List<ManagedAccountItem> out = new ArrayList<>();
        for (AiProviderConfig cfg : providers) {
            AccountSession session = authenticationManager.getSession(cfg.getId());
            if (cfg.getAuthMethod().isOAuthBased()
                    && credentialStore.hasAnyCredential(cfg.getId())
                    && credentialStore.isOAuthAccessTokenExpired(cfg.getId(), 0L)) {
                session = session.toBuilder().status(ProviderConnectionStatus.EXPIRED).build();
            }
            boolean isActive = cfg.getId().equals(activeId);
            if (isActive && session.getStatus() == ProviderConnectionStatus.CONNECTED) {
                session = session.toBuilder().status(ProviderConnectionStatus.ACTIVE).build();
            }
            out.add(new ManagedAccountItem(
                    cfg,
                    session,
                    registry.getAdapter(cfg).getMetadata(),
                    isActive,
                    credentialStore.getMaskedCredential(cfg.getId()),
                    modelRegistry.getModelsForProvider(cfg)
            ));
        }
        return Collections.unmodifiableList(out);
    }

    @Nullable
    public AiProviderConfig getActiveOrSelectedProvider() {
        AiStudioSettings settings = repository.getSettings();
        AiProviderConfig active = repository.getProvider(settings.getActiveProviderId());
        if (active != null) {
            if (!"AUTO_CONNECTED_ONLY".equals(settings.getProviderSelectionMode())
                    || chatEngine.isProviderReady(active)) {
                return active;
            }
        }
        if ("AUTO_CONNECTED_ONLY".equals(settings.getProviderSelectionMode())) {
            for (AiProviderConfig candidate : repository.listProviders()) {
                if (chatEngine.isProviderReady(candidate)) {
                    return candidate;
                }
            }
        }
        return repository.getActiveProvider();
    }

    public void setActiveProvider(@NonNull String providerId) {
        repository.setActiveProvider(providerId);
    }

    @NonNull
    public ProviderConnectionTester.ConnectionResult testProviderConnection(@NonNull AiProviderConfig config) {
        AuthenticationManager.TokenResolution res = authenticationManager.resolveAndRefreshCredential(config);
        if (!res.isAvailable()) {
            ProviderConnectionStatus status = res.isExpired()
                    ? ProviderConnectionStatus.EXPIRED
                    : ProviderConnectionStatus.AUTH_REQUIRED;
            authenticationManager.updateVerificationStatus(config.getId(), status, res.getErrorMessage());
            return new ProviderConnectionTester.ConnectionResult(
                    false, res.isExpired() ? 401 : 0, 0L, Collections.emptyList(), res.getErrorMessage());
        }
        Map<String, String> headers = repository.getCustomHeaders(config);
        ProviderAdapter adapter = registry.getAdapter(config);
        ProviderConnectionTester.ConnectionResult result =
                adapter.testConnection(config, res.getSecret(), headers, httpClient);

        if (result.isSuccess()) {
            if (!result.getDiscoveredModels().isEmpty()) {
                List<ProviderModelInfo> discovered = new ArrayList<>();
                for (String id : result.getDiscoveredModels()) {
                    discovered.add(new ProviderModelInfo(
                            id, id, config.getProviderType(), true, true, false,
                            config.getMaxTokens(), "Discovered from server"));
                }
                modelRegistry.cacheDiscoveredModels(config.getId(), discovered);
            }
            authenticationManager.updateVerificationStatus(
                    config.getId(), ProviderConnectionStatus.CONNECTED, result.getMessage());
        } else {
            ProviderConnectionStatus failStatus = (result.getHttpCode() == 401 || result.getHttpCode() == 403)
                    ? ProviderConnectionStatus.EXPIRED
                    : ProviderConnectionStatus.ERROR;
            authenticationManager.updateVerificationStatus(config.getId(), failStatus, result.getMessage());
        }
        return result;
    }

    @NonNull
    public List<ProviderModelInfo> fetchAndCacheModels(@NonNull AiProviderConfig config) {
        AuthenticationManager.TokenResolution res = authenticationManager.resolveAndRefreshCredential(config);
        if (!res.isAvailable()) {
            return Collections.emptyList();
        }
        Map<String, String> headers = repository.getCustomHeaders(config);
        List<ProviderModelInfo> models = registry.getAdapter(config)
                .listSupportedModels(config, res.getSecret(), headers, httpClient);
        if (!models.isEmpty()) {
            modelRegistry.cacheDiscoveredModels(config.getId(), models);
        }
        return models;
    }

    @NonNull
    public AuthenticationManager.AuthFlowOutcome refreshAuthentication(@NonNull AiProviderConfig config) {
        return authenticationManager.refreshOAuthSession(config);
    }

    public void disconnectAccount(@NonNull String providerId, boolean removeProviderEntry) {
        streamingManager.cancel(providerId);
        modelRegistry.clearCache(providerId);
        SessionUsageTracker.getInstance().clear(providerId);
        authenticationManager.disconnectAccount(providerId, removeProviderEntry);
    }

    @NonNull
    public AiChatHandle sendChat(@NonNull AiProviderConfig config,
                                 @NonNull AiChatRequest request,
                                 @NonNull AiChatListener listener) {
        return chatEngine.sendChat(config, request, listener);
    }

    @Nullable
    public AiProviderConfig findAuthorizedFallback(@NonNull AiProviderConfig failedPrimary) {
        return chatEngine.findAuthorizedFallback(failedPrimary, repository.getSettings());
    }
}
