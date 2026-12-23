package pro.sketchware.ai.prompt;

import androidx.annotation.NonNull;

/**
 * Reusable /slash prompt command supporting $ARGUMENTS substitution.
 */
public final class SlashCommand {

    private final String name;
    private final String description;
    private final String expansion;
    private final boolean builtIn;

    public SlashCommand(@NonNull String name,
                        @NonNull String description,
                        @NonNull String expansion,
                        boolean builtIn) {
        this.name = name;
        this.description = description;
        this.expansion = expansion;
        this.builtIn = builtIn;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public String getExpansion() {
        return expansion;
    }

    public boolean isBuiltIn() {
        return builtIn;
    }
}
