package pro.sketchware.ai.feature;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.besome.sketch.beans.ProjectLibraryBean;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import a.a.a.jC;
import pro.sketchware.ai.generator.AppGenerationParser;
import pro.sketchware.ai.model.ProjectContextSnapshot;
import pro.sketchware.ai.project.AiFileEditParser;

/**
 * Audits Sketchware project compatibility before generating custom features and validates
 * generated feature blueprints for permissions, manifest registration, and secret hygiene.
 */
public final class FeatureCompatibilityAnalyzer {

    public static final class LibraryStatus {
        public final boolean firebaseEnabled;
        public final boolean appCompatEnabled;

        public LibraryStatus(boolean firebaseEnabled, boolean appCompatEnabled) {
            this.firebaseEnabled = firebaseEnabled;
            this.appCompatEnabled = appCompatEnabled;
        }
    }

    public static final class CompatibilityReport {
        public final List<String> infoNotes;
        public final List<String> warnings;

        public CompatibilityReport(@NonNull List<String> infoNotes, @NonNull List<String> warnings) {
            this.infoNotes = infoNotes;
            this.warnings = warnings;
        }

        public boolean hasWarnings() {
            return !warnings.isEmpty();
        }
    }

    private FeatureCompatibilityAnalyzer() {
    }

    @NonNull
    public static LibraryStatus readSketchwareLibraryStatus(@Nullable String scId) {
        if (scId == null || scId.trim().isEmpty()) {
            return new LibraryStatus(false, false);
        }
        try {
            var libMgr = jC.c(scId.trim(), false);
            if (libMgr == null) {
                return new LibraryStatus(false, false);
            }
            boolean fb = ProjectLibraryBean.LIB_USE_Y.equals(libMgr.d().useYn);
            boolean compat = ProjectLibraryBean.LIB_USE_Y.equals(libMgr.c().useYn);
            return new LibraryStatus(fb, compat);
        } catch (Throwable ignored) {
            return new LibraryStatus(false, false);
        }
    }

    @NonNull
    public static CompatibilityReport analyzePreGeneration(
            @NonNull FeatureTemplateRegistry.FeatureSpec feature,
            @Nullable ProjectContextSnapshot snapshot,
            @NonNull LibraryStatus libraryStatus) {
        List<String> info = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        if (snapshot == null) {
            warnings.add("No project selected yet; select a target Sketchware project to audit existing files and apply feature files.");
            return new CompatibilityReport(info, warnings);
        }

        info.add("Target: #" + snapshot.getProjectId()
                + " (" + (snapshot.getPackageName().isEmpty() ? "no package set" : snapshot.getPackageName()) + ")");
        info.add("SDK targetSdk=" + snapshot.getTargetSdk() + ", existing activities="
                + snapshot.getActivities().size() + ", local libs=" + snapshot.getLibraries().size());

        if (feature.requiresFirebaseHint && !libraryStatus.firebaseEnabled) {
            warnings.add("Sketchware Library Manager does not show Firebase enabled yet; configure Firebase App ID / API Key before compiling.");
        }
        if (feature.securitySensitiveBackendNote) {
            warnings.add("Security guardrail: Client code must integrate via ephemeral HTTPS server tokens; never hardcode merchant secret keys.");
        }
        for (String perm : feature.requiredPermissions) {
            if (!snapshot.getPermissions().contains(perm)) {
                info.add("Will request additive manifest permission: " + perm);
            }
        }
        if ("camera_upload".equals(feature.id)) {
            info.add("Remember to include FileProvider configuration in AndroidManifest if capturing full-resolution camera files.");
        }
        return new CompatibilityReport(info, warnings);
    }

    @NonNull
    public static CompatibilityReport auditGeneratedBlueprint(
            @NonNull FeatureTemplateRegistry.FeatureSpec feature,
            @NonNull AppGenerationParser.ParsedAppBlueprint blueprint) {
        List<String> info = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        for (String reqPerm : feature.requiredPermissions) {
            boolean found = blueprint.permissions.contains(reqPerm);
            if (!found) {
                for (AiFileEditParser.AiEditSpec spec : blueprint.fileSpecs) {
                    if ("permission".equals(spec.path) && spec.content.contains(reqPerm)) {
                        found = true;
                        break;
                    }
                }
            }
            if (!found) {
                warnings.add("Generated blueprint did not explicitly include recommended permission: " + reqPerm);
            }
        }

        for (AiFileEditParser.AiEditSpec spec : blueprint.fileSpecs) {
            String lowerContent = spec.content.toLowerCase(Locale.ROOT);
            if (lowerContent.contains("sk_live_") || lowerContent.contains("rk_live_")
                    || lowerContent.contains("todo")) {
                warnings.add("Review `" + spec.path + "` for placeholder TODOs or live-key literals before approving.");
            }
        }

        info.add("Blueprint proposes " + blueprint.fileSpecs.size() + " file update(s).");
        return new CompatibilityReport(info, warnings);
    }
}
