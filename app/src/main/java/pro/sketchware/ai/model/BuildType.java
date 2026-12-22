package pro.sketchware.ai.model;

/**
 * Supported Sketchware Pro build artifact types.
 */
public enum BuildType {
    DEBUG_APK("Debug APK"),
    RELEASE_APK("Release APK"),
    APP_BUNDLE("Android App Bundle (.aab)");

    private final String displayName;

    BuildType(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
