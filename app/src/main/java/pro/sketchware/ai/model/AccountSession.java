package pro.sketchware.ai.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Non-secret authenticated account session state stored in config metadata.
 * Sensitive access/refresh tokens live exclusively in {@link pro.sketchware.ai.security.SecureCredentialStore}.
 */
public final class AccountSession {

    private final String providerId;
    private final String accountIdentifier;
    private final String accountDisplayName;
    private final ProviderAuthMethod authMethod;
    private final ProviderConnectionStatus status;
    private final String statusMessage;
    private final long tokenExpiresAtMs;
    private final long lastVerifiedAtMs;
    private final boolean hasRefreshToken;
    private final String scopes;
    private final String planLabel;
    private final String quotaSummary;
    private final String agentVersion;

    private AccountSession(Builder builder) {
        this.providerId = builder.providerId;
        this.accountIdentifier = builder.accountIdentifier;
        this.accountDisplayName = builder.accountDisplayName;
        this.authMethod = builder.authMethod;
        this.status = builder.status;
        this.statusMessage = builder.statusMessage;
        this.tokenExpiresAtMs = builder.tokenExpiresAtMs;
        this.lastVerifiedAtMs = builder.lastVerifiedAtMs;
        this.hasRefreshToken = builder.hasRefreshToken;
        this.scopes = builder.scopes;
        this.planLabel = builder.planLabel;
        this.quotaSummary = builder.quotaSummary;
        this.agentVersion = builder.agentVersion;
    }

    public String getProviderId() {
        return providerId;
    }

    @NonNull
    public String getAccountIdentifier() {
        return accountIdentifier != null ? accountIdentifier : "";
    }

    @NonNull
    public String getAccountDisplayName() {
        return accountDisplayName != null ? accountDisplayName : "";
    }

    public ProviderAuthMethod getAuthMethod() {
        return authMethod != null ? authMethod : ProviderAuthMethod.API_KEY;
    }

    public ProviderConnectionStatus getStatus() {
        return status != null ? status : ProviderConnectionStatus.DISCONNECTED;
    }

    @NonNull
    public String getStatusMessage() {
        return statusMessage != null ? statusMessage : "";
    }

    public long getTokenExpiresAtMs() {
        return tokenExpiresAtMs;
    }

    public long getLastVerifiedAtMs() {
        return lastVerifiedAtMs;
    }

    public boolean isHasRefreshToken() {
        return hasRefreshToken;
    }

    @NonNull
    public String getScopes() {
        return scopes != null ? scopes : "";
    }

    @NonNull
    public String getPlanLabel() {
        return planLabel != null ? planLabel : "";
    }

    @NonNull
    public String getQuotaSummary() {
        return quotaSummary != null ? quotaSummary : "";
    }

    @NonNull
    public String getAgentVersion() {
        return agentVersion != null ? agentVersion : "";
    }

    public boolean isTokenExpired(long nowMs, long safetyWindowMs) {
        if (tokenExpiresAtMs <= 0L) {
            return false;
        }
        return nowMs + Math.max(0L, safetyWindowMs) >= tokenExpiresAtMs;
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static final class Builder {
        private String providerId = "";
        private String accountIdentifier = "";
        private String accountDisplayName = "";
        private ProviderAuthMethod authMethod = ProviderAuthMethod.API_KEY;
        private ProviderConnectionStatus status = ProviderConnectionStatus.DISCONNECTED;
        private String statusMessage = "";
        private long tokenExpiresAtMs = 0L;
        private long lastVerifiedAtMs = 0L;
        private boolean hasRefreshToken = false;
        private String scopes = "";
        private String planLabel = "";
        private String quotaSummary = "";
        private String agentVersion = "";

        public Builder() {
        }

        private Builder(AccountSession source) {
            this.providerId = source.providerId;
            this.accountIdentifier = source.accountIdentifier;
            this.accountDisplayName = source.accountDisplayName;
            this.authMethod = source.authMethod;
            this.status = source.status;
            this.statusMessage = source.statusMessage;
            this.tokenExpiresAtMs = source.tokenExpiresAtMs;
            this.lastVerifiedAtMs = source.lastVerifiedAtMs;
            this.hasRefreshToken = source.hasRefreshToken;
            this.scopes = source.scopes;
            this.planLabel = source.planLabel;
            this.quotaSummary = source.quotaSummary;
            this.agentVersion = source.agentVersion;
        }

        public Builder providerId(String providerId) {
            this.providerId = providerId != null ? providerId : "";
            return this;
        }

        public Builder accountIdentifier(@Nullable String accountIdentifier) {
            this.accountIdentifier = accountIdentifier != null ? accountIdentifier.trim() : "";
            return this;
        }

        public Builder accountDisplayName(@Nullable String accountDisplayName) {
            this.accountDisplayName = accountDisplayName != null ? accountDisplayName.trim() : "";
            return this;
        }

        public Builder authMethod(@Nullable ProviderAuthMethod authMethod) {
            this.authMethod = authMethod != null ? authMethod : ProviderAuthMethod.API_KEY;
            return this;
        }

        public Builder status(@Nullable ProviderConnectionStatus status) {
            this.status = status != null ? status : ProviderConnectionStatus.DISCONNECTED;
            return this;
        }

        public Builder statusMessage(@Nullable String statusMessage) {
            this.statusMessage = statusMessage != null ? statusMessage.trim() : "";
            return this;
        }

        public Builder tokenExpiresAtMs(long tokenExpiresAtMs) {
            this.tokenExpiresAtMs = tokenExpiresAtMs;
            return this;
        }

        public Builder lastVerifiedAtMs(long lastVerifiedAtMs) {
            this.lastVerifiedAtMs = lastVerifiedAtMs;
            return this;
        }

        public Builder hasRefreshToken(boolean hasRefreshToken) {
            this.hasRefreshToken = hasRefreshToken;
            return this;
        }

        public Builder scopes(@Nullable String scopes) {
            this.scopes = scopes != null ? scopes.trim() : "";
            return this;
        }

        public Builder planLabel(@Nullable String planLabel) {
            this.planLabel = planLabel != null ? planLabel.trim() : "";
            return this;
        }

        public Builder quotaSummary(@Nullable String quotaSummary) {
            this.quotaSummary = quotaSummary != null ? quotaSummary.trim() : "";
            return this;
        }

        public Builder agentVersion(@Nullable String agentVersion) {
            this.agentVersion = agentVersion != null ? agentVersion.trim() : "";
            return this;
        }

        public AccountSession build() {
            return new AccountSession(this);
        }
    }
}
