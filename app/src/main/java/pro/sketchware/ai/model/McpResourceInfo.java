package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

/**
 * Metadata for an MCP resource discovered via {@code resources/list}.
 */
public final class McpResourceInfo {

    private final String serverId;
    private final String uri;
    private final String name;
    private final String description;
    private final String mimeType;

    public McpResourceInfo(@NonNull String serverId,
                           @NonNull String uri,
                           @NonNull String name,
                           @NonNull String description,
                           @NonNull String mimeType) {
        this.serverId = serverId;
        this.uri = uri;
        this.name = name;
        this.description = description;
        this.mimeType = mimeType;
    }

    @NonNull
    public String getServerId() {
        return serverId;
    }

    @NonNull
    public String getUri() {
        return uri;
    }

    @NonNull
    public String getName() {
        return name;
    }

    @NonNull
    public String getDescription() {
        return description;
    }

    @NonNull
    public String getMimeType() {
        return mimeType;
    }
}
