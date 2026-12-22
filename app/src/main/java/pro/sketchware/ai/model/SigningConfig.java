package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

/**
 * Non-secret APK/AAB release signing metadata.
 * Store and key passwords are stored exclusively in {@link pro.sketchware.ai.security.SecretStore}.
 */
public final class SigningConfig {

    public static final String DEFAULT_ALGORITHM = "SHA256withRSA";

    private final String keystorePath;
    private final String aliasName;
    private final String signatureAlgorithm;
    private final boolean useTestkeyFallback;

    private SigningConfig(Builder builder) {
        this.keystorePath = builder.keystorePath;
        this.aliasName = builder.aliasName;
        this.signatureAlgorithm = builder.signatureAlgorithm;
        this.useTestkeyFallback = builder.useTestkeyFallback;
    }

    @NonNull
    public String getKeystorePath() {
        return keystorePath;
    }

    @NonNull
    public String getAliasName() {
        return aliasName;
    }

    @NonNull
    public String getSignatureAlgorithm() {
        return signatureAlgorithm;
    }

    public boolean isUseTestkeyFallback() {
        return useTestkeyFallback;
    }

    public boolean hasCustomKeystoreConfigured() {
        return !keystorePath.isEmpty() && !aliasName.isEmpty();
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static SigningConfig defaults(@NonNull String defaultKeystorePath) {
        return new Builder()
                .keystorePath(defaultKeystorePath)
                .useTestkeyFallback(true)
                .build();
    }

    public static final class Builder {
        private String keystorePath = "";
        private String aliasName = "";
        private String signatureAlgorithm = DEFAULT_ALGORITHM;
        private boolean useTestkeyFallback = true;

        public Builder() {
        }

        private Builder(SigningConfig src) {
            this.keystorePath = src.keystorePath;
            this.aliasName = src.aliasName;
            this.signatureAlgorithm = src.signatureAlgorithm;
            this.useTestkeyFallback = src.useTestkeyFallback;
        }

        public Builder keystorePath(String keystorePath) {
            this.keystorePath = keystorePath != null ? keystorePath.trim() : "";
            return this;
        }

        public Builder aliasName(String aliasName) {
            this.aliasName = aliasName != null ? aliasName.trim() : "";
            return this;
        }

        public Builder signatureAlgorithm(String signatureAlgorithm) {
            this.signatureAlgorithm = signatureAlgorithm != null && !signatureAlgorithm.trim().isEmpty()
                    ? signatureAlgorithm.trim()
                    : DEFAULT_ALGORITHM;
            return this;
        }

        public Builder useTestkeyFallback(boolean useTestkeyFallback) {
            this.useTestkeyFallback = useTestkeyFallback;
            return this;
        }

        public SigningConfig build() {
            return new SigningConfig(this);
        }
    }
}
