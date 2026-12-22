package pro.sketchware.ai.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Explicit verification lifecycle ensuring a fix is never claimed to work
 * until static validation and/or ProjectBuilder compilation succeeds.
 */
public enum FixVerificationState {
    NONE("No fix applied yet"),
    APPLIED_UNVERIFIED("Fix applied — awaiting validation or build"),
    STATIC_VALIDATED("Static pre-build check passed (APK rebuild not run yet)"),
    VALIDATION_FAILED("Static validation failed — unresolved issues remain"),
    BUILD_VERIFIED("Verified: APK/AAB compiled cleanly"),
    BUILD_STILL_FAILING("Rebuild failed — new or remaining compiler errors found");

    private final String defaultHeadline;

    FixVerificationState(@NonNull String defaultHeadline) {
        this.defaultHeadline = defaultHeadline;
    }

    @NonNull
    public String getDefaultHeadline() {
        return defaultHeadline;
    }

    public boolean isPassing() {
        return this == STATIC_VALIDATED || this == BUILD_VERIFIED;
    }

    public static final class Result {
        private final FixVerificationState state;
        private final String headline;
        private final String details;
        @Nullable
        private final DiagnosticReport latestDiagnostics;
        @Nullable
        private final BuildRecord buildRecord;

        public Result(@NonNull FixVerificationState state,
                      @NonNull String headline,
                      @NonNull String details,
                      @Nullable DiagnosticReport latestDiagnostics,
                      @Nullable BuildRecord buildRecord) {
            this.state = state;
            this.headline = headline;
            this.details = details;
            this.latestDiagnostics = latestDiagnostics;
            this.buildRecord = buildRecord;
        }

        @NonNull
        public FixVerificationState getState() {
            return state;
        }

        @NonNull
        public String getHeadline() {
            return headline;
        }

        @NonNull
        public String getDetails() {
            return details;
        }

        @Nullable
        public DiagnosticReport getLatestDiagnostics() {
            return latestDiagnostics;
        }

        @Nullable
        public BuildRecord getBuildRecord() {
            return buildRecord;
        }
    }
}
