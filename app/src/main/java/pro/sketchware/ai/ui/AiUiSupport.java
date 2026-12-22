package pro.sketchware.ai.ui;

import android.content.Context;
import android.os.Handler;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;

import a.a.a.MapUtils;
import a.a.a.lC;
import pro.sketchware.R;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSection;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.utility.SketchwareUtil;

/**
 * Shared UI utilities for AI Studio fragments (provider validation & Sketchware project picker).
 */
public final class AiUiSupport {

    public interface OnProjectPickedListener {
        void onProjectPicked(@NonNull String scId);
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
            String key = repository.getApiKey(active.getId());
            if (key == null || key.trim().isEmpty()) {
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
