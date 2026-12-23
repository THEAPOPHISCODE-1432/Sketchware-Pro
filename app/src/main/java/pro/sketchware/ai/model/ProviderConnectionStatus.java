package pro.sketchware.ai.model;

/**
 * Runtime connection state of a configured AI account or provider entry.
 */
public enum ProviderConnectionStatus {
    ACTIVE("Active"),
    CONNECTED("Connected"),
    CONNECTING("Connecting"),
    EXPIRED("Token Expired"),
    AUTH_REQUIRED("Auth Required"),
    ERROR("Connection Error"),
    DISCONNECTED("Disconnected");

    private final String label;

    ProviderConnectionStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
