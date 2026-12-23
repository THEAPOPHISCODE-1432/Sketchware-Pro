package pro.sketchware.ai.ui;

import android.content.Context;
import android.os.Handler;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

import a.a.a.MapUtils;
import a.a.a.lC;
import pro.sketchware.R;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSection;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.ProviderModelInfo;
import pro.sketchware.ai.providers.AIProviderManager;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.security.KeystoreSecretStore;
import pro.sketchware.ai.security.SecureCredentialStore;
import pro.sketchware.utility.SketchwareUtil;

/**
 * Shared UI utilities for AI Studio fragments (provider validation & Sketchware project picker).
 */
public final class AiUiSupport {

    public interface OnProjectPickedListener {
        void onProjectPicked(@NonNull String scId);
    }

    public interface OnFallbackConfirmedListener {
        void onFallbackConfirmed(@NonNull AiProviderConfig fallbackProvider);
    }

    public interface OnAlternateModelConfirmedListener {
        void onAlternateModelConfirmed(@NonNull ProviderModelInfo alternateModel);
    }

    private AiUiSupport() {
    }

    @Nullable
    public static AiProviderConfig requireConfiguredProvider(@NonNull Fragment fragment,
                                                             @NonNull AiProviderRepository repository) {
        AiProviderConfig active = repository.getActiveProvider();
        if (active == null) {
            SketchwareUtil.toastError(fragment.getString(R.string.ai_chat_no_provider_banner));
            if (fragment.getActivity() instanceof AiStudioActivity studio) {
                studio.navigateToSection(AiStudioSection.AI_PROVIDERS);
            }
            return null;
        }
        if (active.getAuthType().requiresSecret()) {
            SecureCredentialStore credStore =
                    new SecureCredentialStore(new KeystoreSecretStore(fragment.requireContext()));
            if (!credStore.hasAnyCredential(active.getId())) {
                SketchwareUtil.toastError(fragment.getString(
                        R.string.ai_chat_missing_key_error, active.getName()));
                if (fragment.getActivity() instanceof AiStudioActivity studio) {
                    studio.navigateToSection(AiStudioSection.AI_PROVIDERS);
                }
                return null;
            }
        }
        return active;
    }

    @Nullable
    public static AiProviderConfig requireReadyProvider(@NonNull Fragment fragment,
                                                        @NonNull AIProviderManager manager) {
        AiProviderConfig active = manager.getActiveOrSelectedProvider();
        if (active == null) {
            SketchwareUtil.toastError(fragment.getString(R.string.ai_chat_no_provider_banner));
            if (fragment.getActivity() instanceof AiStudioActivity studio) {
                studio.navigateToSection(AiStudioSection.AI_PROVIDERS);
            }
            return null;
        }
        if (active.getAuthType().requiresSecret()
                && !manager.getCredentialStore().hasAnyCredential(active.getId())) {
            SketchwareUtil.toastError(fragment.getString(
                    R.string.ai_chat_missing_key_error, active.getName()));
            if (fragment.getActivity() instanceof AiStudioActivity studio) {
                studio.navigateToSection(AiStudioSection.AI_PROVIDERS);
            }
            return null;
        }
        return active;
    }

    public static boolean maybePromptFallback(@NonNull Fragment fragment,
                                              @NonNull AIProviderManager manager,
                                              @NonNull AiProviderConfig failedPrimary,
                                              @NonNull String errorMessage,
                                              @NonNull OnFallbackConfirmedListener listener) {
        return maybePromptFallbackOrAlternateModel(
                fragment, manager, failedPrimary, failedPrimary.getModelId(),
                errorMessage, 0, listener, null);
    }

