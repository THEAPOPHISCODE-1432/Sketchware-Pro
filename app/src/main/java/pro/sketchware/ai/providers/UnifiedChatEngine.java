package pro.sketchware.ai.providers;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.OkHttpClient;
import pro.sketchware.ai.auth.AuthenticationManager;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiProviderError;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.ProviderConnectionStatus;
import pro.sketchware.ai.network.AiChatHandle;
import pro.sketchware.ai.network.AiChatListener;
import pro.sketchware.ai.network.AiChatRequest;
import pro.sketchware.ai.security.LogRedactor;
import pro.sketchware.ai.security.SecureCredentialStore;

/**
 * Unified AI execution engine routing normalized chat requests across OpenAI, Anthropic Claude,
 * Google Gemini, Google Antigravity, GitHub Copilot-compatible, and Custom adapters.
 * Automatically refreshes OAuth tokens on the same account when supported, enforces explicit-only
 * fallback policies, and normalizes streaming + error reporting.
 */
public final class UnifiedChatEngine {

    private static final OkHttpClient DEFAULT_CLIENT = new OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build();

    private final AiProviderRepository repository;
    private final SecureCredentialStore credentialStore;
    private final AuthenticationManager authenticationManager;
    private final ProviderRegistry registry;
    private final ModelRegistry modelRegistry;
    private final StreamingManager streamingManager;
    private final OkHttpClient httpClient;

    public UnifiedChatEngine(@NonNull Context context) {
        this(
                new AiProviderRepository(context),
                new SecureCredentialStore(new pro.sketchware.ai.security.KeystoreSecretStore(context)),
                new AuthenticationManager(context),
                new ProviderRegistry(),
                new ModelRegistry(),
                new StreamingManager(),
                DEFAULT_CLIENT
        );
    }

    public UnifiedChatEngine(@NonNull AiProviderRepository repository,
                             @NonNull SecureCredentialStore credentialStore,
                             @NonNull AuthenticationManager authenticationManager,
                             @NonNull ProviderRegistry registry,
                             @NonNull ModelRegistry modelRegistry,
                             @NonNull StreamingManager streamingManager,
                             @NonNull OkHttpClient httpClient) {
        this.repository = repository;
        this.credentialStore = credentialStore;
        this.authenticationManager = authenticationManager;
        this.registry = registry;
        this.modelRegistry = modelRegistry;
        this.streamingManager = streamingManager;
        this.httpClient = httpClient;
    }

    public StreamingManager getStreamingManager() {
        return streamingManager;
    }

    public ModelRegistry getModelRegistry() {
        return modelRegistry;
    }

    /**
     * Dispatches a chat request asynchronously on the engine worker thread and returns a
     * cancellable {@link AiChatHandle} immediately.
     */
    @NonNull
    public AiChatHandle sendChat(@NonNull AiProviderConfig config,
                                 @NonNull AiChatRequest request,
                                 @NonNull AiChatListener listener) {
        String requestedModel = request.getModelOverride() != null && !request.getModelOverride().trim().isEmpty()
                ? request.getModelOverride().trim()
                : config.getModelId().trim();
        AiProviderError modelError = modelRegistry.validateModelSelection(config, requestedModel);
        if (modelError != null) {
            AiChatHandle immediateHandle = new AiChatHandle();
            immediateHandle.markCompleted();
            listener.onStarted();
            listener.onError(modelError.formatDisplayMessage(), 400);
            return immediateHandle;
        }

        AiChatHandle handle = new AiChatHandle();
        String streamKey = config.getId() + ":" + UUID.randomUUID();
        streamingManager.register(streamKey, handle);

        Thread worker = new Thread(() -> executeWithRefreshRetry(config, request, handle, streamKey, listener),
                "AiStudio-UnifiedChat");
        worker.setDaemon(true);
        worker.start();
        return handle;
    }

    /**
     * Legacy convenience overload used when callers already hold explicit transient secret credentials
     * (such as one-off diagnostic probes or tests).
     */
    @NonNull
    public AiChatHandle sendChatDirect(@NonNull AiProviderConfig config,
                                       @Nullable String transientCredential,
                                       @Nullable Map<String, String> customHeaders,
                                       @NonNull AiChatRequest request,
                                       @NonNull AiChatListener listener) {
        AiChatHandle handle = new AiChatHandle();
        String streamKey = config.getId() + ":" + UUID.randomUUID();
        streamingManager.register(streamKey, handle);

        Thread worker = new Thread(() -> {
            try {
                ProviderAdapter adapter = registry.getAdapter(config);
                adapter.executeChat(config, transientCredential, customHeaders, request, handle, httpClient, listener);
            } finally {
                streamingManager.unregister(streamKey, handle);
            }
        }, "AiStudio-DirectChat");
        worker.setDaemon(true);
        worker.start();
        return handle;
    }

