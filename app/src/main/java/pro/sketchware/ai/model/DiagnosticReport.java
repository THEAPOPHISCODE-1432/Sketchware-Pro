package pro.sketchware.ai.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import pro.sketchware.ai.project.AiFileEditParser;

/**
 * Aggregated compiler, runtime stack-trace, and static validation report for a project.
 */
public final class DiagnosticReport {

    private final String sourceLabel;
    private final List<DiagnosticFinding> findings;
    private final List<String> referencedFiles;
    private final List<AiFileEditParser.AiEditSpec> quickFixSpecs;
    @Nullable
    private final PreBuildReport preBuildReport;

    public DiagnosticReport(@NonNull String sourceLabel,
                            @NonNull List<DiagnosticFinding> findings,
                            @NonNull List<String> referencedFiles,
                            @NonNull List<AiFileEditParser.AiEditSpec> quickFixSpecs,
                            @Nullable PreBuildReport preBuildReport) {
        this.sourceLabel = sourceLabel;
        this.findings = Collections.unmodifiableList(new ArrayList<>(findings));
        this.referencedFiles = Collections.unmodifiableList(new ArrayList<>(referencedFiles));
        this.quickFixSpecs = Collections.unmodifiableList(new ArrayList<>(quickFixSpecs));
        this.preBuildReport = preBuildReport;
    }

    @NonNull
    public String getSourceLabel() {
        return sourceLabel;
    }

    @NonNull
    public List<DiagnosticFinding> getFindings() {
        return findings;
    }

    @NonNull
    public List<String> getReferencedFiles() {
        return referencedFiles;
    }

    @NonNull
    public List<AiFileEditParser.AiEditSpec> getQuickFixSpecs() {
        return quickFixSpecs;
    }

    @Nullable
    public PreBuildReport getPreBuildReport() {
        return preBuildReport;
    }

    public boolean hasFindings() {
        return !findings.isEmpty();
    }

    public boolean hasErrors() {
        for (DiagnosticFinding finding : findings) {
            if (finding.getSeverity() == DiagnosticSeverity.ERROR) {
                return true;
            }
        }
        return preBuildReport != null && !preBuildReport.isPassed();
    }

    public int getErrorCount() {
        int count = 0;
        for (DiagnosticFinding finding : findings) {
            if (finding.getSeverity() == DiagnosticSeverity.ERROR) {
                count++;
            }
        }
        return count;
    }

    public int getWarningCount() {
        int count = 0;
        for (DiagnosticFinding finding : findings) {
            if (finding.getSeverity() == DiagnosticSeverity.WARNING) {
                count++;
            }
        }
        return count;
    }

    @NonNull
    public Map<DiagnosticCategory, Integer> countByCategory() {
        Map<DiagnosticCategory, Integer> counts = new EnumMap<>(DiagnosticCategory.class);
        for (DiagnosticFinding finding : findings) {
            counts.merge(finding.getCategory(), 1, Integer::sum);
        }
        return Collections.unmodifiableMap(counts);
    }

    public int countCategory(@NonNull DiagnosticCategory category) {
        int count = 0;
        for (DiagnosticFinding f : findings) {
            if (f.getCategory() == category) {
                count++;
            }
        }
        return count;
    }

    @NonNull
    public String formatCategoryBreakdown() {
        Map<DiagnosticCategory, Integer> counts = countByCategory();
        if (counts.isEmpty()) {
            return "No errors or warnings detected";
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<DiagnosticCategory, Integer> entry : counts.entrySet()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(entry.getValue()).append(' ').append(entry.getKey().getLabel());
        }
        return sb.toString();
    }

    @NonNull
    public String formatHumanSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append(sourceLabel).append(": ").append(formatCategoryBreakdown());
        if (!quickFixSpecs.isEmpty()) {
            sb.append("\nDeterministic quick-fix patches available: ").append(quickFixSpecs.size());
        }
        for (DiagnosticFinding f : findings) {
            sb.append("\n\n[").append(f.getSeverity().name())
                    .append(" · ").append(f.getCategory().getLabel()).append("] ")
                    .append(f.getTitle());
            if (f.getFilePath() != null) {
                sb.append("\n  File: ").append(f.getFilePath());
                if (f.getLineNumber() > 0) {
                    sb.append(":").append(f.getLineNumber());
                }
            }
            if (!f.getExplanation().isEmpty()) {
                sb.append("\n  Why: ").append(f.getExplanation());
            }
            if (!f.getSuggestedFix().isEmpty()) {
                sb.append("\n  Fix: ").append(f.getSuggestedFix());
            }
        }
        return sb.toString();
    }
}
