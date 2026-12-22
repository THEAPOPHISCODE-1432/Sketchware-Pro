package pro.sketchware.ai.network;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import okhttp3.Request;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.security.LogRedactor;

/**
 * Shared HTTP header builder and secret-list collector for AI provider requests.
 */
public final class AiHttpHeaders {

    private AiHttpHeaders() {
    }

    public static Request.Builder apply(@NonNull Request.Builder builder,
                                        @NonNull AiProviderConfig config,
                                        @Nullable String apiKey,
                                        @Nullable Map<String, String> customHeaders) {
        return apply(builder, config.getAuthType(), config.getAuthHeaderName(), apiKey, customHeaders);
    }

    public static Request.Builder apply(@NonNull Request.Builder builder,
                                        @NonNull AuthType authType,
                                        @NonNull String authHeaderName,
                                        @Nullable String apiKey,
                                        @Nullable Map<String, String> customHeaders) {
        if (authType != AuthType.NONE && apiKey != null && !apiKey.trim().isEmpty()) {
            String headerName = authHeaderName.trim().isEmpty()
                    ? authType.getDefaultHeaderName()
                    : authHeaderName.trim();
            String value = authType.getValuePrefix() + apiKey.trim();
            builder.header(headerName, value);
        }
        if (customHeaders != null) {
            for (Map.Entry<String, String> entry : customHeaders.entrySet()) {
                builder.header(entry.getKey(), entry.getValue());
            }
        }
        return builder;
    }

    public static List<String> collectSecrets(@Nullable String apiKey,
                                              @Nullable Map<String, String> customHeaders) {
        List<String> secrets = new ArrayList<>();
        if (apiKey != null && !apiKey.isEmpty()) {
            secrets.add(apiKey);
        }
        if (customHeaders != null) {
            secrets.addAll(customHeaders.values());
        }
        return secrets;
    }

    public static String extractErrorSummary(String body, List<String> secretsToRedact) {
        if (body == null || body.trim().isEmpty()) {
            return "Empty response";
        }
        try {
            JsonElement parsed = JsonParser.parseString(body);
            if (parsed.isJsonObject()) {
                JsonObject obj = parsed.getAsJsonObject();
                if (obj.has("error")) {
                    JsonElement err = obj.get("error");
                    if (err.isJsonObject() && err.getAsJsonObject().has("message")) {
                        return LogRedactor.redact(err.getAsJsonObject().get("message").getAsString(), secretsToRedact);
                    }
                    if (err.isJsonPrimitive()) {
                        return LogRedactor.redact(err.getAsString(), secretsToRedact);
                    }
                }
                if (obj.has("message") && obj.get("message").isJsonPrimitive()) {
                    return LogRedactor.redact(obj.get("message").getAsString(), secretsToRedact);
                }
            }
        } catch (RuntimeException ignored) {
        }
        String singleLine = body.replace('\n', ' ').replace('\r', ' ').trim();
        if (singleLine.length() > 180) {
            singleLine = singleLine.substring(0, 180) + "...";
        }
        return LogRedactor.redact(singleLine, secretsToRedact);
    }
}