    public static boolean maybePromptFallbackOrAlternateModel(@NonNull Fragment fragment,
                                                              @NonNull AIProviderManager manager,
                                                              @NonNull AiProviderConfig failedPrimary,
                                                              @Nullable String failedModelId,
                                                              @NonNull String errorMessage,
                                                              int httpCode,
                                                              @NonNull OnFallbackConfirmedListener fallbackListener,
                                                              @Nullable OnAlternateModelConfirmedListener alternateModelListener) {
        if (!fragment.isAdded()) return false;
        AiStudioSettings settings = manager.getRepository().getSettings();
        AiProviderConfig fallback = manager.findAuthorizedFallback(failedPrimary);
        if (fallback != null) {
            if (!settings.isRequireFallbackConfirmation()) {
                fallbackListener.onFallbackConfirmed(fallback);
                return true;
            }
            new MaterialAlertDialogBuilder(fragment.requireContext())
                    .setTitle(R.string.ai_accounts_fallback_title)
                    .setMessage(fragment.getString(
                            R.string.ai_accounts_fallback_msg,
                            failedPrimary.getName(),
                            errorMessage,
                            fallback.getName()))
                    .setNegativeButton(R.string.common_word_cancel, null)
                    .setPositiveButton(R.string.ai_accounts_fallback_confirm, (d, w) -> {
                        if (fragment.isAdded()) {
                            fallbackListener.onFallbackConfirmed(fallback);
                        }
                    })
                    .show();
            return true;
        }
        if (alternateModelListener != null && isTransientOverloadError(errorMessage, httpCode)) {
            ProviderModelInfo alt = manager.getModelRegistry().findAlternateModel(failedPrimary, failedModelId);
            if (alt != null) {
                String currentLabel = failedModelId != null && !failedModelId.trim().isEmpty()
                        ? failedModelId.trim()
                        : failedPrimary.getModelId();
                new MaterialAlertDialogBuilder(fragment.requireContext())
                        .setTitle(R.string.ai_accounts_alt_model_title)
                        .setMessage(fragment.getString(
                                R.string.ai_accounts_alt_model_msg,
                                currentLabel,
                                failedPrimary.getName(),
                                errorMessage,
                                alt.getId()))
                        .setNegativeButton(R.string.common_word_cancel, null)
                        .setPositiveButton(fragment.getString(R.string.ai_accounts_alt_model_confirm, alt.getId()),
                                (d, w) -> {
                                    if (fragment.isAdded()) {
                                        alternateModelListener.onAlternateModelConfirmed(alt);
                                    }
                                })
                        .show();
                return true;
            }
        }
        return false;
    }

    public static boolean isTransientOverloadError(@Nullable String errorMessage, int httpCode) {
        if (httpCode == 429 || httpCode == 502 || httpCode == 503 || httpCode == 504 || httpCode == 529) {
            return true;
        }
        if (errorMessage == null) return false;
        String lower = errorMessage.toLowerCase(Locale.ROOT);
        return lower.contains("http 503")
                || lower.contains("http 429")
                || lower.contains("http 529")
                || lower.contains("high demand")
                || lower.contains("temporarily unavailable")
                || lower.contains("overloaded");
    }

    public static void showProjectPicker(@NonNull Fragment fragment,
                                         @NonNull ExecutorService backgroundExecutor,
                                         @NonNull Handler mainHandler,
                                         @Nullable String currentProjectId,
                                         @NonNull OnProjectPickedListener listener) {
        Context context = fragment.requireContext();
        backgroundExecutor.execute(() -> {
            ArrayList<HashMap<String, Object>> projects = lC.a();
            projects.sort((a, b) -> {
                try {
                    return Integer.compare(
                            Integer.parseInt(MapUtils.c(b, "sc_id")),
                            Integer.parseInt(MapUtils.c(a, "sc_id")));
                } catch (NumberFormatException e) {
                    return MapUtils.c(b, "sc_id").compareTo(MapUtils.c(a, "sc_id"));
                }
            });
            mainHandler.post(() -> {
                if (!fragment.isAdded()) return;
                if (projects.isEmpty()) {
                    new MaterialAlertDialogBuilder(context)
                            .setTitle(R.string.ai_editor_pick_project_title)
                            .setMessage(R.string.ai_editor_no_projects_found)
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                    return;
                }
                String[] labels = new String[projects.size()];
                String[] ids = new String[projects.size()];
                int checked = -1;
                for (int i = 0; i < projects.size(); i++) {
                    HashMap<String, Object> item = projects.get(i);
                    String id = MapUtils.c(item, "sc_id");
                    String app = MapUtils.c(item, "my_app_name");
                    String pkg = MapUtils.c(item, "my_sc_pkg_name");
                    ids[i] = id;
                    labels[i] = "#" + id + " · " + (app.isEmpty() ? "Untitled" : app)
                            + (pkg.isEmpty() ? "" : " (" + pkg + ")");
                    if (id.equals(currentProjectId)) {
                        checked = i;
                    }
                }
                new MaterialAlertDialogBuilder(context)
                        .setTitle(R.string.ai_editor_pick_project_title)
                        .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                            String picked = ids[which];
                            if (fragment.getActivity() instanceof AiStudioActivity studio) {
                                studio.setActiveProjectId(picked);
                            }
                            listener.onProjectPicked(picked);
                            dialog.dismiss();
                        })
                        .setNegativeButton(R.string.ai_chat_cancel, null)
                        .show();
            });
        });
    }
}
