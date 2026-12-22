package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

/**
 * Categories of compiler, resource, manifest, dependency, and runtime crash diagnostics.
 */
public enum DiagnosticCategory {
    MISSING_IMPORT("Missing Import"),
    MISSING_RESOURCE("Missing Resource"),
    SYNTAX_ERROR("Syntax Error"),
    DEPENDENCY_CONFLICT("Incompatible Dependency"),
    MANIFEST_CONFIG("Manifest & Permissions"),
    RUNTIME_CRASH("Runtime Crash"),
    BUILD_TOOLCHAIN("Build Toolchain");

    private final String label;

    DiagnosticCategory(@NonNull String label) {
        this.label = label;
    }

    @NonNull
    public String getLabel() {
        return label;
    }
}
