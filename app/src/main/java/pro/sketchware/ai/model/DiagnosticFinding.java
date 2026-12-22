package pro.sketchware.ai.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

/**
 * Structured compiler, static validation, or runtime crash finding produced by diagnostic analyzers.
 */
public final class DiagnosticFinding {

    private final DiagnosticCategory category;
    private final DiagnosticSeverity severity;
    private final String title;
    private final String explanation;
    @Nullable
    private final String filePath;
    private final int lineNumber;
    private final String symbolOrResource;
    private final String suggestedFix;
    private final String rawExcerpt;

    private DiagnosticFinding(Builder builder) {
        this.category = builder.category;
        this.severity = builder.severity;
        this.title = builder.title;
        this.explanation = builder.explanation;
        this.filePath = builder.filePath;
        this.lineNumber = builder.lineNumber;
        this.symbolOrResource = builder.symbolOrResource;
        this.suggestedFix = builder.suggestedFix;
        this.rawExcerpt = builder.rawExcerpt;
    }

    @NonNull
    public DiagnosticCategory getCategory() {
        return category;
    }

    @NonNull
    public DiagnosticSeverity getSeverity() {
        return severity;
    }

    @NonNull
    public String getTitle() {
        return title;
    }

    @NonNull
    public String getExplanation() {
        return explanation;
    }

    @Nullable
    public String getFilePath() {
        return filePath;
    }

    public int getLineNumber() {
        return lineNumber;
    }

    @NonNull
    public String getSymbolOrResource() {
        return symbolOrResource;
    }

    @NonNull
    public String getSuggestedFix() {
        return suggestedFix;
    }

    @NonNull
    public String getRawExcerpt() {
        return rawExcerpt;
    }

    @NonNull
    public String getDedupKey() {
        return category.name() + "|" + severity.name() + "|" + Objects.toString(filePath, "")
                + "|" + lineNumber + "|" + title;
    }

    public static final class Builder {
        private final DiagnosticCategory category;
        private DiagnosticSeverity severity = DiagnosticSeverity.ERROR;
        private String title = "";
        private String explanation = "";
        @Nullable
        private String filePath;
        private int lineNumber = -1;
        private String symbolOrResource = "";
        private String suggestedFix = "";
        private String rawExcerpt = "";

        public Builder(@NonNull DiagnosticCategory category, @NonNull String title) {
            this.category = Objects.requireNonNull(category);
            this.title = Objects.requireNonNull(title).trim();
        }

        public Builder severity(@NonNull DiagnosticSeverity severity) {
            this.severity = Objects.requireNonNull(severity);
            return this;
        }

        public Builder explanation(@Nullable String explanation) {
            this.explanation = explanation != null ? explanation.trim() : "";
            return this;
        }

        public Builder filePath(@Nullable String filePath) {
            this.filePath = filePath != null && !filePath.trim().isEmpty() ? filePath.trim() : null;
            return this;
        }

        public Builder lineNumber(int lineNumber) {
            this.lineNumber = lineNumber > 0 ? lineNumber : -1;
            return this;
        }

        public Builder symbolOrResource(@Nullable String symbolOrResource) {
            this.symbolOrResource = symbolOrResource != null ? symbolOrResource.trim() : "";
            return this;
        }

        public Builder suggestedFix(@Nullable String suggestedFix) {
            this.suggestedFix = suggestedFix != null ? suggestedFix.trim() : "";
            return this;
        }

        public Builder rawExcerpt(@Nullable String rawExcerpt) {
            this.rawExcerpt = rawExcerpt != null ? rawExcerpt.trim() : "";
            return this;
        }

        @NonNull
        public DiagnosticFinding build() {
            return new DiagnosticFinding(this);
        }
    }
}
