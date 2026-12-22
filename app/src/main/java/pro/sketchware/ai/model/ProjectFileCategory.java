package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

import java.util.Locale;

/**
 * Categorizes Sketchware Pro project workspace files for filtering and scanning.
 */
public enum ProjectFileCategory {
    JAVA("Java / Kotlin"),
    LAYOUT_XML("XML Layouts"),
    RESOURCE_XML("Resources"),
    MANIFEST_INJECTION("Manifest & Injections"),
    CONFIG("Config & Rules"),
    ASSET("Assets & Other");

    private final String displayName;

    ProjectFileCategory(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    @NonNull
    public static ProjectFileCategory fromRelativePath(@NonNull String relativePath) {
        String p = relativePath.replace('\\', '/').toLowerCase(Locale.ROOT);
        if (p.startsWith("files/java/") && (p.endsWith(".java") || p.endsWith(".kt"))) {
            return JAVA;
        }
        if (p.startsWith("files/broadcast/") || p.startsWith("files/service/")) {
            return JAVA;
        }
        if (p.startsWith("files/resource/layout") && p.endsWith(".xml")) {
            return LAYOUT_XML;
        }
        if (p.startsWith("files/resource/")) {
            return RESOURCE_XML;
        }
        if (p.startsWith("injection/") || p.equals("permission") || p.equals("java")
                || p.equals("service") || p.equals("broadcast")) {
            return MANIFEST_INJECTION;
        }
        if (p.equals("project_config") || p.equals("proguard-rules.pro")
                || p.equals("import") || p.equals("local_library")) {
            return CONFIG;
        }
        return ASSET;
    }
}
