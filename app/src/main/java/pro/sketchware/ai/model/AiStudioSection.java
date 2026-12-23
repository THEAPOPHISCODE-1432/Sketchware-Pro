package pro.sketchware.ai.model;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import java.util.ArrayList;
import java.util.List;

import pro.sketchware.R;

/**
 * Top-level navigation sections inside AI Studio & Agent Hub.
 * MCP Servers remain accessible only via Advanced Settings (excluded from primary top tabs).
 */
public enum AiStudioSection {
    AI_PROVIDERS("ai_providers", R.string.ai_studio_nav_providers, R.string.ai_studio_nav_providers_desc, R.drawable.ic_mtrl_key, 2, true),
    AGENTS("agents", R.string.ai_studio_nav_agents, R.string.ai_studio_nav_agents_desc, R.drawable.ic_mtrl_deployed_code, 2, true),
    AI_CHAT("ai_chat", R.string.ai_studio_nav_chat, R.string.ai_studio_nav_chat_desc, R.drawable.ic_mtrl_chat, 3, true),
    APP_BUILDER("app_builder", R.string.ai_studio_nav_builder, R.string.ai_studio_nav_builder_desc, R.drawable.ic_mtrl_android, 5, true),
    UI_DESIGNER("ui_designer", R.string.ai_studio_nav_ui, R.string.ai_studio_nav_ui_desc, R.drawable.ic_mtrl_design, 5, true),
    PROJECT_EDITOR("project_editor", R.string.ai_studio_nav_editor, R.string.ai_studio_nav_editor_desc, R.drawable.ic_mtrl_edit, 4, true),
    CODE_ASSISTANT("code_assistant", R.string.ai_studio_nav_code, R.string.ai_studio_nav_code_desc, R.drawable.ic_mtrl_code, 5, true),
    BUILD_MANAGER("build_manager", R.string.ai_studio_nav_build, R.string.ai_studio_nav_build_desc, R.drawable.ic_mtrl_run, 7, true),
    MCP_SERVERS("mcp_servers", R.string.ai_studio_nav_mcp, R.string.ai_studio_nav_mcp_desc, R.drawable.ic_mtrl_link, 6, false),
    SETTINGS("settings", R.string.ai_studio_nav_settings, R.string.ai_studio_nav_settings_desc, R.drawable.ic_mtrl_settings, 2, true);

    private final String key;
    @StringRes
    private final int titleRes;
    @StringRes
    private final int descriptionRes;
    @DrawableRes
    private final int iconRes;
    private final int targetPhase;
    private final boolean visibleInPrimaryTabs;

    AiStudioSection(String key, @StringRes int titleRes, @StringRes int descriptionRes,
                    @DrawableRes int iconRes, int targetPhase, boolean visibleInPrimaryTabs) {
        this.key = key;
        this.titleRes = titleRes;
        this.descriptionRes = descriptionRes;
        this.iconRes = iconRes;
        this.targetPhase = targetPhase;
        this.visibleInPrimaryTabs = visibleInPrimaryTabs;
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

    public boolean isVisibleInPrimaryTabs() {
        return visibleInPrimaryTabs;
    }

    public boolean isImplementedNow() {
        return true;
    }

    @NonNull
    public static List<AiStudioSection> visibleTabs() {
        List<AiStudioSection> tabs = new ArrayList<>();
        for (AiStudioSection section : values()) {
            if (section.visibleInPrimaryTabs) {
                tabs.add(section);
            }
        }
        return tabs;
    }

    public static AiStudioSection fromKey(String key) {
        if (key == null) return AI_CHAT;
        for (AiStudioSection section : values()) {
            if (section.key.equalsIgnoreCase(key) || section.name().equalsIgnoreCase(key)) {
                return section;
            }
        }
        return AI_CHAT;
    }
}
