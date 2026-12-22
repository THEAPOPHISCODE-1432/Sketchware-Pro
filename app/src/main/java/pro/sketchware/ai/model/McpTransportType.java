package pro.sketchware.ai.model;

/**
 * Supported MCP transport protocols.
 */
public enum McpTransportType {
    STREAMABLE_HTTP("Streamable HTTP", true),
    STDIO("Stdio (Unavailable in Android APK Sandbox)", false);

    private final String displayName;
    private final boolean supportedOnAndroid;

    McpTransportType(String displayName, boolean supportedOnAndroid) {
        this.displayName = displayName;
        this.supportedOnAndroid = supportedOnAndroid;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean isSupportedOnAndroid() {
        return supportedOnAndroid;
    }
}
