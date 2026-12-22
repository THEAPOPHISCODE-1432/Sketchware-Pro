package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Aggregated result of pre-build dependency, manifest, resource, and Java checks.
 */
public final class PreBuildReport {

    private final boolean passed;
    private final int checkedFilesCount;
    private final List<String> errors;
    private final List<String> warnings;

    public PreBuildReport(boolean passed,
                          int checkedFilesCount,
                          @NonNull List<String> errors,
                          @NonNull List<String> warnings) {
        this.passed = passed;
        this.checkedFilesCount = checkedFilesCount;
        this.errors = Collections.unmodifiableList(new ArrayList<>(errors));
        this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings));
    }

    public boolean isPassed() {
        return passed;
    }

    public int getCheckedFilesCount() {
        return checkedFilesCount;
    }

    @NonNull
    public List<String> getErrors() {
        return errors;
    }

    @NonNull
    public List<String> getWarnings() {
        return warnings;
    }

    @NonNull
    public String formatSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append(passed
                ? "Pre-build validation PASSED (" + checkedFilesCount + " workspace files checked)"
                : "Pre-build validation FAILED (" + errors.size() + " error(s), " + warnings.size() + " warning(s))");
        for (String err : errors) {
            sb.append("\n[ERROR] ").append(err);
        }
        for (String warn : warnings) {
            sb.append("\n[WARN] ").append(warn);
        }
        return sb.toString();
    }
}
