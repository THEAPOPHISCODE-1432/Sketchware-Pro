package pro.sketchware.ai.agents;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;

import pro.sketchware.R;
import pro.sketchware.ai.model.ProviderType;

/**
 * First-class coding agents managed by the Sketchware Pro Agent Hub (Module 2).
 */
public enum AgentKind {
    ANTIGRAVITY(
            "antigravity",
            "Antigravity",
            "Google's coding agent integration through supported interfaces.",
            ProviderType.GOOGLE_ANTIGRAVITY,
            R.drawable.ic_ai_logo_antigravity,
            "agy",
            true
    ),
    CLAUDE_CODE(
            "claude_code",
            "Claude Code",
            "Anthropic's Claude Code CLI integration where supported.",
            ProviderType.ANTHROPIC_CLAUDE,
            R.drawable.ic_ai_logo_claude,
            "claude",
            true
    ),
    OPENCODE(
            "opencode",
            "OpenCode",
            "Open-source coding agent with compatible providers and custom endpoints.",
            ProviderType.CUSTOM_COMPATIBLE,
            R.drawable.ic_ai_logo_opencode,
            "opencode",
            true
    ),
    CODEX(
            "codex",
            "OpenAI Codex",
            "OpenAI Codex integration through officially supported authentication or API methods.",
            ProviderType.OPENAI,
            R.drawable.ic_ai_logo_openai,
            "codex",
            true
    ),
    DEEPSEEK_HARNESS(
            "deepseek_harness",
            "DeepSeek Harness",
            "DeepSeek-powered coding agent with supported API integration.",
            ProviderType.CUSTOM_COMPATIBLE,
            R.drawable.ic_ai_logo_deepseek,
            "dsh",
            true
    ),
    ON_DEVICE_AI(
            "on_device_ai",
            "On-Device AI",
            "Local AI model execution with compatible local inference engines.",
            ProviderType.CUSTOM_COMPATIBLE,
            R.drawable.ic_ai_logo_ondevice,
            "",
            false
    );

    private final String id;
    private final String displayName;
    private final String description;
    private final ProviderType primaryProviderType;
    @DrawableRes
    private final int iconResId;
    private final String bridgeSlug;
    private final boolean supportsCloudApi;

    AgentKind(String id, String displayName, String description,
              ProviderType primaryProviderType, @DrawableRes int iconResId,
              String bridgeSlug, boolean supportsCloudApi) {
        this.id = id;
        this.displayName = displayName;
        this.description = description;
        this.primaryProviderType = primaryProviderType;
        this.iconResId = iconResId;
        this.bridgeSlug = bridgeSlug;
        this.supportsCloudApi = supportsCloudApi;
    }

    @NonNull
    public String getId() {
        return id;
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
    public ProviderType getPrimaryProviderType() {
        return primaryProviderType;
    }

    @DrawableRes
    public int getIconResId() {
        return iconResId;
    }

    @NonNull
    public String getBridgeSlug() {
        return bridgeSlug;
    }

    public boolean supportsCloudApi() {
        return supportsCloudApi;
    }

    @NonNull
    public static AgentKind fromId(String id) {
        if (id != null) {
            for (AgentKind k : values()) {
                if (k.id.equalsIgnoreCase(id) || k.name().equalsIgnoreCase(id)) {
                    return k;
                }
            }
        }
        return ANTIGRAVITY;
    }
}
