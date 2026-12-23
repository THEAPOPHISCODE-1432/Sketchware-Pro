package pro.sketchware.ai.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Normalized error representation produced by {@link pro.sketchware.ai.providers.ErrorHandler}.
 */
public final class AiProviderError {

    public enum ErrorCategory {
        AUTH_INVALID,
        AUTH_EXPIRED,
        CANCELLED,
        NETWORK,
        UNAVAILABLE,
        RATE_LIMITED,
        UNSUPPORTED_MODEL,
        STREAM_INTERRUPTED,
        POLICY_LIMITATION,
        CONFIGURATION,
        UNKNOWN
    }

    private final ErrorCategory category;
    private final int httpCode;
    private final boolean retryable;
    private final boolean reauthRequired;
    private final String message;
    private final String suggestedAction;
    @Nullable
    private final ProviderType providerType;

    public AiProviderError(@NonNull ErrorCategory category,
                           int httpCode,
                           boolean retryable,
                           boolean reauthRequired,
                           @NonNull String message,
                           @NonNull String suggestedAction,
                           @Nullable ProviderType providerType) {
        this.category = category;
        this.httpCode = httpCode;
        this.retryable = retryable;
        this.reauthRequired = reauthRequired;
        this.message = message;
        this.suggestedAction = suggestedAction;
        this.providerType = providerType;
    }

    public ErrorCategory getCategory() {
        return category;
    }

    public int getHttpCode() {
        return httpCode;
    }

    public boolean isRetryable() {
        return retryable;
    }

    public boolean isReauthRequired() {
        return reauthRequired;
    }

    public String getMessage() {
        return message;
    }

    public String getSuggestedAction() {
        return suggestedAction;
    }

    @Nullable
    public ProviderType getProviderType() {
        return providerType;
    }

    public String formatDisplayMessage() {
        if (suggestedAction.isEmpty()) {
            return message;
        }
        return message + " — " + suggestedAction;
    }
}