    private void executeWithRefreshRetry(@NonNull AiProviderConfig config,
                                         @NonNull AiChatRequest request,
                                         @NonNull AiChatHandle handle,
                                         @NonNull String streamKey,
                                         @NonNull AiChatListener outerListener) {
        try {
            if (handle.isCancelled()) {
                outerListener.onCancelled("");
                return;
            }
            AuthenticationManager.TokenResolution tokenRes =
                    authenticationManager.resolveAndRefreshCredential(config);
            if (!tokenRes.isAvailable()) {
                if (tokenRes.isExpired()) {
                    authenticationManager.markExpired(config.getId(), tokenRes.getErrorMessage());
                } else {
                    authenticationManager.updateVerificationStatus(
                            config.getId(), ProviderConnectionStatus.AUTH_REQUIRED, tokenRes.getErrorMessage());
                }
                outerListener.onStarted();
                outerListener.onError(LogRedactor.redact(tokenRes.getErrorMessage()), tokenRes.isExpired() ? 401 : 0);
                return;
            }

            Map<String, String> customHeaders = repository.getCustomHeaders(config);
            ProviderAdapter adapter = registry.getAdapter(config);
            long requestStartNs = System.nanoTime();

            AiChatListener trackingWrapper = new AiChatListener() {
                @Override
                public void onStarted() {
                    outerListener.onStarted();
                }

                @Override
                public void onDelta(@NonNull String textDelta) {
                    outerListener.onDelta(textDelta);
                }

                @Override
                public void onComplete(@NonNull ChatMessage assistantMessage, @NonNull UsageInfo usage) {
                    long latencyMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - requestStartNs));
                    SessionUsageTracker.getInstance().record(
                            config.getId(), usage.promptTokens, usage.completionTokens, usage.totalTokens, latencyMs);
                    outerListener.onComplete(assistantMessage, usage);
                }

                @Override
                public void onCancelled(@NonNull String partialContent) {
                    outerListener.onCancelled(partialContent);
                }

                @Override
                public void onError(@NonNull String sanitizedError, int httpCode) {
                    outerListener.onError(sanitizedError, httpCode);
                }
            };

            boolean canRetryAfter401 = config.getAuthMethod().isOAuthBased()
                    && credentialStore.hasOAuthRefreshToken(config.getId());

            if (!canRetryAfter401) {
                adapter.executeChat(config, tokenRes.getSecret(), customHeaders, request, handle, httpClient, trackingWrapper);
                return;
            }

            AtomicBoolean needRetryWithRefresh = new AtomicBoolean(false);
            AtomicBoolean startedDelivered = new AtomicBoolean(false);

            AiChatListener interceptListener = new AiChatListener() {
                @Override
                public void onStarted() {
                    if (startedDelivered.compareAndSet(false, true)) {
                        outerListener.onStarted();
                    }
                }

                @Override
                public void onDelta(@NonNull String textDelta) {
                    outerListener.onDelta(textDelta);
                }

                @Override
                public void onComplete(@NonNull ChatMessage assistantMessage, @NonNull UsageInfo usage) {
                    long latencyMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - requestStartNs));
                    SessionUsageTracker.getInstance().record(
                            config.getId(), usage.promptTokens, usage.completionTokens, usage.totalTokens, latencyMs);
                    authenticationManager.updateVerificationStatus(
                            config.getId(), ProviderConnectionStatus.CONNECTED, "Verified");
                    outerListener.onComplete(assistantMessage, usage);
                }

                @Override
                public void onCancelled(@NonNull String partialContent) {
                    outerListener.onCancelled(partialContent);
                }

                @Override
                public void onError(@NonNull String sanitizedError, int httpCode) {
                    if (httpCode == 401 && !handle.isCancelled()) {
                        needRetryWithRefresh.set(true);
                    } else {
                        if (httpCode == 401 || httpCode == 403) {
                            authenticationManager.markExpired(config.getId(), sanitizedError);
                        }
                        outerListener.onError(sanitizedError, httpCode);
                    }
                }
            };

            adapter.executeChat(config, tokenRes.getSecret(), customHeaders, request, handle, httpClient, interceptListener);

            if (needRetryWithRefresh.get() && !handle.isCancelled()) {
                AuthenticationManager.AuthFlowOutcome refreshed = authenticationManager.refreshOAuthSession(config);
                if (!refreshed.isSuccess()) {
                    outerListener.onError("Authentication expired: " + refreshed.getMessage(), 401);
                    return;
                }
                String freshToken = credentialStore.getOAuthAccessToken(config.getId());
                AiChatHandle retryHandle = new AiChatHandle();
                streamingManager.register(streamKey, retryHandle);
                handle.setCancelHook(retryHandle::cancel);
                adapter.executeChat(config, freshToken, customHeaders, request, retryHandle, httpClient, trackingWrapper);
            }
        } finally {
            streamingManager.unregister(streamKey, handle);
            handle.markCompleted();
        }
    }

    /**
     * Returns an explicitly configured, connected fallback provider ONLY when fallback has been
     * enabled by the user. Never silently routes traffic without user-configured rules & confirmation.
     */
    @Nullable
    public AiProviderConfig findAuthorizedFallback(@NonNull AiProviderConfig failedPrimary,
                                                   @NonNull AiStudioSettings settings) {
        if (!settings.isAllowProviderFallback()) {
            return null;
        }
        List<String> configuredOrder = settings.getFallbackProviderIds();
        for (String id : configuredOrder) {
            if (id.equals(failedPrimary.getId())) continue;
            AiProviderConfig candidate = repository.getProvider(id);
            if (candidate == null) continue;
            if (isProviderReady(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    public boolean isProviderReady(@NonNull AiProviderConfig config) {
        if (!config.getAuthType().requiresSecret()) {
            return true;
        }
        return credentialStore.hasAnyCredential(config.getId())
                && !credentialStore.isOAuthAccessTokenExpired(config.getId(), 0L);
    }
}
