package pro.sketchware.ai.mcp;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.McpServerConfig;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.security.EndpointValidator;
import pro.sketchware.ai.security.KeystoreSecretStore;
import pro.sketchware.ai.security.LogRedactor;
import pro.sketchware.ai.security.SecretStore;

/**
 * Persists MCP server configurations while isolating tokens and custom auth header secrets
 * inside {@link SecretStore} (Android Keystore).
 */
public final class McpServerRepository {

    private static final String KEY_MCP_SERVERS_JSON = "mcp_servers_json";
    private static final String MCP_KEY_PREFIX = "mcp_api_key:";
    private static final String MCP_HEADER_PREFIX = "mcp_header:";
    private static final Type SERVERS_LIST_TYPE = new TypeToken<List<McpServerConfig>>() {
    }.getType();

    private final AiProviderRepository.ConfigStorage configStorage;
    private final SecretStore secretStore;
    private final Gson gson = new Gson();
    private final Object lock = new Object();

    public McpServerRepository(@NonNull Context context) {
        this(new AiProviderRepository.SharedPrefsConfigStorage(context), new KeystoreSecretStore(context));
    }

    public McpServerRepository(@NonNull AiProviderRepository.ConfigStorage configStorage,
                               @NonNull SecretStore secretStore) {
        this.configStorage = configStorage;
        this.secretStore = secretStore;
    }

    @NonNull
    public List<McpServerConfig> listServers() {
        synchronized (lock) {
            String raw = configStorage.readString(KEY_MCP_SERVERS_JSON);
            if (raw == null || raw.trim().isEmpty()) {
                return Collections.emptyList();
            }
            try {
                List<McpServerConfig> parsed = gson.fromJson(raw, SERVERS_LIST_TYPE);
                return parsed != null ? new ArrayList<>(parsed) : Collections.emptyList();
            } catch (RuntimeException e) {
                return Collections.emptyList();
            }
        }
    }

    @Nullable
    public McpServerConfig getServer(@Nullable String serverId) {
        if (serverId == null || serverId.trim().isEmpty()) {
            return null;
        }
        for (McpServerConfig server : listServers()) {
            if (serverId.equals(server.getId())) {
                return server;
            }
        }
        return null;
    }

    @NonNull
    public McpServerConfig saveServer(@NonNull McpServerConfig input,
                                      @Nullable String newApiKey,
                                      boolean clearExistingApiKey,
                                      @Nullable Map<String, String> customHeaders) {
        validateServer(input, customHeaders);
        List<String> headerNames = customHeaders == null
                ? new ArrayList<>(input.getCustomHeaderNames())
                : new ArrayList<>(customHeaders.keySet());
        String sanitizedUrl = EndpointValidator.validateBaseUrl(input.getServerUrl(), input.isAllowLocalCleartext());

        McpServerConfig sanitized = input.toBuilder()
                .serverUrl(sanitizedUrl)
                .customHeaderNames(headerNames)
                .updatedAtMs(System.currentTimeMillis())
                .build();

        synchronized (lock) {
            List<McpServerConfig> current = new ArrayList<>(listServers());
            int existingIdx = -1;
            for (int i = 0; i < current.size(); i++) {
                if (sanitized.getId().equals(current.get(i).getId())) {
                    existingIdx = i;
                    break;
                }
            }

            if (clearExistingApiKey) {
                secretStore.removeSecret(apiKeyKey(sanitized.getId()));
            } else if (newApiKey != null && !newApiKey.trim().isEmpty()) {
                secretStore.putSecret(apiKeyKey(sanitized.getId()), newApiKey.trim());
            }

            if (customHeaders != null) {
                secretStore.removeSecretsByPrefix(headerPrefix(sanitized.getId()));
                for (Map.Entry<String, String> entry : customHeaders.entrySet()) {
                    secretStore.putSecret(headerKey(sanitized.getId(), entry.getKey()), entry.getValue());
                }
            }

            if (existingIdx >= 0) {
                current.set(existingIdx, sanitized);
            } else {
                current.add(sanitized);
            }
            configStorage.writeString(KEY_MCP_SERVERS_JSON, gson.toJson(current));
            return sanitized;
        }
    }

    public void deleteServer(@NonNull String serverId) {
        synchronized (lock) {
            List<McpServerConfig> updated = new ArrayList<>();
            for (McpServerConfig server : listServers()) {
                if (!serverId.equals(server.getId())) {
                    updated.add(server);
                }
            }
            configStorage.writeString(KEY_MCP_SERVERS_JSON, gson.toJson(updated));
            secretStore.removeSecret(apiKeyKey(serverId));
            secretStore.removeSecretsByPrefix(headerPrefix(serverId));
        }
    }

    @Nullable
    public String getApiKey(@NonNull String serverId) {
        return secretStore.getSecret(apiKeyKey(serverId));
    }

    public boolean hasApiKey(@NonNull String serverId) {
        return secretStore.containsSecret(apiKeyKey(serverId));
    }

    @NonNull
    public String getMaskedApiKey(@NonNull String serverId) {
        String key = getApiKey(serverId);
        return key == null ? "" : LogRedactor.maskSecret(key);
    }

    @NonNull
    public Map<String, String> getCustomHeaders(@NonNull McpServerConfig config) {
        Map<String, String> headers = new LinkedHashMap<>();
        for (String name : config.getCustomHeaderNames()) {
            String value = secretStore.getSecret(headerKey(config.getId(), name));
            if (value != null) {
                headers.put(name, value);
            }
        }
        return headers;
    }

    public static void validateServer(@NonNull McpServerConfig config,
                                      @Nullable Map<String, String> customHeaders) {
        if (config.getName().isEmpty()) {
            throw new IllegalArgumentException("MCP server name is required");
        }
        if (!config.getTransportType().isSupportedOnAndroid()) {
            throw new IllegalArgumentException(
                    "Stdio MCP subprocesses are not supported in Android APK sandbox; select Streamable HTTP.");
        }
        EndpointValidator.validateBaseUrl(config.getServerUrl(), config.isAllowLocalCleartext());
        if (config.getAuthType() != AuthType.NONE) {
            EndpointValidator.validateHeaderName(config.getAuthHeaderName());
        }
        if (config.getTimeoutSeconds() < 5 || config.getTimeoutSeconds() > 300) {
            throw new IllegalArgumentException("Timeout must be between 5 and 300 seconds");
        }
        EndpointValidator.validateHeaders(customHeaders);
    }

    private static String apiKeyKey(String serverId) {
        return MCP_KEY_PREFIX + serverId;
    }

    private static String headerPrefix(String serverId) {
        return MCP_HEADER_PREFIX + serverId + ":";
    }

    private static String headerKey(String serverId, String headerName) {
        return headerPrefix(serverId) + headerName;
    }
}
