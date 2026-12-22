package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Metadata for an MCP prompt template discovered via {@code prompts/list}.
 */
public final class McpPromptInfo {

    private final String serverId;
    private final String name;
    private final String description;
    private final List<String> argumentNames;

    public McpPromptInfo(@NonNull String serverId,
                         @NonNull String name,
                         @NonNull String description,
                         @NonNull List<String> argumentNames) {
        this.serverId = serverId;
        this.name = name;
        this.description = description;
        this.argumentNames = Collections.unmodifiableList(new ArrayList<>(argumentNames));
    }

    @NonNull
    public String getServerId() {
        return serverId;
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
    public List<String> getArgumentNames() {
        return argumentNames;
    }
}
