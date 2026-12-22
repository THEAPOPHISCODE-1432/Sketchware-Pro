package pro.sketchware.ai.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import pro.sketchware.R;
import pro.sketchware.ai.build.BuildHistoryRepository;
import pro.sketchware.ai.build.HeadlessBuildRunner;
import pro.sketchware.ai.build.PreBuildValidator;
import pro.sketchware.ai.build.ProjectVersionManager;
import pro.sketchware.ai.build.SigningConfigRepository;
import pro.sketchware.ai.debug.LogDiagnosticAnalyzer;
import pro.sketchware.ai.model.AiStudioSection;
import pro.sketchware.ai.model.BuildRecord;
import pro.sketchware.ai.model.BuildStatus;
import pro.sketchware.ai.model.BuildType;
import pro.sketchware.ai.model.DiagnosticReport;
import pro.sketchware.ai.model.PreBuildReport;
import pro.sketchware.ai.model.SigningConfig;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;
import pro.sketchware.databinding.FragmentAiBuildManagerBinding;
import pro.sketchware.databinding.ItemBuildHistoryBinding;
import pro.sketchware.utility.SketchwareUtil;
import pro.sketchware.utility.ThemeUtils;

/**
 * Integrated Build Manager wrapping Sketchware Pro's existing {@link a.a.a.ProjectBuilder}
 * toolchain for Debug APK, Release APK, and AAB builds, pre-build diagnostics, Keystore-backed
 * release signing config, version control, package installer launch, and build history.
 */
public class AiBuildManagerFragment extends Fragment {

    private static final String ARG_PROJECT_ID = "project_id";
    private static final String STATE_PROJECT_ID = "state_project_id";
    private static final String STATE_BUILD_TYPE = "state_build_type";

    private FragmentAiBuildManagerBinding binding;
    @Nullable
    private String activeProjectId;
    private BuildType selectedBuildType = BuildType.DEBUG_APK;
    @Nullable
    private String latestOutputFilePath;
    @Nullable
    private String latestFailedBuildLog;
    @Nullable
    private HeadlessBuildRunner.BuildExecutionHandle activeBuildHandle;
    private boolean buildRunning = false;

    private BuildHistoryRepository historyRepository;
    private SigningConfigRepository signingRepository;
    private final ProjectVersionManager versionManager = new ProjectVersionManager();
    private final PreBuildValidator preBuildValidator = new PreBuildValidator();
    private final LogDiagnosticAnalyzer diagnosticAnalyzer = new LogDiagnosticAnalyzer();
    private final HeadlessBuildRunner buildRunner = new HeadlessBuildRunner();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final StringBuilder liveLogBuffer = new StringBuilder();
    private HistoryAdapter historyAdapter;

