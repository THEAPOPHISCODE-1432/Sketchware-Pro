package pro.sketchware.ai.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Non-secret configuration for a Model Context Protocol (MCP) server.
 * Bearer tokens, API keys, and custom auth headers are persisted strictly in {@link pro.sketchware.ai.security.SecretStore}.
 */
public final class McpServerConfig {

    public static final int DEFAULT_TIMEOUT_SECONDS = 30;

    private final String id;
    private final String name;
    private final String serverUrl;
    private final McpTransportType transportType;
    private final AuthType authType;
    private final String authHeaderName;
    private final List<String> customHeaderNames;
    private final int timeoutSeconds;
    private final boolean allowLocalCleartext;
    private final boolean enabled;
    private final long updatedAtMs;

    private McpServerConfig(Builder builder) {
        this.id = builder.id;
        this.name = builder.name;
        this.serverUrl = builder.serverUrl;
        this.transportType = builder.transportType;
        this.authType = builder.authType;
        this.authHeaderName = builder.authHeaderName;
        this.customHeaderNames = Collections.unmodifiableList(new ArrayList<>(builder.customHeaderNames));
        this.timeoutSeconds = builder.timeoutSeconds;
        this.allowLocalCleartext = builder.allowLocalCleartext;
        this.enabled = builder.enabled;
        this.updatedAtMs = builder.updatedAtMs;
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getServerUrl() {
        return serverUrl;
    }

    public McpTransportType getTransportType() {
        return transportType;
    }

    public AuthType getAuthType() {
        return authType;
    }

    public String getAuthHeaderName() {
        return authHeaderName;
    }

    public List<String> getCustomHeaderNames() {
        return customHeaderNames;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public boolean isAllowLocalCleartext() {
        return allowLocalCleartext;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public long getUpdatedAtMs() {
        return updatedAtMs;
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static final class Builder {
        private String id = UUID.randomUUID().toString();
        private String name = "";
        private String serverUrl = "";
        private McpTransportType transportType = McpTransportType.STREAMABLE_HTTP;
        private AuthType authType = AuthType.NONE;
        private String authHeaderName = "";
        private List<String> customHeaderNames = new ArrayList<>();
        private int timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;
        private boolean allowLocalCleartext = false;
        private boolean enabled = true;
        private long updatedAtMs = System.currentTimeMillis();

        public Builder() {
        }

        private Builder(McpServerConfig src) {
            this.id = src.id;
            this.name = src.name;
            this.serverUrl = src.serverUrl;
            this.transportType = src.transportType;
            this.authType = src.authType;
            this.authHeaderName = src.authHeaderName;
            this.customHeaderNames = new ArrayList<>(src.customHeaderNames);
            this.timeoutSeconds = src.timeoutSeconds;
            this.allowLocalCleartext = src.allowLocalCleartext;
            this.enabled = src.enabled;
            this.updatedAtMs = src.updatedAtMs;
        }

        public Builder id(String id) {
            this.id = id != null && !id.trim().isEmpty() ? id : UUID.randomUUID().toString();
            return this;
        }

        public Builder name(String name) {
            this.name = name != null ? name.trim() : "";
            return this;
        }

        public Builder serverUrl(String serverUrl) {
            this.serverUrl = serverUrl != null ? serverUrl.trim() : "";
            return this;
        }

        public Builder transportType(McpTransportType transportType) {
            this.transportType = transportType != null ? transportType : McpTransportType.STREAMABLE_HTTP;
            return this;
        }

        public Builder authType(AuthType authType) {
            this.authType = authType != null ? authType : AuthType.NONE;
            return this;
        }

        public Builder authHeaderName(String authHeaderName) {
            this.authHeaderName = authHeaderName != null ? authHeaderName.trim() : "";
            return this;
        }

        public Builder customHeaderNames(List<String> customHeaderNames) {
            this.customHeaderNames = customHeaderNames != null ? new ArrayList<>(customHeaderNames) : new ArrayList<>();
            return this;
        }

        public Builder timeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
            return this;
        }

        public Builder allowLocalCleartext(boolean allowLocalCleartext) {
            this.allowLocalCleartext = allowLocalCleartext;
            return this;
        }

        public Builder enabled(boolean enabled) {
            this.enabled = enabled;
            return this;
        }

        public Builder updatedAtMs(long updatedAtMs) {
            this.updatedAtMs = updatedAtMs;
            return this;
        }

        public McpServerConfig build() {
            if (id == null || id.trim().isEmpty()) {
                id = UUID.randomUUID().toString();
            }
            if (authHeaderName.isEmpty() && authType != AuthType.NONE) {
                authHeaderName = authType.getDefaultHeaderName();
            }
            return new McpServerConfig(this);
        }
    }
}
