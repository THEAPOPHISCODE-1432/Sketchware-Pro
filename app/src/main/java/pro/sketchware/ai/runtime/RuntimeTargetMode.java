package pro.sketchware.ai.runtime;

import androidx.annotation.NonNull;

/**
 * Supported execution environments for running coding agents cleanly within Android & companion permissions.
 */
public enum RuntimeTargetMode {
    ANDROID_NATIVE_API("android_native", "Android In-App API",
            "Runs inside Sketchware Pro using connected official HTTP APIs & in-app project tools."),
    ANTIGEM_BRIDGE("antigem_bridge", "AntiGem Bridge (Localhost)",
            "Connects to local agy_ide_bridge server (http://127.0.0.1:1234 or user port) for CLI agents."),
    TERMUX_LOCAL("termux_local", "Termux Companion",
            "Uses Termux environment when companion bridge / CLI tools are explicitly installed and permitted."),
    REMOTE_SERVER("remote_server", "Authorized Remote Server",
            "Connects over HTTPS/SSH tunnel to a user-configured remote agent daemon.");

    private final String key;
    private final String displayName;
    private final String description;

    RuntimeTargetMode(String key, String displayName, String description) {
        this.key = key;
        this.displayName = displayName;
        this.description = description;
    }

    @NonNull
    public String getKey() {
        return key;
    }

    @NonNull
    public String getDisplayName() {
        return displayName;
    }

    @NonNull
    public String getDescription() {
        return description;
    }

    @NonNull
    public static RuntimeTargetMode fromKey(String key) {
        if (key != null) {
            for (RuntimeTargetMode m : values()) {
                if (m.key.equalsIgnoreCase(key) || m.name().equalsIgnoreCase(key)) {
                    return m;
                }
            }
        }
        return ANDROID_NATIVE_API;
    }
}
