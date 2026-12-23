package pro.sketchware.ai.providers;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;

import java.util.Collections;
import java.util.List;

import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.ProviderAuthMethod;
import pro.sketchware.ai.model.ProviderPreset;
import pro.sketchware.ai.model.ProviderType;

/**
 * UI & capabilities metadata describing a supported official AI provider family.
 */
public final class ProviderMetadata {

    private final ProviderType providerType;
    private final String title;
    private final String tagline;
    private final String complianceNote;
    private final String authSummary;
    private final List<ProviderAuthMethod> supportedAuthMethods;
    @DrawableRes
    private final int iconResId;

    public ProviderMetadata(@NonNull ProviderType providerType,
                            @NonNull String title,
                            @NonNull String tagline,
                            @NonNull String complianceNote,
                            @NonNull String authSummary,
                            @NonNull List<ProviderAuthMethod> supportedAuthMethods,
                            @DrawableRes int iconResId) {
        this.providerType = providerType;
        this.title = title;
        this.tagline = tagline;
        this.complianceNote = complianceNote;
        this.authSummary = authSummary;
        this.supportedAuthMethods = Collections.unmodifiableList(supportedAuthMethods);
        this.iconResId = iconResId;
    }

    public ProviderType getProviderType() {
        return providerType;
    }

    public String getTitle() {
        return title;
    }

    public String getTagline() {
        return tagline;
    }

    public String getComplianceNote() {
        return complianceNote;
    }

    public String getAuthSummary() {
        return authSummary;
    }

    public List<ProviderAuthMethod> getSupportedAuthMethods() {
        return supportedAuthMethods;
    }

    @DrawableRes
    public int getIconResId() {
        return iconResId;
    }

    public AiProviderConfig createDefaultConfig(@NonNull String customName) {
        ProviderPreset preset = providerType == ProviderType.CUSTOM_COMPATIBLE
                ? ProviderPreset.CUSTOM_URL
                : ProviderPreset.OPENAI_COMPATIBLE;
        return new AiProviderConfig.Builder()
                .name(customName.trim().isEmpty() ? providerType.getDisplayName() : customName.trim())
                .providerType(providerType)
                .preset(preset)
                .baseUrl(providerType.getDefaultBaseUrl())
                .chatCompletionsPath(providerType.getDefaultChatPath())
                .modelsPath(providerType.getDefaultModelsPath())
                .authType(providerType.getDefaultAuthType())
                .authHeaderName(providerType.getDefaultAuthHeaderName())
                .authMethod(providerType.getDefaultAuthMethod())
                .modelId(providerType.getDefaultModelId())
                .streamingEnabled(true)
                .build();
    }
}
