package pro.sketchware.ai.feature;

import androidx.annotation.NonNull;

import java.util.List;

/**
 * Catalog of supported custom Android features with integration blueprints and compatibility checks.
 */
public final class FeatureTemplateRegistry {

    public static final class FeatureSpec {
        public final String id;
        public final String label;
        public final String defaultPrompt;
        public final List<String> requiredPermissions;
        public final boolean requiresFirebaseHint;
        public final boolean securitySensitiveBackendNote;
        public final String integrationGuidance;

        public FeatureSpec(@NonNull String id,
                           @NonNull String label,
                           @NonNull String defaultPrompt,
                           @NonNull List<String> requiredPermissions,
                           boolean requiresFirebaseHint,
                           boolean securitySensitiveBackendNote,
                           @NonNull String integrationGuidance) {
            this.id = id;
            this.label = label;
            this.defaultPrompt = defaultPrompt;
            this.requiredPermissions = requiredPermissions;
            this.requiresFirebaseHint = requiresFirebaseHint;
            this.securitySensitiveBackendNote = securitySensitiveBackendNote;
            this.integrationGuidance = integrationGuidance;
        }
    }

    private static final List<FeatureSpec> FEATURES = List.of(
            new FeatureSpec(
                    "firebase_auth",
                    "Firebase Auth",
                    "Add Firebase email/password authentication with LoginActivity, RegisterActivity, session persistence, input validation, and clean AuthRepository.",
                    List.of("android.permission.INTERNET"),
                    true,
                    false,
                    "Verify Firebase is enabled in Sketchware Library Manager before compiling FirebaseAuth imports."
            ),
            new FeatureSpec(
                    "google_signin",
                    "Google Sign-In",
                    "Add Google Sign-In flow with AuthHelper, account profile card, sign-out support, and clear error states.",
                    List.of("android.permission.INTERNET"),
                    true,
                    false,
                    "Ensure Play Services Auth / Firebase Google Auth configuration and SHA-1 fingerprint are configured."
            ),
            new FeatureSpec(
                    "bottom_navigation",
                    "Bottom Navigation",
                    "Add a Material 3 BottomNavigationView architecture with menu XML, Navigation host container, and 3 switched Fragment views.",
                    List.of(),
                    false,
                    false,
                    "Update layout XML with BottomNavigationView + menu resource under files/resource/menu/."
            ),
            new FeatureSpec(
                    "camera_upload",
                    "Camera & Upload",
                    "Add camera capture and gallery image picker with ActivityResultContracts, FileProvider XML path, runtime permission helper, and HTTPS multipart upload client.",
                    List.of("android.permission.CAMERA"),
                    false,
                    false,
                    "Register FileProvider metadata under Injection/androidmanifest/ if using camera image URIs."
            ),
            new FeatureSpec(
                    "notifications",
                    "Notifications",
                    "Add an advanced notification manager with Android 8+ NotificationChannels, Android 13+ POST_NOTIFICATIONS runtime guard, pending intent actions, and BroadcastReceiver handler.",
                    List.of("android.permission.POST_NOTIFICATIONS"),
                    false,
                    false,
                    "POST_NOTIFICATIONS requires Android 13+ runtime permission request when targetSdk >= 33."
            ),
            new FeatureSpec(
                    "offline_database",
                    "Offline DB",
                    "Add a complete SQLiteOpenHelper database, DAO repository, entity model, and reactive load/insert/update/delete UI integration.",
                    List.of(),
                    false,
                    false,
                    "Uses built-in android.database.sqlite APIs with background executor execution."
            ),
            new FeatureSpec(
                    "animated_splash",
                    "Animated Splash",
                    "Add an animated Material 3 SplashActivity with scale/fade ValueAnimator entrance, branded gradient background drawable, and smooth handoff to MainActivity.",
                    List.of(),
                    false,
                    false,
                    "If setting SplashActivity as launcher, configure Injection/androidmanifest/activity_launcher.txt carefully."
            ),
            new FeatureSpec(
                    "settings_screen",
                    "Settings Screen",
                    "Add a Material 3 SettingsActivity with dark mode toggle, notification switches, SharedPreferences repository, app version card, and cache clear.",
                    List.of(),
                    false,
                    false,
                    "Register SettingsActivity in custom activities list (`java`)."
            ),
            new FeatureSpec(
                    "in_app_update",
                    "In-App Update",
                    "Add a configurable HTTPS update checker comparing PackageInfo versionCode against a remote version manifest JSON and presenting a Material 3 update prompt dialog.",
                    List.of("android.permission.INTERNET"),
                    false,
                    false,
                    "Check remote JSON over HTTPS and verify APK download URLs before launching installer."
            ),
            new FeatureSpec(
                    "api_integration",
                    "API Integration",
                    "Add an OkHttp + Gson REST API service class with HTTPS enforcement, typed response models, retry backoff, and ViewModel/callback state mapping.",
                    List.of("android.permission.INTERNET"),
                    false,
                    false,
                    "Declare HTTPS endpoints and avoid blocking the Android main thread."
            ),
            new FeatureSpec(
                    "payment_gateway",
                    "Payment Gateway",
                    "Add a checkout summary UI and PaymentClient integrating via backend tokenization session URL (without embedding secret merchant keys in APK).",
                    List.of("android.permission.INTERNET"),
                    false,
                    true,
                    "Security: NEVER store secret payment keys in Android client code; fetch ephemeral checkout tokens from your HTTPS backend."
            ),
            new FeatureSpec(
                    "multilingual",
                    "Multilingual Selector",
                    "Add an in-app multilingual language selector with LocaleHelper, localized strings.xml bundles (en, es, hi, fr), and AppCompat/Resources locale switcher.",
                    List.of(),
                    false,
                    false,
                    "Keep values/strings.xml synchronized with localized values-<lang>/strings.xml keys."
            )
    );

    private FeatureTemplateRegistry() {
    }

    @NonNull
    public static List<FeatureSpec> getFeatures() {
        return FEATURES;
    }

    @NonNull
    public static FeatureSpec findByIdOrDefault(@NonNull String featureId) {
        for (FeatureSpec spec : FEATURES) {
            if (spec.id.equals(featureId)) {
                return spec;
            }
        }
        return FEATURES.get(0);
    }
}
