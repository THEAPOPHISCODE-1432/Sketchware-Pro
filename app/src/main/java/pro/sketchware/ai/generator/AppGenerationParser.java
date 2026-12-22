package pro.sketchware.ai.generator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import pro.sketchware.ai.model.FileChangeProposal;
import pro.sketchware.ai.project.AiFileEditParser;

/**
 * Parses full-application AI generation blueprints and composes structured prompts for
 * the App Builder and UI/UX Designer.
 */
public final class AppGenerationParser {

    public static final class ParsedAppBlueprint {
        public final String summary;
        public final String suggestedAppName;
        public final String suggestedPackageName;
        public final List<String> permissions;
        public final List<String> extraActivities;
        public final List<AiFileEditParser.AiEditSpec> fileSpecs;
        public final String proseFallback;
        @Nullable
        public final String parseError;

        public ParsedAppBlueprint(@NonNull String summary,
                                  @NonNull String suggestedAppName,
                                  @NonNull String suggestedPackageName,
                                  @NonNull List<String> permissions,
                                  @NonNull List<String> extraActivities,
                                  @NonNull List<AiFileEditParser.AiEditSpec> fileSpecs,
                                  @NonNull String proseFallback,
                                  @Nullable String parseError) {
            this.summary = summary;
            this.suggestedAppName = suggestedAppName;
            this.suggestedPackageName = suggestedPackageName;
            this.permissions = Collections.unmodifiableList(new ArrayList<>(permissions));
            this.extraActivities = Collections.unmodifiableList(new ArrayList<>(extraActivities));
            this.fileSpecs = Collections.unmodifiableList(new ArrayList<>(fileSpecs));
            this.proseFallback = proseFallback;
            this.parseError = parseError;
        }

        public boolean hasGeneratedFiles() {
            return !fileSpecs.isEmpty();
        }
    }

    private static final Gson GSON = new Gson();

    private AppGenerationParser() {
    }

    @NonNull
    public static String buildAppBuilderPrompt(@NonNull String appName,
                                               @NonNull String packageName,
                                               @NonNull String userPrompt,
                                               @NonNull List<String> stackTags,
                                               boolean darkThemeSupported) {
        StringBuilder sb = new StringBuilder();
        sb.append("Generate a COMPLETE, compiling, runnable Android application for Sketchware Pro.\n");
        sb.append("Target App Name: ").append(appName).append('\n');
        sb.append("Target Package Name: ").append(packageName).append('\n');
        sb.append("Theme Mode: ").append(darkThemeSupported ? "Material 3 DayNight (Light & Dark)" : "Material 3 Light").append('\n');
        if (!stackTags.isEmpty()) {
            sb.append("Requested Stack & Components: ").append(String.join(", ", stackTags)).append('\n');
        }
        sb.append("\nSTRICT SKETCHWARE PRO COMPILER RULES:\n");
        sb.append("1. Output ONLY one JSON block inside ```json ... ``` matching:\n");
        sb.append("{\n");
        sb.append("  \"summary\": \"Clear architecture summary\",\n");
        sb.append("  \"appName\": \"").append(appName).append("\",\n");
        sb.append("  \"packageName\": \"").append(packageName).append("\",\n");
        sb.append("  \"permissions\": [\"android.permission.INTERNET\"],\n");
        sb.append("  \"activities\": [\"").append(packageName).append(".SecondActivity\"],\n");
        sb.append("  \"changes\": [\n");
        sb.append("    {\"action\":\"create\",\"path\":\"files/java/MainActivity.java\",\"reason\":\"Launcher screen\",\"content\":\"...\"}\n");
        sb.append("  ]\n");
        sb.append("}\n");
        sb.append("2. Place MainActivity at `files/java/MainActivity.java` directly inside `files/java/` (not in package subdirectories) so Sketchware overrides template generation cleanly, keeping `package ").append(packageName).append(";` at top.\n");
        sb.append("3. Put additional Activities, Fragments, Adapters, Models, and DB/Network helpers under `files/java/...`, layouts under `files/resource/layout/...`, drawables under `files/resource/drawable/...`, and resources under `files/resource/values/{colors,strings,styles}.xml`.\n");
        sb.append("4. List EVERY Activity other than MainActivity in the `activities` array using its full qualified name so Sketchware registers `<activity>` in AndroidManifest.xml.\n");
        sb.append("5. NEVER include `TODO` stubs, fake placeholders, secrets.xml, or hardcoded API keys. Every layout view ID referenced in Java must exist in its XML.\n\n");
        sb.append("User App Request:\n").append(userPrompt);
        return sb.toString();
    }

