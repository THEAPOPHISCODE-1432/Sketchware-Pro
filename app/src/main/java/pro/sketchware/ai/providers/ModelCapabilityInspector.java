package pro.sketchware.ai.providers;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import pro.sketchware.ai.model.ProviderModelInfo;
import pro.sketchware.ai.model.ProviderType;

/**
 * Parses rich model capabilities (context window, max output tokens, vision, tools,
 * reasoning support, and supported reasoning efforts) from OpenAI, OpenRouter, Gemini,
 * Anthropic, and Ollama JSON responses.
 */
public final class ModelCapabilityInspector {

    private static final Set<String> VALID_EFFORTS = Set.of(
            "off", "minimal", "low", "medium", "high", "xhigh", "max"
    );

    private ModelCapabilityInspector() {
    }

    @NonNull
    public static List<ProviderModelInfo> inspectModels(@Nullable String jsonBody,
                                                        @NonNull ProviderType providerType) {
        if (jsonBody == null || jsonBody.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            JsonElement parsed = JsonParser.parseString(jsonBody);
            JsonArray arr = extractArray(parsed);
            if (arr == null) {
                return Collections.emptyList();
            }

            List<ProviderModelInfo> out = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();

            for (JsonElement el : arr) {
                if (el.isJsonPrimitive()) {
                    String id = el.getAsString().trim();
                    if (!id.isEmpty() && seen.add(id)) {
                        out.add(defaultInfo(id, id, providerType, "endpoint"));
                    }
                    continue;
                }
                if (!el.isJsonObject()) continue;
                JsonObject obj = el.getAsJsonObject();

                // Filter Gemini non-generative models cleanly when supportedGenerationMethods exists
                if (obj.has("supportedGenerationMethods") && obj.get("supportedGenerationMethods").isJsonArray()) {
                    boolean generates = false;
                    for (JsonElement m : obj.getAsJsonArray("supportedGenerationMethods")) {
                        if (m.isJsonPrimitive()) {
                            String method = m.getAsString();
                            if ("generateContent".equals(method) || "streamGenerateContent".equals(method)) {
                                generates = true;
                                break;
                            }
                        }
                    }
                    if (!generates) continue;
                }

                String id = firstNonEmpty(obj, "id", "model", "name");
                if (id.isEmpty()) continue;
                if (providerType == ProviderType.GOOGLE_GEMINI || providerType == ProviderType.GOOGLE_ANTIGRAVITY) {
                    if (id.startsWith("models/")) id = id.substring(7);
                }
                if (!seen.add(id)) continue;

                String displayName = firstNonEmpty(obj, "display_name", "displayName", "name");
                if (displayName.isEmpty() || displayName.equals(id)) {
                    displayName = id;
                }

                int ctx = firstPositiveInt(obj, "context_length", "inputTokenLimit", "context_window");
                int maxOut = firstPositiveInt(obj, "max_completion_tokens", "outputTokenLimit", "max_tokens");
                if (obj.has("top_provider") && obj.get("top_provider").isJsonObject()) {
                    JsonObject tp = obj.getAsJsonObject("top_provider");
                    if (ctx <= 0) ctx = firstPositiveInt(tp, "context_length");
                    if (maxOut <= 0) maxOut = firstPositiveInt(tp, "max_completion_tokens");
                }

                boolean vision = detectVision(obj, id);
                boolean tools = detectTools(obj, providerType);
                boolean reasoning = detectReasoning(obj, id);
                List<String> efforts = detectEfforts(obj);
                if (reasoning && efforts.isEmpty()) {
                    efforts = List.of("low", "medium", "high");
                }
                String source = obj.has("digest") ? "ollama"
                        : (obj.has("architecture") ? "openrouter" : "endpoint");

                ProviderModelInfo info = new ProviderModelInfo(
                        id,
                        displayName,
                        providerType,
                        true,
                        tools,
                        vision,
                        ctx > 0 ? ctx : defaultContextFor(providerType),
                        maxOut,
                        reasoning,
                        efforts,
                        source,
                        "Detected via " + source
                );
                out.add(info);
            }
            return Collections.unmodifiableList(out);
        } catch (RuntimeException e) {
            return Collections.emptyList();
        }
    }

    @NonNull
    public static ProviderModelInfo inspectOllamaShow(@NonNull ProviderModelInfo base,
                                                      @Nullable String showJson) {
        if (showJson == null || showJson.trim().isEmpty()) {
            return base;
        }
        try {
            JsonElement el = JsonParser.parseString(showJson);
            if (!el.isJsonObject()) return base;
            JsonObject obj = el.getAsJsonObject();
            boolean vision = base.isSupportsVision();
            boolean tools = base.isSupportsTools();
            boolean reasoning = base.isSupportsReasoning();
            if (obj.has("capabilities") && obj.get("capabilities").isJsonArray()) {
                tools = false;
                for (JsonElement cap : obj.getAsJsonArray("capabilities")) {
                    if (!cap.isJsonPrimitive()) continue;
                    String s = cap.getAsString().toLowerCase(Locale.ROOT);
                    if ("vision".equals(s)) vision = true;
                    if ("tools".equals(s)) tools = true;
                    if ("thinking".equals(s) || "reasoning".equals(s)) reasoning = true;
                }
            }
            List<String> efforts = reasoning
                    ? (base.getSupportedEfforts().isEmpty() ? List.of("low", "medium", "high") : base.getSupportedEfforts())
                    : base.getSupportedEfforts();
            return new ProviderModelInfo(
                    base.getId(),
                    base.getDisplayName(),
                    base.getProviderType(),
                    base.isSupportsStreaming(),
                    tools,
                    vision,
                    base.getContextWindow(),
                    base.getMaxOutputTokens(),
                    reasoning,
                    efforts,
                    "ollama+/api/show",
                    "Detected via Ollama /api/show"
            );
        } catch (RuntimeException e) {
            return base;
        }
    }

