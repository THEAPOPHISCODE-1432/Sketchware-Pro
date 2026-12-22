package pro.sketchware.ai.project;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import pro.sketchware.ai.model.FileChangeProposal;

/**
 * Instructs the AI model to emit structured JSON file change plans and parses its responses safely.
 */
public final class AiFileEditParser {

    public static final class AiEditSpec {
        public final FileChangeProposal.Action action;
        public final String path;
        public final String targetPath;
        public final String reason;
        public final String content;

        public AiEditSpec(@NonNull FileChangeProposal.Action action,
                          @NonNull String path,
                          @NonNull String targetPath,
                          @NonNull String reason,
                          @NonNull String content) {
            this.action = action;
            this.path = path;
            this.targetPath = targetPath;
            this.reason = reason;
            this.content = content;
        }
    }

    public static final class ParsedEditResponse {
        public final String summary;
        public final String prose;
        public final List<AiEditSpec> edits;
        @Nullable
        public final String parseError;

        public ParsedEditResponse(@NonNull String summary,
                                  @NonNull String prose,
                                  @NonNull List<AiEditSpec> edits,
                                  @Nullable String parseError) {
            this.summary = summary;
            this.prose = prose;
            this.edits = Collections.unmodifiableList(new ArrayList<>(edits));
            this.parseError = parseError;
        }

        public boolean hasEdits() {
            return !edits.isEmpty();
        }
    }

    private static final Pattern JSON_FENCE_PATTERN =
            Pattern.compile("(?s)```(?:json)?\\s*(\\{.*?\\})\\s*```");

    private AiFileEditParser() {
    }

    @NonNull
    public static String buildEditPlanInstruction(@NonNull String workspacePathHint) {
        return "When proposing file changes in this Sketchware Pro project, return a single valid JSON block wrapped in ```json ... ``` with this exact schema:\n"
                + "{\n"
                + "  \"summary\": \"Concise summary of the change plan\",\n"
                + "  \"changes\": [\n"
                + "    {\n"
                + "      \"action\": \"modify\" | \"create\" | \"delete\" | \"rename\",\n"
                + "      \"path\": \"relative/path/from/project/data/root\",\n"
                + "      \"targetPath\": \"only required for rename\",\n"
                + "      \"reason\": \"why this change is needed\",\n"
                + "      \"content\": \"complete final file text for create or modify\"\n"
                + "    }\n"
                + "  ]\n"
                + "}\n"
                + "Rules:\n"
                + "- Valid relative roots include files/java/..., files/resource/..., files/assets/..., Injection/..., proguard-rules.pro, permission, import.\n"
                + "- Provide COMPLETE file contents for create/modify (no placeholders or ellipses).\n"
                + (workspacePathHint.isEmpty() ? "" : "- Active focus file: " + workspacePathHint + "\n")
                + "- If the user only asks for explanation or analysis, reply normally in Markdown without a changes JSON block.";
    }

    @NonNull
    public static ParsedEditResponse parseResponse(@NonNull String rawResponse) {
        String trimmed = rawResponse.trim();
        if (trimmed.isEmpty()) {
            return new ParsedEditResponse("", "", List.of(), "Model returned an empty response");
        }

        String jsonCandidate = extractJsonCandidate(trimmed);
        if (jsonCandidate == null) {
            return new ParsedEditResponse("", trimmed, List.of(), null);
        }

        try {
            JsonElement parsed = JsonParser.parseString(jsonCandidate);
            if (!parsed.isJsonObject()) {
                return new ParsedEditResponse("", trimmed, List.of(), null);
            }
            JsonObject obj = parsed.getAsJsonObject();
            if (!obj.has("changes") || !obj.get("changes").isJsonArray()) {
                return new ParsedEditResponse("", trimmed, List.of(), null);
            }

            String summary = getOptString(obj, "summary");
            JsonArray arr = obj.getAsJsonArray("changes");
            List<AiEditSpec> specs = new ArrayList<>();

            for (int i = 0; i < arr.size(); i++) {
                JsonElement itemEl = arr.get(i);
                if (!itemEl.isJsonObject()) {
                    return new ParsedEditResponse(summary, trimmed, List.of(),
                            "Invalid entry at changes[" + i + "]: expected JSON object");
                }
                JsonObject item = itemEl.getAsJsonObject();
                String actionRaw = getOptString(item, "action").toLowerCase(Locale.ROOT);
                FileChangeProposal.Action action = parseAction(actionRaw);
                if (action == null) {
                    return new ParsedEditResponse(summary, trimmed, List.of(),
                            "Unsupported action '" + actionRaw + "' at changes[" + i + "]");
                }
                String path = getOptString(item, "path");
                if (path.isEmpty()) {
                    return new ParsedEditResponse(summary, trimmed, List.of(),
                            "Missing 'path' at changes[" + i + "]");
                }
                String targetPath = getOptString(item, "targetPath");
                if (action == FileChangeProposal.Action.RENAME && targetPath.isEmpty()) {
                    return new ParsedEditResponse(summary, trimmed, List.of(),
                            "Rename operation requires 'targetPath' at changes[" + i + "]");
                }
                String reason = getOptString(item, "reason");
                String content = item.has("content") && item.get("content").isJsonPrimitive()
                        ? item.get("content").getAsString()
                        : "";
                specs.add(new AiEditSpec(action, path, targetPath, reason, content));
            }
            return new ParsedEditResponse(summary, trimmed, specs, null);
        } catch (RuntimeException e) {
            return new ParsedEditResponse("", trimmed, List.of(),
                    "Malformed JSON change plan: " + e.getMessage());
        }
    }

    @Nullable
    private static String extractJsonCandidate(@NonNull String text) {
        if (text.startsWith("{") && text.endsWith("}")) {
            return text;
        }
        Matcher matcher = JSON_FENCE_PATTERN.matcher(text);
        String lastMatch = null;
        while (matcher.find()) {
            lastMatch = matcher.group(1);
        }
        if (lastMatch != null) {
            return lastMatch;
        }
        int firstBrace = text.indexOf('{');
        int lastBrace = text.lastIndexOf('}');
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            String slice = text.substring(firstBrace, lastBrace + 1);
            if (slice.contains("\"changes\"")) {
                return slice;
            }
        }
        return null;
    }

    @Nullable
    private static FileChangeProposal.Action parseAction(String action) {
        return switch (action) {
            case "create", "add" -> FileChangeProposal.Action.CREATE;
            case "modify", "edit", "update", "write" -> FileChangeProposal.Action.MODIFY;
            case "delete", "remove" -> FileChangeProposal.Action.DELETE;
            case "rename", "move" -> FileChangeProposal.Action.RENAME;
            default -> null;
        };
    }

    private static String getOptString(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull() || !obj.get(key).isJsonPrimitive()) {
            return "";
        }
        return obj.get(key).getAsString().trim();
    }
}
