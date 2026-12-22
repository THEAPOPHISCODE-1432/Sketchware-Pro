package pro.sketchware.ai.model;

import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;

import pro.sketchware.R;

/**
 * Top-level navigation sections inside AI Studio.
 */
public enum AiStudioSection {
    AI_CHAT("ai_chat", R.string.ai_studio_nav_chat, R.string.ai_studio_nav_chat_desc, R.drawable.ic_mtrl_chat, 3),
    APP_BUILDER("app_builder", R.string.ai_studio_nav_builder, R.string.ai_studio_nav_builder_desc, R.drawable.ic_mtrl_android, 5),
    UI_DESIGNER("ui_designer", R.string.ai_studio_nav_ui, R.string.ai_studio_nav_ui_desc, R.drawable.ic_mtrl_design, 5),
    PROJECT_EDITOR("project_editor", R.string.ai_studio_nav_editor, R.string.ai_studio_nav_editor_desc, R.drawable.ic_mtrl_edit, 4),
    CODE_ASSISTANT("code_assistant", R.string.ai_studio_nav_code, R.string.ai_studio_nav_code_desc, R.drawable.ic_mtrl_code, 5),
    BUILD_MANAGER("build_manager", R.string.ai_studio_nav_build, R.string.ai_studio_nav_build_desc, R.drawable.ic_mtrl_run, 7),
    MCP_SERVERS("mcp_servers", R.string.ai_studio_nav_mcp, R.string.ai_studio_nav_mcp_desc, R.drawable.ic_mtrl_link, 6),
    AI_PROVIDERS("ai_providers", R.string.ai_studio_nav_providers, R.string.ai_studio_nav_providers_desc, R.drawable.ic_mtrl_key, 2),
    SETTINGS("settings", R.string.ai_studio_nav_settings, R.string.ai_studio_nav_settings_desc, R.drawable.ic_mtrl_settings, 2);

    private final String key;
    @StringRes
    private final int titleRes;
    @StringRes
    private final int descriptionRes;
    @DrawableRes
    private final int iconRes;
    private final int targetPhase;

    AiStudioSection(String key, @StringRes int titleRes, @StringRes int descriptionRes,
                    @DrawableRes int iconRes, int targetPhase) {
        this.key = key;
        this.titleRes = titleRes;
        this.descriptionRes = descriptionRes;
        this.iconRes = iconRes;
        this.targetPhase = targetPhase;
    }

    public String getKey() {
        return key;
    }

    @StringRes
    public int getTitleRes() {
        return titleRes;
    }

    @StringRes
    public int getDescriptionRes() {
        return descriptionRes;
    }

    @DrawableRes
    public int getIconRes() {
        return iconRes;
    }

    public int getTargetPhase() {
        return targetPhase;
    }

    public boolean isImplementedNow() {
        return targetPhase <= 2;
    }

    public static AiStudioSection fromKey(String key) {
        if (key == null) return AI_PROVIDERS;
        for (AiStudioSection section : values()) {
            if (section.key.equals(key)) {
                return section;
            }
        }
        return AI_PROVIDERS;
    }
}
