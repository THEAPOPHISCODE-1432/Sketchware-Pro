package pro.sketchware.ai.generator;

import androidx.annotation.NonNull;

import java.util.Arrays;
import java.util.List;

import pro.sketchware.ai.model.AiGenerationMode;

/**
 * Parameterized specifications for the Code Assistant generation modes,
 * eliminating mode-specific branching in UI and prompt assembly.
 */
public final class CodeGenerationPresets {

    public static final class Preset {
        public final AiGenerationMode mode;
        public final String shortLabel;
        public final boolean requestsStructuredFiles;
        public final String focusPathHint;
        public final String placeholderPrompt;
        public final String modeGuidance;

        public Preset(@NonNull AiGenerationMode mode,
                      @NonNull String shortLabel,
                      boolean requestsStructuredFiles,
                      @NonNull String focusPathHint,
                      @NonNull String placeholderPrompt,
                      @NonNull String modeGuidance) {
            this.mode = mode;
            this.shortLabel = shortLabel;
            this.requestsStructuredFiles = requestsStructuredFiles;
            this.focusPathHint = focusPathHint;
            this.placeholderPrompt = placeholderPrompt;
            this.modeGuidance = modeGuidance;
        }
    }

    private static final List<Preset> ASSISTANT_PRESETS = List.of(
            new Preset(
                    AiGenerationMode.GENERATE_JAVA,
                    "Java Class",
                    true,
                    "files/java/",
                    "Create a thread-safe RecyclerView Adapter with ViewBinding and DiffUtil for product items.",
                    "Produce clean Java 17 Android classes under `files/java/` using the active project's package name."
            ),
            new Preset(
                    AiGenerationMode.GENERATE_XML,
                    "XML Layout",
                    true,
                    "files/resource/layout/",
                    "Create a Material 3 empty-state & search card layout XML with matching drawable styles.",
                    "Produce valid Android Material 3 XML files under `files/resource/layout/`, `drawable/`, or `values/`."
            ),
            new Preset(
                    AiGenerationMode.GENERATE_DATABASE,
                    "Database",
                    true,
                    "files/java/",
                    "Create an offline SQLiteOpenHelper + Repository layer with CRUD queries and asynchronous callbacks.",
                    "Generate a complete local SQLite/SharedPreferences persistence layer (DAO, models, database helper, clean cursor closing)."
            ),
            new Preset(
                    AiGenerationMode.GENERATE_API,
                    "API Client",
                    true,
                    "files/java/",
                    "Generate an OkHttp + Gson REST API client with typed response models, timeouts, and error handling.",
                    "Generate an HTTPS OkHttp + Gson API client with background execution, timeouts, JSON models, and proper error mapping."
            ),
            new Preset(
                    AiGenerationMode.FIX_ERRORS,
                    "Fix Errors",
                    true,
                    "",
                    "Analyze the latest compile/runtime errors and generate minimal verified file patches.",
                    "Diagnose missing imports, XML/manifest issues, syntax errors, and generate complete corrected files."
            ),
            new Preset(
                    AiGenerationMode.EXPLAIN_CODE,
                    "Explain Code",
                    false,
                    "",
                    "Explain the selected file's architecture, lifecycle flow, dependencies, and potential edge cases.",
                    "Respond with clear Markdown technical analysis referencing only actual files and symbols."
            ),
            new Preset(
                    AiGenerationMode.OPTIMIZE_PROJECT,
                    "Optimize",
                    true,
                    "",
                    "Optimize memory usage, UI responsiveness, and thread safety across the selected project file.",
                    "Identify leaks, main-thread I/O, redundant allocations, or security weaknesses and provide minimal safe patches."
            ),
            new Preset(
                    AiGenerationMode.ADD_FEATURE,
                    "Add Feature",
                    true,
                    "",
                    "Add a complete feature (Firebase Auth, Google Sign-In, Notifications, Camera, Offline DB, Payment Checkout, Multilingual, Settings).",
                    "Analyze project architecture, identify permissions/activities/dependencies, generate complete files, and validate compatibility."
            )
    );

    private CodeGenerationPresets() {
    }

    @NonNull
    public static List<Preset> getAssistantPresets() {
        return ASSISTANT_PRESETS;
    }

    @NonNull
    public static Preset forMode(@NonNull AiGenerationMode mode) {
        for (Preset preset : ASSISTANT_PRESETS) {
            if (preset.mode == mode) {
                return preset;
            }
        }
        return ASSISTANT_PRESETS.get(0);
    }
}
