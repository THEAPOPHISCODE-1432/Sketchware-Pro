package pro.sketchware.ai.model;

/**
 * Represents a tool invocation requested by an assistant message.
 */
public final class ToolCallRequest {

    private final String id;
    private final String name;
    private final String argumentsJson;

    public ToolCallRequest(String id, String name, String argumentsJson) {
        this.id = id != null ? id : "";
        this.name = name != null ? name : "";
        this.argumentsJson = argumentsJson != null ? argumentsJson : "{}";
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getArgumentsJson() {
        return argumentsJson;
    }
}
