package pro.sketchware.ai.model;

/**
 * Supported AI generation and editing modes in Sketchware Pro AI Studio.
 */
public enum AiGenerationMode {
    GENERAL_CHAT("General Chat", "Answer Android/Sketchware questions and assist interactively."),
    CREATE_APP("Create App From Prompt", "Design and generate a complete multi-screen Android app structure."),
    CREATE_UI("Create UI From Prompt", "Create a modern Material 3 XML layout and supporting resources."),
    EDIT_APP("Edit Existing App", "Analyze the current project and propose safe, minimal file edits."),
    ADD_FEATURE("Add Custom Feature", "Integrate a new Android feature with required manifest, resources, and code."),
    FIX_ERRORS("Fix Build Errors", "Diagnose compiler/resource/runtime errors and propose verified patches."),
    EXPLAIN_CODE("Explain Source Code", "Explain architecture, control flow, APIs, and edge cases clearly."),
    GENERATE_JAVA("Generate Java Code", "Generate clean Java 17 Android classes following Sketchware conventions."),
    GENERATE_XML("Generate XML Layout", "Generate valid Android XML layouts, drawables, colors, or styles."),
    GENERATE_DATABASE("Generate Database", "Generate Room/SQLite/Firebase/SharedPreferences persistence layers."),
    GENERATE_API("Generate API Integration", "Generate OkHttp/Gson networking clients, models, and error handling."),
    REDESIGN_UI("Redesign Existing UI", "Upgrade existing XML screens with Material 3 styling and responsiveness."),
    OPTIMIZE_PROJECT("Optimize Existing Project", "Identify performance, memory, security, and maintainability improvements.");

    private final String displayName;
    private final String promptDirective;

    AiGenerationMode(String displayName, String promptDirective) {
        this.displayName = displayName;
        this.promptDirective = promptDirective;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getPromptDirective() {
        return promptDirective;
    }
}
