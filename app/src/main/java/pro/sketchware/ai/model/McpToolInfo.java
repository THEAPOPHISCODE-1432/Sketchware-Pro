package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

/**
 * Metadata for an MCP tool discovered via {@code tools/list}.
 */
public final class McpToolInfo {

    private final String serverId;
    private final String serverName;
    private final String name;
    private final String description;
    private final String inputSchemaJson;

    public McpToolInfo(@NonNull String serverId,
                       @NonNull String serverName,
                       @NonNull String name,
                       @NonNull String description,
                       @NonNull String inputSchemaJson) {
        this.serverId = serverId;
        this.serverName = serverName;
        this.name = name;
        this.description = description;
        this.inputSchemaJson = inputSchemaJson.trim().isEmpty()
                ? "{\"type\":\"object\",\"properties\":{}}" : inputSchemaJson;
    }

    @NonNull
    public String getServerId() {
        return serverId;
    }

    @NonNull
    public String getServerName() {
        return serverName;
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
    public String getInputSchemaJson() {
        return inputSchemaJson;
    }
}