    public static AiBuildManagerFragment newInstance(@Nullable String projectId) {
        AiBuildManagerFragment fragment = new AiBuildManagerFragment();
        Bundle args = new Bundle();
        if (projectId != null && !projectId.trim().isEmpty()) {
            args.putString(ARG_PROJECT_ID, projectId.trim());
        }
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentAiBuildManagerBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Context appCtx = requireContext().getApplicationContext();
        historyRepository = new BuildHistoryRepository(appCtx);
        signingRepository = new SigningConfigRepository(appCtx);

        Bundle args = getArguments();
        activeProjectId = args != null ? args.getString(ARG_PROJECT_ID) : null;
        if (savedInstanceState != null) {
            activeProjectId = savedInstanceState.getString(STATE_PROJECT_ID, activeProjectId);
            String typeName = savedInstanceState.getString(STATE_BUILD_TYPE);
            if (typeName != null) {
                try {
                    selectedBuildType = BuildType.valueOf(typeName);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }

        historyAdapter = new HistoryAdapter();
        binding.buildHistoryRecycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.buildHistoryRecycler.setAdapter(historyAdapter);

        boolean aabReady = HeadlessBuildRunner.isAabToolchainAvailable();
        binding.chipBuildAabStatus.setText(aabReady
                ? R.string.ai_build_aab_available : R.string.ai_build_aab_unavailable);
        binding.btnTypeAab.setEnabled(aabReady);

        setupListeners();
        binding.buildTypeToggle.check(toggleIdFor(selectedBuildType));
        refreshProjectUi();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (activeProjectId != null) {
            outState.putString(STATE_PROJECT_ID, activeProjectId);
        }
        outState.putString(STATE_BUILD_TYPE, selectedBuildType.name());
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        if (activeBuildHandle != null) {
            activeBuildHandle.cancel();
        }
        executor.shutdownNow();
        super.onDestroy();
    }

    private void setupListeners() {
        binding.chipBuildProject.setOnClickListener(v -> {
            if (buildRunning) return;
            AiUiSupport.showProjectPicker(this, executor, mainHandler, activeProjectId, scId -> {
                activeProjectId = scId;
                latestOutputFilePath = null;
                refreshProjectUi();
            });
        });

        binding.buildTypeToggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            if (checkedId == binding.btnTypeRelease.getId()) {
                selectedBuildType = BuildType.RELEASE_APK;
            } else if (checkedId == binding.btnTypeAab.getId()) {
                selectedBuildType = BuildType.APP_BUNDLE;
            } else {
                selectedBuildType = BuildType.DEBUG_APK;
            }
            refreshExistingArtifacts();
        });

        binding.chipBuildSigning.setOnClickListener(v -> {
            if (!buildRunning) showSigningConfigDialog();
        });

        binding.btnBumpVersion.setOnClickListener(v -> {
            if (activeProjectId == null || buildRunning) return;
            int currentCode = parseIntOrDefault(textOf(binding.inputVerCode), 1);
            binding.inputVerCode.setText(String.valueOf(currentCode + 1));
        });

        binding.btnSaveVersion.setOnClickListener(v -> saveProjectVersion());
        binding.btnPrebuildValidate.setOnClickListener(v -> runPreBuildValidation());
        binding.btnStartBuild.setOnClickListener(v -> launchBuild(false));
        binding.btnCleanRebuild.setOnClickListener(v -> launchBuild(true));
        binding.btnCancelBuild.setOnClickListener(v -> {
            if (activeBuildHandle != null) {
                activeBuildHandle.cancel();
                SketchwareUtil.toast("Cancelling build after active compiler step...");
            }
        });

        binding.btnInstallApk.setOnClickListener(v -> installLatestApk());
        binding.btnCopyOutputPath.setOnClickListener(v -> {
            if (latestOutputFilePath == null || latestOutputFilePath.isEmpty()) return;
            ClipboardManager cm = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("build_output_path", latestOutputFilePath));
                SketchwareUtil.toast(getString(R.string.ai_chat_copied));
            }
        });
        binding.btnAnalyzeBuildError.setOnClickListener(v -> {
            if (activeProjectId != null && getActivity() instanceof AiStudioActivity studio) {
                studio.openDebuggerForProject(activeProjectId, latestFailedBuildLog);
            }
        });
        binding.btnClearBuildHistory.setOnClickListener(v -> {
            if (activeProjectId == null || buildRunning) return;
            historyRepository.clearHistory(activeProjectId);
            refreshHistoryList();
        });
    }

    private void refreshProjectUi() {
        if (binding == null) return;
        boolean hasProject = activeProjectId != null && !activeProjectId.isEmpty();
        binding.chipBuildProject.setText(hasProject
                ? getString(R.string.ai_studio_project_workspace, activeProjectId)
                : getString(R.string.ai_editor_select_project));

        binding.btnSaveVersion.setEnabled(hasProject && !buildRunning);
        binding.btnBumpVersion.setEnabled(hasProject && !buildRunning);
        binding.btnPrebuildValidate.setEnabled(hasProject && !buildRunning);
        binding.btnStartBuild.setEnabled(hasProject && !buildRunning);
        binding.btnCleanRebuild.setEnabled(hasProject && !buildRunning);

        refreshSigningSummary();
        if (!hasProject) {
            binding.inputVerCode.setText("");
            binding.inputVerName.setText("");
            binding.buildOutputCard.setVisibility(View.GONE);
            historyAdapter.submit(List.of());
            binding.buildHistoryEmpty.setVisibility(View.VISIBLE);
            return;
        }

        final String scId = activeProjectId;
        executor.execute(() -> {
            ProjectVersionManager.VersionInfo ver = versionManager.readVersion(scId);
            mainHandler.post(() -> {
                if (binding == null || !isAdded()) return;
                binding.inputVerCode.setText(String.valueOf(ver.versionCode));
                binding.inputVerName.setText(ver.versionName);
            });
        });

        refreshHistoryList();
        refreshExistingArtifacts();
    }

    private void refreshSigningSummary() {
        if (binding == null) return;
        String id = activeProjectId != null ? activeProjectId : "";
        SigningConfig cfg = signingRepository.getConfig(id, HeadlessBuildRunner.getDefaultReleaseKeystorePath());
        String summary;
        if (cfg.hasCustomKeystoreConfigured()) {
            boolean hasPw = signingRepository.hasPasswordsSaved(id);
            summary = "Release Signing: " + new File(cfg.getKeystorePath()).getName()
                    + " (alias: " + cfg.getAliasName()
                    + (hasPw ? ", passwords saved in Keystore)" : ", passwords needed)")
                    + (cfg.isUseTestkeyFallback() ? " · testkey fallback ON" : "");
        } else {
            summary = cfg.isUseTestkeyFallback()
                    ? "Release Signing: Testkey fallback enabled (Debug builds always use testkey)"
                    : "Release Signing: Not configured";
        }
        binding.buildSigningSummary.setText(summary);
    }

    private void refreshHistoryList() {
        if (binding == null || activeProjectId == null) return;
        final String scId = activeProjectId;
        executor.execute(() -> {
            List<BuildRecord> records = historyRepository.listBuilds(scId);
            mainHandler.post(() -> {
                if (binding == null || !isAdded()) return;
                binding.buildHistoryEmpty.setVisibility(records.isEmpty() ? View.VISIBLE : View.GONE);
                historyAdapter.submit(records);
            });
        });
    }

    private void refreshExistingArtifacts() {
        if (binding == null || activeProjectId == null || activeProjectId.isEmpty() || buildRunning) return;
        final String scId = activeProjectId;
        final Context appCtx = requireContext().getApplicationContext();
        executor.execute(() -> {
            HeadlessBuildRunner.ArtifactLocations locs =
                    HeadlessBuildRunner.locateExistingArtifacts(appCtx, scId);
            File match = switch (selectedBuildType) {
                case DEBUG_APK -> locs.debugApk;
                case RELEASE_APK -> locs.releaseApk;
                case APP_BUNDLE -> locs.appBundle;
            };
            mainHandler.post(() -> {
                if (binding == null || !isAdded() || buildRunning) return;
                if (match != null) {
                    latestOutputFilePath = match.getAbsolutePath();
                    showSuccessOutputCard(match.getAbsolutePath(),
                            selectedBuildType.getDisplayName() + " ready (" + (match.length() / 1024) + " KB)");
                } else {
                    binding.buildOutputCard.setVisibility(View.GONE);
                }
            });
        });
    }

    private void saveProjectVersion() {
        if (activeProjectId == null || binding == null || buildRunning) return;
        int code = parseIntOrDefault(textOf(binding.inputVerCode), -1);
        String name = textOf(binding.inputVerName);
        final String scId = activeProjectId;
        executor.execute(() -> {
            try {
                ProjectVersionManager.VersionInfo saved = versionManager.updateVersion(scId, code, name);
                mainHandler.post(() -> {
                    if (!isAdded()) return;
                    SketchwareUtil.toast(getString(
                            R.string.ai_build_version_saved, saved.versionName, saved.versionCode));
                });
            } catch (Exception e) {
                mainHandler.post(() -> SketchwareUtil.toastError(
                        e.getMessage() != null ? e.getMessage() : "Unable to update version"));
            }
        });
    }

    private void runPreBuildValidation() {
        if (activeProjectId == null || binding == null || buildRunning) return;
        final ProjectWorkspace ws = ProjectWorkspace.forSketchwareProject(activeProjectId);
        executor.execute(() -> {
            PreBuildReport report = preBuildValidator.validate(
                    ws, new ProjectContextScanner.DefaultSketchwareMetadataAdapter());
            mainHandler.post(() -> {
                if (binding == null || !isAdded()) return;
                binding.buildLogsCard.setVisibility(View.VISIBLE);
                binding.buildLogsText.setText(report.formatSummary());
                if (report.isPassed()) {
                    SketchwareUtil.toast("Pre-build check passed (" + report.getCheckedFilesCount() + " files)");
                } else {
                    SketchwareUtil.toastError("Pre-build check found " + report.getErrors().size() + " error(s)");
                }
            });
        });
    }

    private void launchBuild(boolean cleanRebuild) {
        if (activeProjectId == null || activeProjectId.isEmpty() || buildRunning) return;
        final String scId = activeProjectId;
        final BuildType buildType = selectedBuildType;
        final Context appCtx = requireContext().getApplicationContext();

        liveLogBuffer.setLength(0);
        latestOutputFilePath = null;
        buildRunning = true;
        binding.buildProgressPanel.setVisibility(View.VISIBLE);
        binding.buildProgressBar.setProgress(0);
        binding.buildProgressLabel.setText("Preparing " + buildType.getDisplayName() + " build...");
        binding.buildLogsCard.setVisibility(View.VISIBLE);
        binding.buildLogsText.setText("");
        binding.buildOutputCard.setVisibility(View.GONE);
        refreshProjectUi();

        activeBuildHandle = buildRunner.startBuild(
                appCtx,
                scId,
                buildType,
                cleanRebuild,
                historyRepository,
                signingRepository,
                new HeadlessBuildRunner.Listener() {
                    @Override
                    public void onProgress(int step, int totalSteps, @NonNull String message) {
                        mainHandler.post(() -> {
                            if (binding == null || !isAdded()) return;
                            binding.buildProgressBar.setProgress(Math.min(step, totalSteps));
                            binding.buildProgressLabel.setText("Step " + step + " / " + totalSteps + ": " + message);
                        });
                    }

                    @Override
                    public void onLog(@NonNull String line) {
                        mainHandler.post(() -> {
                            if (binding == null || !isAdded()) return;
                            if (liveLogBuffer.length() > 0) liveLogBuffer.append('\n');
                            liveLogBuffer.append(line);
                            binding.buildLogsText.setText(liveLogBuffer.toString());
                        });
                    }

                    @Override
                    public void onFinished(@NonNull BuildRecord record) {
                        mainHandler.post(() -> handleBuildFinished(record));
                    }
                }
        );
    }

    private void handleBuildFinished(@NonNull BuildRecord record) {
        buildRunning = false;
        activeBuildHandle = null;
        if (binding == null || !isAdded()) return;
        binding.buildProgressPanel.setVisibility(View.GONE);
        refreshProjectUi();

        if (record.getStatus() == BuildStatus.SUCCESS) {
            latestFailedBuildLog = null;
            latestOutputFilePath = record.getOutputPath();
            showSuccessOutputCard(record.getOutputPath(), record.getSummaryMessage());
            SketchwareUtil.toast(record.getSummaryMessage());
        } else if (record.getStatus() == BuildStatus.FAILED) {
            latestFailedBuildLog = !record.getLogSnippet().isEmpty()
                    ? record.getLogSnippet() : record.getSummaryMessage();
            showFailureOutputCard(record.getSummaryMessage());
            analyzeBuildFailureLocally(record.getProjectId(), latestFailedBuildLog, record.getSummaryMessage());
            SketchwareUtil.toastError("Build failed: " + record.getSummaryMessage());
        } else {
            SketchwareUtil.toast("Build cancelled");
        }
    }

    private void analyzeBuildFailureLocally(@NonNull String scId,
                                            @NonNull String logText,
                                            @NonNull String baseSummary) {
        executor.execute(() -> {
            DiagnosticReport report = diagnosticAnalyzer.analyze(
                    "Build Failure",
                    logText,
                    ProjectWorkspace.forSketchwareProject(scId),
                    new ProjectContextScanner.DefaultSketchwareMetadataAdapter());
            String summaryText = report.hasFindings()
                    ? baseSummary + "\n\nDiagnostics: " + report.formatCategoryBreakdown()
                    : baseSummary;
            mainHandler.post(() -> {
                if (binding != null && isAdded()) {
                    binding.buildOutputPath.setText(summaryText);
                }
            });
        });
    }

    private void showSuccessOutputCard(@NonNull String path, @NonNull String subtitle) {
        if (binding == null) return;
        binding.buildOutputCard.setVisibility(View.VISIBLE);
        binding.buildOutputCard.setCardBackgroundColor(
                ThemeUtils.getColor(binding.buildOutputCard, R.attr.colorCoolGreenContainer));
        int fg = ThemeUtils.getColor(binding.buildOutputCard, R.attr.colorOnCoolGreenContainer);
        binding.buildOutputTitle.setTextColor(fg);
        binding.buildOutputPath.setTextColor(fg);
        binding.buildOutputTitle.setText(subtitle);
        binding.buildOutputPath.setText(path);

        boolean isApk = path.toLowerCase(Locale.ROOT).endsWith(".apk");
        binding.btnInstallApk.setVisibility(isApk ? View.VISIBLE : View.GONE);
        binding.btnCopyOutputPath.setVisibility(View.VISIBLE);
        binding.btnAnalyzeBuildError.setVisibility(View.GONE);
    }

    private void showFailureOutputCard(@NonNull String errorSummary) {
        if (binding == null) return;
        binding.buildOutputCard.setVisibility(View.VISIBLE);
        binding.buildOutputCard.setCardBackgroundColor(
                ThemeUtils.getColor(binding.buildOutputCard, R.attr.colorErrorContainer));
        int fg = ThemeUtils.getColor(binding.buildOutputCard, R.attr.colorOnErrorContainer);
        binding.buildOutputTitle.setTextColor(fg);
        binding.buildOutputPath.setTextColor(fg);
        binding.buildOutputTitle.setText("Build Failed");
        binding.buildOutputPath.setText(errorSummary);

        binding.btnInstallApk.setVisibility(View.GONE);
        binding.btnCopyOutputPath.setVisibility(View.GONE);
        binding.btnAnalyzeBuildError.setVisibility(View.VISIBLE);
    }

    private void installLatestApk() {
        if (latestOutputFilePath == null) return;
        File apkFile = new File(latestOutputFilePath);
        if (!apkFile.isFile() || !apkFile.getName().toLowerCase(Locale.ROOT).endsWith(".apk")) {
            SketchwareUtil.toastError("Built APK file not found on storage");
            return;
        }
        Context appCtx = requireContext().getApplicationContext();
        Uri apkUri = FileProvider.getUriForFile(
                appCtx, appCtx.getPackageName() + ".provider", apkFile);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
        startActivity(intent);
    }

    private void showSigningConfigDialog() {
        String id = activeProjectId != null ? activeProjectId : "";
        SigningConfig current = signingRepository.getConfig(id, HeadlessBuildRunner.getDefaultReleaseKeystorePath());

        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout container = new LinearLayout(requireContext());
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, 0);

        TextInputEditText pathInput = addDialogField(container, getString(R.string.ai_build_keystore_path_hint),
                current.getKeystorePath(), false);
        TextInputEditText aliasInput = addDialogField(container, getString(R.string.ai_build_alias_hint),
                current.getAliasName(), false);
        TextInputEditText storePwInput = addDialogField(container, getString(R.string.ai_build_store_pw_hint),
                "", true);
        TextInputEditText keyPwInput = addDialogField(container, getString(R.string.ai_build_key_pw_hint),
                "", true);
        TextInputEditText algoInput = addDialogField(container, getString(R.string.ai_build_algo_hint),
                current.getSignatureAlgorithm(), false);

        MaterialSwitch fallbackSwitch = new MaterialSwitch(requireContext());
        fallbackSwitch.setText(R.string.ai_build_testkey_fallback);
        fallbackSwitch.setChecked(current.isUseTestkeyFallback());
        container.addView(fallbackSwitch);

        MaterialSwitch clearPwSwitch = new MaterialSwitch(requireContext());
        clearPwSwitch.setText(R.string.ai_build_clear_signing_pw);
        clearPwSwitch.setChecked(false);
        container.addView(clearPwSwitch);

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_build_signing_title)
                .setView(container)
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .setPositiveButton(R.string.ai_chat_apply, (d, w) -> {
                    SigningConfig next = new SigningConfig.Builder()
                            .keystorePath(textOf(pathInput))
                            .aliasName(textOf(aliasInput))
                            .signatureAlgorithm(textOf(algoInput))
                            .useTestkeyFallback(fallbackSwitch.isChecked())
                            .build();
                    try {
                        signingRepository.saveConfig(
                                id,
                                next,
                                textOf(storePwInput),
                                textOf(keyPwInput),
                                clearPwSwitch.isChecked()
                        );
                        refreshSigningSummary();
                        SketchwareUtil.toast("Signing configuration saved");
                    } catch (IllegalArgumentException e) {
                        SketchwareUtil.toastError(e.getMessage() != null ? e.getMessage() : "Invalid signing config");
                    }
                })
                .show();
    }

    private TextInputEditText addDialogField(LinearLayout parent,
                                             String hint,
                                             String initialValue,
                                             boolean password) {
        TextInputLayout til = new TextInputLayout(requireContext());
        til.setHint(hint);
        TextInputEditText et = new TextInputEditText(requireContext());
        et.setSingleLine(true);
        et.setText(initialValue);
        if (password) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        til.addView(et);
        parent.addView(til);
        return et;
    }

    private int toggleIdFor(BuildType type) {
        return switch (type) {
            case RELEASE_APK -> binding.btnTypeRelease.getId();
            case APP_BUNDLE -> binding.btnTypeAab.getId();
            case DEBUG_APK -> binding.btnTypeDebug.getId();
        };
    }

    private static String textOf(@Nullable TextInputEditText et) {
        return et != null && et.getText() != null ? et.getText().toString().trim() : "";
    }

    private static int parseIntOrDefault(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static class HistoryAdapter extends RecyclerView.Adapter<HistoryAdapter.ViewHolder> {

        private final List<BuildRecord> items = new ArrayList<>();
        private final DateFormat dateFormat = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);

        void submit(@NonNull List<BuildRecord> list) {
            items.clear();
            items.addAll(list);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemBuildHistoryBinding b = ItemBuildHistoryBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new ViewHolder(b);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            BuildRecord rec = items.get(position);
            holder.binding.historyTitle.setText(
                    rec.getBuildType().getDisplayName() + " · v" + rec.getVersionName()
                            + " (" + rec.getVersionCode() + ")");
            holder.binding.historyStatus.setText(rec.getStatus().name());
            int statusColor = switch (rec.getStatus()) {
                case SUCCESS -> R.attr.colorPrimary;
                case FAILED -> R.attr.colorError;
                case CANCELLED -> R.attr.colorOnSurfaceVariant;
            };
            holder.binding.historyStatus.setTextColor(ThemeUtils.getColor(holder.itemView, statusColor));
            holder.binding.historyMeta.setText(
                    dateFormat.format(new Date(rec.getStartedAtMs()))
                            + " · " + String.format(Locale.US, "%.1fs", rec.getDurationMs() / 1000.0));
            holder.binding.historySummary.setText(rec.getSummaryMessage());
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            final ItemBuildHistoryBinding binding;

            ViewHolder(ItemBuildHistoryBinding binding) {
                super(binding.getRoot());
                this.binding = binding;
            }
        }
    }
}
