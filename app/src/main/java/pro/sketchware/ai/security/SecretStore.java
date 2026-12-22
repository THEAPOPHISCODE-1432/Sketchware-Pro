package pro.sketchware.ai.security;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Abstraction over secure credential storage so repositories remain unit-testable on the JVM.
 */
public interface SecretStore {

    void putSecret(@NonNull String key, @NonNull String value);

    @Nullable
    String getSecret(@NonNull String key);

    void removeSecret(@NonNull String key);

    void removeSecretsByPrefix(@NonNull String prefix);

    boolean containsSecret(@NonNull String key);
}