    @Nullable
    private static JsonArray extractArray(JsonElement root) {
        if (root.isJsonArray()) return root.getAsJsonArray();
        if (!root.isJsonObject()) return null;
        JsonObject obj = root.getAsJsonObject();
        for (String key : new String[]{"data", "models", "items", "result"}) {
            if (obj.has(key) && obj.get(key).isJsonArray()) {
                return obj.getAsJsonArray(key);
            }
        }
        return null;
    }

    private static boolean detectVision(JsonObject obj, String id) {
        if (obj.has("architecture") && obj.get("architecture").isJsonObject()) {
            JsonObject arch = obj.getAsJsonObject("architecture");
            if (arch.has("input_modalities") && arch.get("input_modalities").isJsonArray()) {
                for (JsonElement mod : arch.getAsJsonArray("input_modalities")) {
                    if (mod.isJsonPrimitive() && "image".equalsIgnoreCase(mod.getAsString())) {
                        return true;
                    }
                }
            }
        }
        String lower = id.toLowerCase(Locale.ROOT);
        return lower.contains("4o") || lower.contains("vision")
                || lower.contains("gemini-2") || lower.contains("claude-3")
                || lower.contains("claude-sonnet-4") || lower.contains("claude-opus-4");
    }

    private static boolean detectTools(JsonObject obj, ProviderType type) {
        if (obj.has("supported_parameters") && obj.get("supported_parameters").isJsonArray()) {
            for (JsonElement p : obj.getAsJsonArray("supported_parameters")) {
                if (p.isJsonPrimitive() && "tools".equalsIgnoreCase(p.getAsString())) {
                    return true;
                }
            }
            return false;
        }
        return type != ProviderType.GITLAB && type != ProviderType.ANTIGEM_BRIDGE;
    }

    private static boolean detectReasoning(JsonObject obj, String id) {
        if (obj.has("thinking") && obj.get("thinking").isJsonPrimitive()) {
            try {
                if (obj.get("thinking").getAsBoolean()) return true;
            } catch (RuntimeException ignored) {
            }
        }
        if (obj.has("supported_parameters") && obj.get("supported_parameters").isJsonArray()) {
            for (JsonElement p : obj.getAsJsonArray("supported_parameters")) {
                if (p.isJsonPrimitive()) {
                    String s = p.getAsString().toLowerCase(Locale.ROOT);
                    if ("reasoning".equals(s) || "include_reasoning".equals(s)) {
                        return true;
                    }
                }
            }
        }
        String lower = id.toLowerCase(Locale.ROOT);
        return lower.contains("reasoner") || lower.contains("r1")
                || lower.startsWith("o1") || lower.startsWith("o3") || lower.startsWith("o4")
                || lower.contains("2.5") || lower.contains("3.7") || lower.contains("sonnet-4")
                || lower.contains("opus-4") || lower.contains("thinking");
    }

    private static List<String> detectEfforts(JsonObject obj) {
        List<String> out = new ArrayList<>();
        String[] keys = {"supported_reasoning_efforts", "reasoning_efforts", "supported_efforts"};
        for (String key : keys) {
            if (obj.has(key) && obj.get(key).isJsonArray()) {
                for (JsonElement el : obj.getAsJsonArray(key)) {
                    if (el.isJsonPrimitive()) {
                        String lvl = el.getAsString().trim().toLowerCase(Locale.ROOT);
                        if ("none".equals(lvl)) lvl = "off";
                        if (VALID_EFFORTS.contains(lvl) && !out.contains(lvl)) {
                            out.add(lvl);
                        }
                    }
                }
            }
        }
        return out;
    }

    private static ProviderModelInfo defaultInfo(String id, String displayName, ProviderType type, String source) {
        String lower = id.toLowerCase(Locale.ROOT);
        boolean reasoning = lower.contains("reasoner") || lower.startsWith("o3")
                || lower.contains("2.5") || lower.contains("3.7");
        return new ProviderModelInfo(
                id, displayName, type, true,
                type != ProviderType.GITLAB && type != ProviderType.ANTIGEM_BRIDGE,
                lower.contains("4o") || lower.contains("gemini") || lower.contains("claude"),
                defaultContextFor(type),
                0,
                reasoning,
                reasoning ? List.of("low", "medium", "high") : Collections.emptyList(),
                source,
                "Detected from endpoint"
        );
    }

    private static int defaultContextFor(ProviderType type) {
        return switch (type) {
            case GOOGLE_GEMINI, GOOGLE_ANTIGRAVITY -> 1_000_000;
            case ANTHROPIC_CLAUDE -> 200_000;
            default -> 128_000;
        };
    }

    private static String firstNonEmpty(JsonObject obj, String... keys) {
        for (String k : keys) {
            if (obj.has(k) && obj.get(k).isJsonPrimitive()) {
                String v = obj.get(k).getAsString().trim();
                if (!v.isEmpty()) return v;
            }
        }
        return "";
    }

    private static int firstPositiveInt(JsonObject obj, String... keys) {
        for (String k : keys) {
            if (obj.has(k) && obj.get(k).isJsonPrimitive()) {
                try {
                    int val = obj.get(k).getAsInt();
                    if (val > 0) return val;
                } catch (RuntimeException ignored) {
                }
            }
        }
        return 0;
    }
}
