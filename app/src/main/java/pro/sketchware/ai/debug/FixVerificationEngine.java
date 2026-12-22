package pro.sketchware.ai.debug;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import pro.sketchware.ai.build.PreBuildValidator;
import pro.sketchware.ai.model.BuildRecord;
import pro.sketchware.ai.model.BuildStatus;
import pro.sketchware.ai.model.DiagnosticReport;
import pro.sketchware.ai.model.FixVerificationState;
import pro.sketchware.ai.model.PreBuildReport;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;

/**
 * Verifies applied AI/quick fixes by running {@link PreBuildValidator} checks and
 * interpreting real {@link BuildRecord} results without ever reporting unverified success.
 */
public final class FixVerificationEngine {

    private final PreBuildValidator validator;
    private final LogDiagnosticAnalyzer diagnosticAnalyzer;

    public FixVerificationEngine() {
        this(new PreBuildValidator(), new LogDiagnosticAnalyzer());
    }

    public FixVerificationEngine(@NonNull PreBuildValidator validator,
                                 @NonNull LogDiagnosticAnalyzer diagnosticAnalyzer) {
        this.validator = validator;
        this.diagnosticAnalyzer = diagnosticAnalyzer;
    }

    @NonNull
    public FixVerificationState.Result verifyStaticChecks(
            @NonNull ProjectWorkspace workspace,
            @Nullable ProjectContextScanner.MetadataAdapter metadataAdapter) {
        PreBuildReport report = validator.validate(workspace, metadataAdapter);
        DiagnosticReport diagnostics = diagnosticAnalyzer.analyze(
                "Post-Fix Static Validation", "", workspace, metadataAdapter);
        if (report.isPassed()) {
            return new FixVerificationState.Result(
                    FixVerificationState.STATIC_VALIDATED,
                    FixVerificationState.STATIC_VALIDATED.getDefaultHeadline(),
                    report.formatSummary(),
                    diagnostics,
                    null
            );
        }
        return new FixVerificationState.Result(
                FixVerificationState.VALIDATION_FAILED,
                FixVerificationState.VALIDATION_FAILED.getDefaultHeadline(),
                report.formatSummary(),
                diagnostics,
                null
        );
    }

    @NonNull
    public FixVerificationState.Result evaluateBuildOutcome(
            @NonNull BuildRecord record,
            @Nullable ProjectWorkspace workspace,
            @Nullable ProjectContextScanner.MetadataAdapter metadataAdapter) {
        if (record.getStatus() == BuildStatus.SUCCESS) {
            return new FixVerificationState.Result(
                    FixVerificationState.BUILD_VERIFIED,
                    FixVerificationState.BUILD_VERIFIED.getDefaultHeadline(),
                    record.getSummaryMessage() + "\nOutput: " + record.getOutputPath(),
                    null,
                    record
            );
        }
        String logSource = !record.getLogSnippet().isEmpty()
                ? record.getLogSnippet()
                : record.getSummaryMessage();
        DiagnosticReport diagnostics = diagnosticAnalyzer.analyze(
                "Rebuild Verification Failure", logSource, workspace, metadataAdapter);
        String headline = record.getStatus() == BuildStatus.CANCELLED
                ? "Rebuild cancelled — fix remains unverified"
                : FixVerificationState.BUILD_STILL_FAILING.getDefaultHeadline();
        FixVerificationState state = record.getStatus() == BuildStatus.CANCELLED
                ? FixVerificationState.APPLIED_UNVERIFIED
                : FixVerificationState.BUILD_STILL_FAILING;
        return new FixVerificationState.Result(
                state,
                headline,
                diagnostics.formatHumanSummary(),
                diagnostics,
                record
        );
    }
}