    @NonNull
    public static String buildUiDesignerPrompt(@NonNull String targetLayoutPath,
                                               @Nullable String currentLayoutXml,
                                               @Nullable String currentColorsXml,
                                               @NonNull String primaryHex,
                                               @NonNull String themeVariant,
                                               boolean glassmorphismAndGradients,
                                               @NonNull String designPrompt) {
        StringBuilder sb = new StringBuilder();
        sb.append("Design a complete, production-ready Android Material 3 XML UI for Sketchware Pro.\n");
        sb.append("Primary Layout File Path: ").append(targetLayoutPath).append('\n');
        sb.append("Brand Seed Color: ").append(primaryHex).append('\n');
        sb.append("Theme Mode: ").append(themeVariant).append('\n');
        if (glassmorphismAndGradients) {
            sb.append("Visual Style: Modern rounded cards, subtle glassmorphic/translucent surfaces, and gradient drawable shapes under `files/resource/drawable/`.\n");
        }
        sb.append("\nOutput a ```json ... ``` change plan with:\n");
        sb.append("- Primary layout (`").append(targetLayoutPath).append("`)\n");
        sb.append("- Supporting gradient/background/card drawables (`files/resource/drawable/*.xml`) when referenced\n");
        sb.append("- Updated color tokens (`files/resource/values/colors.xml`) if new colors are added\n");
        sb.append("- Do NOT emit unresolved `@drawable/...` or `@color/...` references.\n");

        if (currentLayoutXml != null && !currentLayoutXml.trim().isEmpty()) {
            String trimmedXml = currentLayoutXml.length() > 14_000
                    ? currentLayoutXml.substring(0, 14_000) + "\n<!-- truncated -->"
                    : currentLayoutXml;
            sb.append("\nExisting Layout XML (`").append(targetLayoutPath).append("`):\n```xml\n")
                    .append(trimmedXml).append("\n```\n");
        }
        if (currentColorsXml != null && !currentColorsXml.trim().isEmpty()) {
            sb.append("\nExisting colors.xml:\n```xml\n").append(currentColorsXml).append("\n```\n");
        }
        sb.append("\n").append(AiFileEditParser.buildEditPlanInstruction(targetLayoutPath));
        sb.append("\n\nDesign Request:\n").append(designPrompt);
        return sb.toString();
    }

    @NonNull
    public static ParsedAppBlueprint parseAppResponse(@NonNull String rawResponse,
                                                      @NonNull List<String> existingPermissions,
                                                      @NonNull List<String> existingManifestActivities) {
        AiFileEditParser.ParsedEditResponse base = AiFileEditParser.parseResponse(rawResponse);
        if (base.parseError != null) {
            return new ParsedAppBlueprint(
                    base.summary, "", "", List.of(), List.of(), List.of(), rawResponse, base.parseError);
        }

        List<AiFileEditParser.AiEditSpec> combinedSpecs = new ArrayList<>(base.edits);
        List<String> permissions = new ArrayList<>();
        List<String> activities = new ArrayList<>();
        String appName = "";
        String pkgName = "";

        JsonObject rootObj = tryFindBlueprintObject(rawResponse);
        if (rootObj != null) {
            appName = optString(rootObj, "appName");
            pkgName = optString(rootObj, "packageName");
            permissions.addAll(readStringArray(rootObj, "permissions"));
            activities.addAll(readStringArray(rootObj, "activities"));
        }

        // Synthesize additive Sketchware config proposals if not already emitted inside changes[]
        if (!permissions.isEmpty() && !containsPath(combinedSpecs, "permission")) {
            Set<String> mergedPerms = new LinkedHashSet<>(existingPermissions);
            mergedPerms.addAll(permissions);
            combinedSpecs.add(new AiFileEditParser.AiEditSpec(
                    existingPermissions.isEmpty()
                            ? FileChangeProposal.Action.CREATE
                            : FileChangeProposal.Action.MODIFY,
                    "permission",
                    "",
                    "Register Android permissions required by generated app",
                    GSON.toJson(new ArrayList<>(mergedPerms))
            ));
        }

        List<String> nonMainActivities = new ArrayList<>();
        for (String act : activities) {
            String trimmed = act.trim();
            if (!trimmed.isEmpty() && !trimmed.equals("MainActivity") && !trimmed.endsWith(".MainActivity")) {
                nonMainActivities.add(trimmed);
            }
        }
        if (!nonMainActivities.isEmpty() && !containsPath(combinedSpecs, "java")) {
            Set<String> mergedActs = new LinkedHashSet<>(existingManifestActivities);
            mergedActs.addAll(nonMainActivities);
            combinedSpecs.add(new AiFileEditParser.AiEditSpec(
                    existingManifestActivities.isEmpty()
                            ? FileChangeProposal.Action.CREATE
                            : FileChangeProposal.Action.MODIFY,
                    "java",
                    "",
                    "Register generated Activities in AndroidManifest.xml",
                    GSON.toJson(new ArrayList<>(mergedActs))
            ));
        }

        return new ParsedAppBlueprint(
                base.summary,
                appName,
                pkgName,
                permissions,
                activities,
                combinedSpecs,
                base.prose,
                null
        );
    }

    @Nullable
    private static JsonObject tryFindBlueprintObject(@NonNull String raw) {
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) return null;
        try {
            JsonElement el = JsonParser.parseString(raw.substring(start, end + 1));
            return el.isJsonObject() ? el.getAsJsonObject() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static List<String> readStringArray(JsonObject obj, String key) {
        if (!obj.has(key) || !obj.get(key).isJsonArray()) {
            return Collections.emptyList();
        }
        JsonArray arr = obj.getAsJsonArray(key);
        List<String> out = new ArrayList<>();
        for (JsonElement el : arr) {
            if (el.isJsonPrimitive()) {
                String val = el.getAsString().trim();
                if (!val.isEmpty()) out.add(val);
            }
        }
        return out;
    }

    private static String optString(JsonObject obj, String key) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) return "";
        return obj.get(key).getAsString().trim();
    }

    private static boolean containsPath(List<AiFileEditParser.AiEditSpec> specs, String targetPath) {
        for (AiFileEditParser.AiEditSpec spec : specs) {
            if (targetPath.equals(spec.path)) {
                return true;
            }
        }
        return false;
    }
}
