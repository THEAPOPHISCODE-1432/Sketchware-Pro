package pro.sketchware.ai.model;

/**
 * Describes an OpenAI-compatible JSON Schema tool available to the AI agent.
 */
public final class AiToolDefinition {

    private final String name;
    private final String description;
    private final String parametersJsonSchema;

    public AiToolDefinition(String name, String description, String parametersJsonSchema) {
        this.name = name != null ? name.trim() : "";
        this.description = description != null ? description.trim() : "";
        this.parametersJsonSchema = parametersJsonSchema != null && !parametersJsonSchema.trim().isEmpty()
                ? parametersJsonSchema.trim()
                : "{\"type\":\"object\",\"properties\":{}}";
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public String getParametersJsonSchema() {
        return parametersJsonSchema;
    }
}
