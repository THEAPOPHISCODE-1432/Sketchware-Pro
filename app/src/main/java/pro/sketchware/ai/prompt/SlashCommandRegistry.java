package pro.sketchware.ai.prompt;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import pro.sketchware.ai.providers.AiProviderRepository;

/**
 * Built-in and user-defined reusable /slash commands (e.g. /review, /fix, /explain, /ui, /feature)
 * supporting $ARGUMENTS expansion cleanly inside AI Chat.
 */
public final class SlashCommandRegistry {

    private static final String KEY_CUSTOM_COMMANDS = "ai_custom_slash_commands_json";
    private static final Pattern NAME_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_-]{0,47}$");
    private static final Type LIST_TYPE = new TypeToken<List<SlashCommand>>() {
    }.getType();

    private static final List<SlashCommand> DEFAULTS = List.of(
            new SlashCommand(
                    "review",
                    "Code review for bugs, security leaks, and clean Android architecture",
                    "Perform a thorough senior Android code review on this project or focus area: $ARGUMENTS\n"
                            + "Check for null-safety issues, lifecycle leaks, blocking I/O on main thread, "
                            + "hardcoded credentials, permission issues, and propose concrete diff patches.",
                    true
            ),
            new SlashCommand(
                    "fix",
                    "Diagnose compiler/runtime errors and propose verified fixes",
                    "Diagnose and fix the following compiler/runtime problem: $ARGUMENTS\n"
                            + "Read the relevant source files first, identify root causes, missing imports, "
                            + "or XML/manifest mismatches, and output complete corrected code without placeholders.",
                    true
            ),
            new SlashCommand(
                    "explain",
                    "Explain classes, XML layouts, and call flows clearly",
                    "Explain clearly how this works in the current project: $ARGUMENTS\n"
                            + "Include exact class names, lifecycle flow, dependencies, and edge cases.",
                    true
            ),
            new SlashCommand(
                    "ui",
                    "Design or modernize responsive Material 3 XML UI & themes",
                    "Design or upgrade this Material 3 Android screen/UI cleanly: $ARGUMENTS\n"
                            + "Produce complete XML layouts, colors, and string resources with dark/light contrast.",
                    true
            ),
            new SlashCommand(
                    "feature",
                    "Plan and build a complete Android feature end-to-end",
                    "Plan and implement this complete Android feature in the current project: $ARGUMENTS\n"
                            + "Include Activities/Fragments, ViewModels/Helpers, layouts, strings, and AndroidManifest entries.",
                    true
            )
    );

    @Nullable
    private final AiProviderRepository.ConfigStorage storage;
    private final Gson gson = new Gson();

    public SlashCommandRegistry() {
        this(null);
    }

    public SlashCommandRegistry(@Nullable AiProviderRepository.ConfigStorage storage) {
        this.storage = storage;
    }

    @NonNull
    public List<SlashCommand> listCommands() {
        Map<String, SlashCommand> merged = new LinkedHashMap<>();
        for (SlashCommand def : DEFAULTS) {
            merged.put(def.getName().toLowerCase(Locale.ROOT), def);
        }
        for (SlashCommand custom : loadCustomCommands()) {
            merged.put(custom.getName().toLowerCase(Locale.ROOT), custom);
        }
        return Collections.unmodifiableList(new ArrayList<>(merged.values()));
    }

    public void saveCustomCommand(@NonNull SlashCommand cmd) {
        if (!NAME_PATTERN.matcher(cmd.getName()).matches()) {
            throw new IllegalArgumentException("Slash command name must match [A-Za-z0-9][A-Za-z0-9_-]*");
        }
        if (cmd.getExpansion().trim().isEmpty()) {
            throw new IllegalArgumentException("Slash command template cannot be empty");
        }
        if (storage == null) return;
        List<SlashCommand> list = new ArrayList<>(loadCustomCommands());
        list.removeIf(c -> c.getName().equalsIgnoreCase(cmd.getName()));
        list.add(new SlashCommand(cmd.getName().trim(), cmd.getDescription().trim(),
                cmd.getExpansion().trim(), false));
        storage.writeString(KEY_CUSTOM_COMMANDS, gson.toJson(list));
    }

    public void deleteCustomCommand(@NonNull String name) {
        if (storage == null) return;
        List<SlashCommand> list = new ArrayList<>(loadCustomCommands());
        list.removeIf(c -> c.getName().equalsIgnoreCase(name));
        storage.writeString(KEY_CUSTOM_COMMANDS, gson.toJson(list));
    }

    @NonNull
    public String expandIfCommand(@NonNull String rawPrompt) {
        String trimmed = rawPrompt.trim();
        if (!trimmed.startsWith("/") || trimmed.length() < 2) {
            return rawPrompt;
        }
        int spaceIdx = trimmed.indexOf(' ');
        String token = (spaceIdx > 1 ? trimmed.substring(1, spaceIdx) : trimmed.substring(1))
                .toLowerCase(Locale.ROOT);
        String args = spaceIdx > 1 ? trimmed.substring(spaceIdx + 1).trim() : "";

        for (SlashCommand cmd : listCommands()) {
            if (cmd.getName().toLowerCase(Locale.ROOT).equals(token)) {
                String template = cmd.getExpansion();
                if (template.contains("$ARGUMENTS")) {
                    return template.replace("$ARGUMENTS",
                            args.isEmpty() ? "(focus on current active project context)" : args);
                }
                return args.isEmpty() ? template : (template + "\n\n" + args);
            }
        }
        return rawPrompt;
    }

    private List<SlashCommand> loadCustomCommands() {
        if (storage == null) return Collections.emptyList();
        String raw = storage.readString(KEY_CUSTOM_COMMANDS);
        if (raw == null || raw.trim().isEmpty()) return Collections.emptyList();
        try {
            List<SlashCommand> parsed = gson.fromJson(raw, LIST_TYPE);
            return parsed != null ? parsed : Collections.emptyList();
        } catch (RuntimeException e) {
            return Collections.emptyList();
        }
    }
}
