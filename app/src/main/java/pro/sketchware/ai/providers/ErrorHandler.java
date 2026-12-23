package pro.sketchware.ai.providers;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;

import javax.net.ssl.SSLException;

import pro.sketchware.ai.model.AiProviderError;
import pro.sketchware.ai.model.AiProviderError.ErrorCategory;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.network.AiHttpHeaders;
import pro.sketchware.ai.security.LogRedactor;

/**
 * Maps provider HTTP codes, OAuth errors, network timeouts, model mismatches, and mid-stream drops
 * into clean, redacted {@link AiProviderError} diagnostics.
 */
public final class ErrorHandler {

    private ErrorHandler() {
    }

    @NonNull
    public static AiProviderError classifyHttpFailure(@Nullable ProviderType providerType,
                                                      int httpCode,
                                                      @Nullable String rawBody,
                                                      @Nullable List<String> secretsToRedact) {
        String summary = AiHttpHeaders.extractErrorSummary(rawBody != null ? rawBody : "", secretsToRedact);
        String lower = summary.toLowerCase(Locale.ROOT);

        if (httpCode == 401) {
            boolean expired = lower.contains("expired") || lower.contains("invalid_grant");
            return new AiProviderError(
                    expired ? ErrorCategory.AUTH_EXPIRED : ErrorCategory.AUTH_INVALID,
                    httpCode,
                    false,
                    true,
                    "Authentication failed (HTTP 401): " + summary,
                    expired ? "Refresh authentication or sign in again." : "Check your API key or re-authenticate.",
                    providerType
            );
        }
        if (httpCode == 403) {
            return new AiProviderError(
                    ErrorCategory.AUTH_INVALID,
                    httpCode,
                    false,
                    true,
                    "Access forbidden (HTTP 403): " + summary,
                    "Verify account permissions, billing status, or OAuth scopes.",
                    providerType
            );
        }
        if (httpCode == 404 || httpCode == 400) {
            if (lower.contains("model") && (lower.contains("not found")
                    || lower.contains("does not exist")
                    || lower.contains("unsupported")
                    || lower.contains("invalid_model")
                    || lower.contains("unknown model"))) {
                return new AiProviderError(
                        ErrorCategory.UNSUPPORTED_MODEL,
                        httpCode,
                        false,
                        false,
                        "Unsupported or unknown model: " + summary,
                        "Select a supported model in AI Providers.",
                        providerType
                );
            }
            return new AiProviderError(
                    httpCode == 404 ? ErrorCategory.UNAVAILABLE : ErrorCategory.CONFIGURATION,
                    httpCode,
                    false,
                    false,
                    "Request rejected (HTTP " + httpCode + "): " + summary,
                    "Check base URL, endpoint path, or model settings.",
                    providerType
            );
        }
        if (httpCode == 429) {
            return new AiProviderError(
                    ErrorCategory.RATE_LIMITED,
                    httpCode,
                    true,
                    false,
                    "Rate limit reached (HTTP 429): " + summary,
                    "Wait briefly or switch to an explicit fallback provider.",
                    providerType
            );
        }
        if (httpCode == 500 || httpCode == 502 || httpCode == 503 || httpCode == 504 || httpCode == 529) {
            return new AiProviderError(
                    ErrorCategory.UNAVAILABLE,
                    httpCode,
                    true,
                    false,
                    "Provider temporarily unavailable (HTTP " + httpCode + "): " + summary,
                    "Retry in a moment or confirm switching to a fallback provider.",
                    providerType
            );
        }
        return new AiProviderError(
                ErrorCategory.UNKNOWN,
                httpCode,
                false,
                false,
                "HTTP " + httpCode + ": " + summary,
                "Inspect diagnostics in AI Accounts.",
                providerType
        );
    }

    @NonNull
    public static AiProviderError classifyException(@Nullable ProviderType providerType,
                                                    @NonNull Throwable throwable,
                                                    boolean cancelledByUser,
                                                    boolean receivedPartialStream,
                                                    @Nullable List<String> secretsToRedact) {
        if (cancelledByUser) {
            return new AiProviderError(
                    ErrorCategory.CANCELLED,
                    0,
                    false,
                    false,
                    "Request cancelled by user",
                    "",
                    providerType
            );
        }
        String rawMsg = throwable.getMessage() != null ? throwable.getMessage() : throwable.getClass().getSimpleName();
        String safe = LogRedactor.redact(rawMsg, secretsToRedact);

        if (receivedPartialStream && throwable instanceof IOException) {
            return new AiProviderError(
                    ErrorCategory.STREAM_INTERRUPTED,
                    0,
                    true,
                    false,
                    "Streaming connection interrupted: " + safe,
                    "Retry generation or disable SSE streaming in provider settings.",
                    providerType
            );
        }
        if (throwable instanceof EOFException) {
            return new AiProviderError(
                    ErrorCategory.STREAM_INTERRUPTED,
                    0,
                    true,
                    false,
                    "Server closed stream unexpectedly: " + safe,
                    "Retry generation.",
                    providerType
            );
        }
        if (throwable instanceof SSLException) {
            return new AiProviderError(
                    ErrorCategory.NETWORK,
                    0,
                    false,
                    false,
                    "TLS/SSL verification failed: " + safe,
                    "Ensure endpoint uses a valid HTTPS certificate.",
                    providerType
            );
        }
        if (throwable instanceof UnknownHostException
                || throwable instanceof ConnectException
                || throwable instanceof SocketTimeoutException
                || throwable instanceof IOException) {
            return new AiProviderError(
                    ErrorCategory.NETWORK,
                    0,
                    true,
                    false,
                    "Network error: " + safe,
                    "Check internet connection and retry.",
                    providerType
            );
        }
        return new AiProviderError(
                ErrorCategory.UNKNOWN,
                0,
                false,
                false,
                safe,
                "",
                providerType
        );
    }

    @NonNull
    public static AiProviderError policyLimitation(@Nullable ProviderType providerType,
                                                   @NonNull String message,
                                                   @NonNull String suggestedAction) {
        return new AiProviderError(
                ErrorCategory.POLICY_LIMITATION,
                0,
                false,
                false,
                LogRedactor.redact(message),
                suggestedAction,
                providerType
        );
    }

    @NonNull
    public static AiProviderError unsupportedModel(@Nullable ProviderType providerType,
                                                   @NonNull String modelId,
                                                   @NonNull String reason) {
        return new AiProviderError(
                ErrorCategory.UNSUPPORTED_MODEL,
                0,
                false,
                false,
                "Model \"" + modelId + "\" is unsupported: " + reason,
                "Pick a supported model from the provider's model selector.",
                providerType
        );
    }

    @NonNull
    public static AiProviderError configurationError(@Nullable ProviderType providerType,
                                                     @NonNull String message) {
        return new AiProviderError(
                ErrorCategory.CONFIGURATION,
                0,
                false,
                false,
                LogRedactor.redact(message),
                "Review provider URL, credentials, or auth configuration.",
                providerType
        );
    }
}
