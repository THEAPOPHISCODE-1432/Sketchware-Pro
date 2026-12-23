package pro.sketchware.ai.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import io.noties.markwon.Markwon;
import mod.jbk.diagnostic.CompileErrorSaver;
import pro.sketchware.R;
import pro.sketchware.ai.build.BuildHistoryRepository;
import pro.sketchware.ai.build.HeadlessBuildRunner;
import pro.sketchware.ai.build.SigningConfigRepository;
import pro.sketchware.ai.context.ProjectMemoryStore;
import pro.sketchware.ai.debug.DebugFixPromptBuilder;
import pro.sketchware.ai.debug.FixVerificationEngine;
import pro.sketchware.ai.debug.LogDiagnosticAnalyzer;
import pro.sketchware.ai.feature.FeatureCompatibilityAnalyzer;
import pro.sketchware.ai.feature.FeatureTemplateRegistry;
import pro.sketchware.ai.generator.AppGenerationParser;
import pro.sketchware.ai.generator.CodeGenerationPresets;
import pro.sketchware.ai.model.AiGenerationMode;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.BuildRecord;
import pro.sketchware.ai.model.BuildType;
import pro.sketchware.ai.model.ChangePlan;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.DiagnosticReport;
import pro.sketchware.ai.model.FixVerificationState;
import pro.sketchware.ai.model.ProjectContextSnapshot;
import pro.sketchware.ai.model.ProjectFileEntry;
import pro.sketchware.ai.network.AiChatHandle;
import pro.sketchware.ai.network.AiChatListener;
import pro.sketchware.ai.network.AiChatRequest;
import pro.sketchware.ai.project.AiFileEditParser;
import pro.sketchware.ai.project.ChangePlanEngine;
import pro.sketchware.ai.project.ProjectBackupManager;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;
import pro.sketchware.ai.prompt.ProjectSummaryReader;
import pro.sketchware.ai.prompt.PromptComposer;
import pro.sketchware.ai.providers.AIProviderManager;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.databinding.FragmentAiCodeAssistantBinding;
import pro.sketchware.utility.SketchwareUtil;
import pro.sketchware.utility.ThemeUtils;

/**
 * Multi-mode Code Assistant supporting Java, XML, SQLite/Database, OkHttp/API generation,
 * build/compile log debugging, explanation, and project optimization with diff-backed applying.
 */
public class AiCodeAssistantFragment extends Fragment implements ChangePlanReviewBottomSheet.Host {

    private static final String ARG_PROJECT_ID = "project_id";
    private static final String ARG_INITIAL_MODE = "initial_mode";
    private static final String ARG_PREFILLED_LOG = "prefilled_log";
    private static final String STATE_PROJECT_ID = "state_project_id";
    private static final String STATE_MODE = "state_mode";
    private static final String STATE_CONTEXT_FILE = "state_context_file";
    private static final int MAX_LOG_CHARS = 8_000;

    private FragmentAiCodeAssistantBinding binding;
    @Nullable
    private String activeProjectId;
    @Nullable
    private String contextFileRelPath;
    private AiGenerationMode activeMode = AiGenerationMode.GENERATE_JAVA;
    private FeatureTemplateRegistry.FeatureSpec selectedFeature = FeatureTemplateRegistry.getFeatures().get(0);
    @Nullable
    private ChangePlan currentPlan;
    @Nullable
    private DiagnosticReport latestDiagnosticReport;
    private String latestOutputMarkdown = "";

    private AiProviderRepository providerRepository;
    private AIProviderManager providerManager;
    private ProjectMemoryStore memoryStore;
    private BuildHistoryRepository buildHistoryRepository;
    private SigningConfigRepository signingRepository;
    private PromptComposer promptComposer;
    private Markwon markwon;
    private final ProjectContextScanner scanner = new ProjectContextScanner();
    private final ChangePlanEngine changePlanEngine =
            new ChangePlanEngine(scanner, new ProjectBackupManager());
    private final LogDiagnosticAnalyzer diagnosticAnalyzer = new LogDiagnosticAnalyzer();
    private final FixVerificationEngine verificationEngine = new FixVerificationEngine();
    private final HeadlessBuildRunner buildRunner = new HeadlessBuildRunner();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private boolean running = false;
    private boolean verifyBuildRunning = false;
    private long activeSeq = 0L;
    @Nullable
    private AiChatHandle activeHandle;
    @Nullable
    private HeadlessBuildRunner.BuildExecutionHandle verifyBuildHandle;
    private AtomicBoolean activeCancelFlag;

    public static AiCodeAssistantFragment newInstance(@Nullable String projectId) {
        return newInstance(projectId, null, null);
    }

    public static AiCodeAssistantFragment newInstance(@Nullable String projectId,
                                                      @Nullable AiGenerationMode initialMode,
                                                      @Nullable String prefilledDebugLog) {
        AiCodeAssistantFragment fragment = new AiCodeAssistantFragment();
        Bundle args = new Bundle();
        if (projectId != null && !projectId.trim().isEmpty()) {
            args.putString(ARG_PROJECT_ID, projectId.trim());
        }
        if (initialMode != null) {
            args.putString(ARG_INITIAL_MODE, initialMode.name());
        }
        if (prefilledDebugLog != null && !prefilledDebugLog.trim().isEmpty()) {
            args.putString(ARG_PREFILLED_LOG, prefilledDebugLog);
        }
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentAiCodeAssistantBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Context appContext = requireContext().getApplicationContext();
        providerManager = new AIProviderManager(appContext);
        providerRepository = providerManager.getRepository();
        memoryStore = new ProjectMemoryStore(appContext);
        buildHistoryRepository = new BuildHistoryRepository(appContext);
        signingRepository = new SigningConfigRepository(appContext);
        promptComposer = new PromptComposer(new ProjectSummaryReader.SketchwareSummarySource(), memoryStore);
        markwon = Markwon.create(appContext);

        Bundle args = getArguments();
        activeProjectId = args != null ? args.getString(ARG_PROJECT_ID) : null;
        String prefilledLog = null;
        if (savedInstanceState != null) {
            activeProjectId = savedInstanceState.getString(STATE_PROJECT_ID, activeProjectId);
            contextFileRelPath = savedInstanceState.getString(STATE_CONTEXT_FILE);
            String modeName = savedInstanceState.getString(STATE_MODE);
            if (modeName != null) {
                try {
                    activeMode = AiGenerationMode.valueOf(modeName);
                } catch (IllegalArgumentException ignored) {
                }
            }
        } else if (args != null) {
            String initialModeName = args.getString(ARG_INITIAL_MODE);
            if (initialModeName != null) {
                try {
                    activeMode = AiGenerationMode.valueOf(initialModeName);
                } catch (IllegalArgumentException ignored) {
                }
            }
            prefilledLog = args.getString(ARG_PREFILLED_LOG);
        }

        populateModeChips();
        populateFeatureChips();
        setupListeners();
        refreshContextChips();
        updateModeGuidance();
        refreshFeatureCompatibilityAudit();
        if (prefilledLog != null && !prefilledLog.trim().isEmpty()) {
            binding.inputDebugLog.setText(prefilledLog);
            runLocalDiagnostics(false);
        } else if (activeMode == AiGenerationMode.FIX_ERRORS && activeProjectId != null) {
            loadCompileLogAndAnalyze(false);
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (activeProjectId != null) {
            outState.putString(STATE_PROJECT_ID, activeProjectId);
        }
        if (contextFileRelPath != null) {
            outState.putString(STATE_CONTEXT_FILE, contextFileRelPath);
        }
        outState.putString(STATE_MODE, activeMode.name());
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        cancelTask();
        if (verifyBuildHandle != null) {
            verifyBuildHandle.cancel();
        }
        executor.shutdownNow();
        super.onDestroy();
    }

    private void populateModeChips() {
        int checkedId = View.NO_ID;
        for (CodeGenerationPresets.Preset preset : CodeGenerationPresets.getAssistantPresets()) {
            Chip chip = new Chip(requireContext());
            chip.setId(View.generateViewId());
            chip.setCheckable(true);
            chip.setCheckedIconVisible(true);
            chip.setText(preset.shortLabel);
            chip.setTag(preset);
            binding.codeModeChipGroup.addView(chip);
            if (preset.mode == activeMode) {
                checkedId = chip.getId();
            }
        }
        if (checkedId != View.NO_ID) {
            binding.codeModeChipGroup.check(checkedId);
        }
    }

    private void populateFeatureChips() {
        int checkedId = View.NO_ID;
        for (FeatureTemplateRegistry.FeatureSpec spec : FeatureTemplateRegistry.getFeatures()) {
            Chip chip = new Chip(requireContext());
            chip.setId(View.generateViewId());
            chip.setCheckable(true);
            chip.setCheckedIconVisible(true);
            chip.setText(spec.label);
            chip.setTag(spec);
            binding.featureChipGroup.addView(chip);
            if (spec.id.equals(selectedFeature.id)) {
                checkedId = chip.getId();
            }
        }
        if (checkedId != View.NO_ID) {
            binding.featureChipGroup.check(checkedId);
        }
    }

    private void setupListeners() {
        binding.chipCodeProject.setOnClickListener(v ->
                AiUiSupport.showProjectPicker(this, executor, mainHandler, activeProjectId, scId -> {
                    activeProjectId = scId;
                    contextFileRelPath = null;
                    currentPlan = null;
                    refreshContextChips();
                    refreshFeatureCompatibilityAudit();
                    if (activeMode == AiGenerationMode.FIX_ERRORS) {
                        loadCompileLogAndAnalyze(false);
                    }
                }));

        binding.chipCodeContextFile.setOnClickListener(v -> pickContextFile());

        binding.codeModeChipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            View child = group.findViewById(checkedIds.get(0));
            if (child != null && child.getTag() instanceof CodeGenerationPresets.Preset preset) {
                activeMode = preset.mode;
                updateModeGuidance();
                refreshFeatureCompatibilityAudit();
                if (activeMode == AiGenerationMode.FIX_ERRORS && activeProjectId != null
                        && (binding.inputDebugLog.getText() == null
                        || binding.inputDebugLog.getText().toString().trim().isEmpty())) {
                    loadCompileLogAndAnalyze(false);
                }
            }
        });

        binding.btnDebugLoadCompileLog.setOnClickListener(v -> loadCompileLogAndAnalyze(true));
        binding.btnDebugRunAnalysis.setOnClickListener(v -> runLocalDiagnostics(true));
        binding.btnDebugQuickFix.setOnClickListener(v -> prepareQuickImportFixPlan());
        binding.btnVerifyStatic.setOnClickListener(v -> runPostFixStaticVerification());
        binding.btnVerifyRebuild.setOnClickListener(v -> runPostFixRebuildVerification());

        binding.featureChipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            View child = group.findViewById(checkedIds.get(0));
            if (child != null && child.getTag() instanceof FeatureTemplateRegistry.FeatureSpec spec) {
                selectedFeature = spec;
                if (binding != null && activeMode == AiGenerationMode.ADD_FEATURE) {
                    binding.inputCodePrompt.setText(spec.defaultPrompt);
                }
                refreshFeatureCompatibilityAudit();
            }
        });

        binding.btnCodeGenerate.setOnClickListener(v -> {
            if (running) {
                cancelTask();
            } else {
                dispatchCodeAssistant();
            }
        });

        binding.btnCodeCopy.setOnClickListener(v -> {
            if (latestOutputMarkdown.isEmpty()) return;
            ClipboardManager cm = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("ai_code_output", latestOutputMarkdown));
                SketchwareUtil.toast(getString(R.string.ai_chat_copied));
            }
        });

        binding.btnCodeReviewApply.setOnClickListener(v -> {
            if (currentPlan == null) return;
            if (activeProjectId == null || activeProjectId.isEmpty()) {
                AiUiSupport.showProjectPicker(this, executor, mainHandler, null, scId -> {
                    activeProjectId = scId;
                    refreshContextChips();
                    new ChangePlanReviewBottomSheet().show(getChildFragmentManager(), "code_assistant_review");
                });
                return;
            }
            new ChangePlanReviewBottomSheet().show(getChildFragmentManager(), "code_assistant_review");
        });
    }

    private void refreshContextChips() {
        if (binding == null) return;
        binding.chipCodeProject.setText(activeProjectId != null && !activeProjectId.isEmpty()
                ? getString(R.string.ai_studio_project_workspace, activeProjectId)
                : getString(R.string.ai_editor_select_project));
        binding.chipCodeContextFile.setEnabled(activeProjectId != null && !activeProjectId.isEmpty());
        binding.chipCodeContextFile.setText(contextFileRelPath != null
                ? getString(R.string.ai_code_context_file_set, contextFileRelPath)
                : getString(R.string.ai_code_context_file_none));
    }

    private void updateModeGuidance() {
        if (binding == null) return;
        CodeGenerationPresets.Preset preset = CodeGenerationPresets.forMode(activeMode);
        binding.codeModeGuidance.setText(preset.modeGuidance);
        binding.switchIncludeCompileLog.setChecked(activeMode == AiGenerationMode.FIX_ERRORS);
        binding.featurePanel.setVisibility(
                activeMode == AiGenerationMode.ADD_FEATURE ? View.VISIBLE : View.GONE);
        binding.debugPanel.setVisibility(
                activeMode == AiGenerationMode.FIX_ERRORS ? View.VISIBLE : View.GONE);
        if (activeMode == AiGenerationMode.ADD_FEATURE
                && (binding.inputCodePrompt.getText() == null
                || binding.inputCodePrompt.getText().toString().trim().isEmpty())) {
            binding.inputCodePrompt.setText(selectedFeature.defaultPrompt);
        } else if (binding.inputCodePrompt.getText() == null
                || binding.inputCodePrompt.getText().toString().trim().isEmpty()) {
            binding.inputCodePrompt.setHint(preset.placeholderPrompt);
        }
    }

    private void refreshFeatureCompatibilityAudit() {
        if (binding == null || activeMode != AiGenerationMode.ADD_FEATURE) return;
        final String targetProject = activeProjectId;
        final FeatureTemplateRegistry.FeatureSpec feature = selectedFeature;
        executor.execute(() -> {
            ProjectContextSnapshot snap = null;
            if (targetProject != null && !targetProject.isEmpty()) {
                snap = scanner.scanWorkspace(
                        ProjectWorkspace.forSketchwareProject(targetProject),
                        new ProjectContextScanner.DefaultSketchwareMetadataAdapter());
            }
            FeatureCompatibilityAnalyzer.LibraryStatus libs =
                    FeatureCompatibilityAnalyzer.readSketchwareLibraryStatus(targetProject);
            FeatureCompatibilityAnalyzer.CompatibilityReport report =
                    FeatureCompatibilityAnalyzer.analyzePreGeneration(feature, snap, libs);
            StringBuilder sb = new StringBuilder();
            for (String w : report.warnings) sb.append("Warning: ").append(w).append('\n');
            for (String i : report.infoNotes) sb.append("- ").append(i).append('\n');
            sb.append("- ").append(feature.integrationGuidance);
            String text = sb.toString().trim();
            mainHandler.post(() -> {
                if (binding != null && isAdded()) {
                    binding.featureCompatText.setText(text);
                }
            });
        });
    }

    private void pickContextFile() {
        if (activeProjectId == null || activeProjectId.isEmpty()) {
            binding.chipCodeProject.performClick();
            return;
        }
        final ProjectWorkspace ws = ProjectWorkspace.forSketchwareProject(activeProjectId);
        executor.execute(() -> {
            ProjectContextSnapshot snap = scanner.scanWorkspace(ws, null);
            List<String> paths = new ArrayList<>();
            paths.add("(Workspace Overview Only)");
            for (ProjectFileEntry e : snap.getFiles()) {
                if (e.isReadable()) {
                    paths.add(e.getRelativePath());
                }
            }
            mainHandler.post(() -> {
                if (!isAdded()) return;
                String[] labels = paths.toArray(new String[0]);
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.ai_studio_nav_code)
                        .setItems(labels, (d, which) -> {
                            contextFileRelPath = which == 0 ? null : labels[which];
                            refreshContextChips();
                        })
                        .setNegativeButton(R.string.ai_chat_cancel, null)
                        .show();
            });
        });
    }

    private void dispatchCodeAssistant() {
        if (binding == null || running) return;
        CodeGenerationPresets.Preset preset = CodeGenerationPresets.forMode(activeMode);
        String prompt = binding.inputCodePrompt.getText() != null
                ? binding.inputCodePrompt.getText().toString().trim() : "";
        if (prompt.isEmpty()) {
            prompt = preset.placeholderPrompt;
            binding.inputCodePrompt.setText(prompt);
        }

        AiProviderConfig provider = AiUiSupport.requireReadyProvider(this, providerManager);
        if (provider == null) return;

        activeSeq++;
        final long seq = activeSeq;
        AtomicBoolean cancelFlag = new AtomicBoolean(false);
        activeCancelFlag = cancelFlag;
        activeHandle = null;
        setRunning(true);

        final String userPrompt = prompt;
        final AiGenerationMode modeAtDispatch = activeMode;
        final boolean attachCompileLog = binding.switchIncludeCompileLog.isChecked();
        final String debugLogInput = binding.inputDebugLog.getText() != null
                ? binding.inputDebugLog.getText().toString().trim() : "";
        final String contextRelSnapshot = contextFileRelPath;
        final AiStudioSettings settings = providerRepository.getSettings();
        final Context appContext = requireContext().getApplicationContext();

        executor.execute(() -> {
            if (cancelFlag.get()) return;

            ProjectWorkspace ws = activeProjectId != null && !activeProjectId.isEmpty()
                    ? ProjectWorkspace.forSketchwareProject(activeProjectId)
                    : ProjectWorkspace.forDirectory("staging_code",
                            new File(appContext.getCacheDir(), "ai_code_staging"),
                            null,
                            new File(appContext.getCacheDir(), "ai_code_backups"));

            List<String> existingPerms = Collections.emptyList();
            List<String> existingActs = Collections.emptyList();
            StringBuilder body = new StringBuilder();
            if (modeAtDispatch == AiGenerationMode.FIX_ERRORS) {
                String logForDiag = debugLogInput;
                if (logForDiag.isEmpty() && activeProjectId != null && !activeProjectId.isEmpty()) {
                    String savedCompile = new CompileErrorSaver(activeProjectId).getLogsFromFile();
                    if (savedCompile != null) logForDiag = savedCompile;
                }
                ProjectWorkspace activeWs = activeProjectId != null && !activeProjectId.isEmpty() ? ws : null;
                ProjectContextSnapshot snap = activeWs != null
                        ? scanner.scanWorkspace(activeWs, new ProjectContextScanner.DefaultSketchwareMetadataAdapter())
                        : null;
                if (snap != null) {
                    existingPerms = snap.getPermissions();
                    existingActs = snap.getActivities();
                }
                DiagnosticReport report = diagnosticAnalyzer.analyze(
                        "AI Fix & Debug Session", logForDiag, activeWs,
                        new ProjectContextScanner.DefaultSketchwareMetadataAdapter());
                body.append(DebugFixPromptBuilder.buildPrompt(
                        report, attachCompileLog || !debugLogInput.isEmpty() ? logForDiag : null,
                        activeWs, scanner, snap, userPrompt));
                appendSelectedContextFile(body, activeWs, contextRelSnapshot);
            } else {
                body.append(preset.modeGuidance).append('\n');
                if (modeAtDispatch == AiGenerationMode.ADD_FEATURE) {
                    body.append("Selected Feature Integration Goal: ").append(selectedFeature.label).append('\n')
                            .append("Guidance: ").append(selectedFeature.integrationGuidance).append('\n')
                            .append("Include a single ```json ... ``` blueprint with `summary`, optional `permissions` array, optional non-MainActivity `activities` array, and full `changes` array (`create`/`modify` files under files/java/, files/resource/, Injection/).\n\n");
                } else if (preset.requestsStructuredFiles) {
                    String hint = contextRelSnapshot != null ? contextRelSnapshot : preset.focusPathHint;
                    body.append(AiFileEditParser.buildEditPlanInstruction(hint)).append("\n\n");
                }

                if (activeProjectId != null && !activeProjectId.isEmpty()) {
                    ProjectContextSnapshot snap = scanner.scanWorkspace(
                            ws, new ProjectContextScanner.DefaultSketchwareMetadataAdapter());
                    existingPerms = snap.getPermissions();
                    existingActs = snap.getActivities();
                    body.append(snap.toPromptSummary()).append("\n\n");
                    appendSelectedContextFile(body, ws, contextRelSnapshot);

                    if (attachCompileLog) {
                        String compileLog = new CompileErrorSaver(activeProjectId).getLogsFromFile();
                        if (compileLog != null && !compileLog.trim().isEmpty()) {
                            String trimmedLog = compileLog.length() > MAX_LOG_CHARS
                                    ? compileLog.substring(compileLog.length() - MAX_LOG_CHARS)
                                    : compileLog;
                            body.append("Latest Compile Log:\n```\n").append(trimmedLog).append("\n```\n\n");
                        }
                    }
                }

                body.append("Task:\n").append(userPrompt);
            }
            List<ChatMessage> messages = promptComposer.composeMessages(
                    settings, modeAtDispatch, activeProjectId, List.of(ChatMessage.user(body.toString())));
            if (cancelFlag.get()) return;

            AiChatRequest req = new AiChatRequest.Builder()
                    .messages(messages)
                    .temperatureOverride(provider.getTemperature())
                    .maxTokensOverride(provider.getMaxTokens())
                    .streamOverride(provider.isStreamingEnabled())
                    .build();

            final List<String> permsSnap = existingPerms;
            final List<String> actsSnap = existingActs;
            final FeatureTemplateRegistry.FeatureSpec featureSnap = selectedFeature;
            final AiGenerationMode modeSnap = modeAtDispatch;
            try {
                AiChatHandle handle = providerManager.sendChat(
                        provider, req,
                        new AiChatListener() {
                            @Override
                            public void onDelta(@NonNull String textDelta) {
                            }

                            @Override
                            public void onComplete(@NonNull ChatMessage assistantMessage,
                                                   @NonNull UsageInfo usage) {
                                processAssistantOutput(seq, ws, modeSnap, featureSnap,
                                        permsSnap, actsSnap, assistantMessage.getContent());
                            }

                            @Override
                            public void onCancelled(@NonNull String partialContent) {
                                mainHandler.post(() -> {
                                    if (seq == activeSeq) setRunning(false);
                                });
                            }

                            @Override
                            public void onError(@NonNull String sanitizedError, int httpCode) {
                                mainHandler.post(() -> {
                                    if (seq != activeSeq || !isAdded()) return;
                                    setRunning(false);
                                    SketchwareUtil.toastError(sanitizedError);
                                    AiUiSupport.maybePromptFallback(
                                            AiCodeAssistantFragment.this, providerManager, provider, sanitizedError,
                                            fallback -> {
                                                providerManager.setActiveProvider(fallback.getId());
                                                dispatchCodeAssistant();
                                            });
                                });
                            }
                        });
                if (seq != activeSeq || cancelFlag.get()) {
                    handle.cancel();
                } else {
                    activeHandle = handle;
                }
            } catch (RuntimeException e) {
                mainHandler.post(() -> {
                    if (seq == activeSeq) {
                        setRunning(false);
                        SketchwareUtil.toastError(e.getMessage() != null ? e.getMessage() : "Assistant failed");
                    }
                });
            }
        });
    }

    private void appendSelectedContextFile(@NonNull StringBuilder body,
                                           @Nullable ProjectWorkspace ws,
                                           @Nullable String relPath) {
        if (ws == null || relPath == null || relPath.isEmpty()) return;
        try {
            String fileSrc = scanner.readFile(ws, relPath);
            if (fileSrc.length() > 16_000) {
                fileSrc = fileSrc.substring(0, 16_000) + "\n// [truncated]";
            }
            body.append("Selected Context File (").append(relPath).append("):\n```\n")
                    .append(fileSrc).append("\n```\n\n");
        } catch (Exception ignored) {
        }
    }

    private void processAssistantOutput(long seq,
                                        @NonNull ProjectWorkspace ws,
                                        @NonNull AiGenerationMode modeUsed,
                                        @NonNull FeatureTemplateRegistry.FeatureSpec featureUsed,
                                        @NonNull List<String> existingPerms,
                                        @NonNull List<String> existingActs,
                                        @NonNull String rawResponse) {
        ChangePlan stagedPlan = null;
        String displayMarkdown = rawResponse;

        if (modeUsed == AiGenerationMode.ADD_FEATURE) {
            AppGenerationParser.ParsedAppBlueprint blueprint =
                    AppGenerationParser.parseAppResponse(rawResponse, existingPerms, existingActs);
            if (blueprint.parseError == null && blueprint.hasGeneratedFiles()) {
                try {
                    String title = !blueprint.summary.isEmpty()
                            ? blueprint.summary : "Add Feature: " + featureUsed.label;
                    stagedPlan = changePlanEngine.buildPlanFromSpecs(
                            ws, title, blueprint.summary, blueprint.fileSpecs);
                    FeatureCompatibilityAnalyzer.CompatibilityReport audit =
                            FeatureCompatibilityAnalyzer.auditGeneratedBlueprint(featureUsed, blueprint);
                    StringBuilder auditMd = new StringBuilder();
                    auditMd.append("### Feature Compatibility Audit (").append(featureUsed.label).append(")\n");
                    for (String w : audit.warnings) auditMd.append("- **Warning:** ").append(w).append('\n');
                    for (String i : audit.infoNotes) auditMd.append("- ").append(i).append('\n');
                    auditMd.append("\n---\n\n").append(rawResponse);
                    displayMarkdown = auditMd.toString();
                } catch (Exception ignored) {
                }
            }
        } else {
            AiFileEditParser.ParsedEditResponse parsed = AiFileEditParser.parseResponse(rawResponse);
            if (parsed.hasEdits()) {
                try {
                    String title = !parsed.summary.isEmpty() ? parsed.summary : modeUsed.getDisplayName();
                    stagedPlan = changePlanEngine.buildPlanFromSpecs(ws, title, parsed.summary, parsed.edits);
                } catch (Exception ignored) {
                }
            }
        }

        final ChangePlan finalPlan = stagedPlan;
        final String finalMarkdown = displayMarkdown;
        mainHandler.post(() -> {
            if (seq != activeSeq || binding == null || !isAdded()) return;
            setRunning(false);
            latestOutputMarkdown = finalMarkdown;
            currentPlan = finalPlan;
            binding.codeOutputCard.setVisibility(View.VISIBLE);
            markwon.setMarkdown(binding.codeOutputMarkdown, finalMarkdown);

            if (finalPlan != null && !finalPlan.getProposals().isEmpty()) {
                binding.btnCodeReviewApply.setVisibility(View.VISIBLE);
                binding.btnCodeReviewApply.setText(getString(
                        R.string.ai_builder_review_btn, finalPlan.getProposals().size()));
            } else {
                binding.btnCodeReviewApply.setVisibility(View.GONE);
            }
        });
    }

    @Override
    @Nullable
    public ChangePlan getReviewChangePlan() {
        return currentPlan;
    }

    @Override
    public void onReviewPlanUpdated(@NonNull ChangePlan updatedPlan) {
        currentPlan = updatedPlan;
    }

    @Override
    @NonNull
    public ProjectWorkspace resolveOrPrepareWorkspace() {
        if (activeProjectId == null || activeProjectId.isEmpty()) {
            throw new IllegalStateException("Select a target Sketchware project first");
        }
        return ProjectWorkspace.forSketchwareProject(activeProjectId);
    }

    @Override
    public boolean isAutoBackupEnabled() {
        return providerRepository.getSettings().isAutoBackupBeforeEdit();
    }

    @Override
    public void onReviewPlanApplied(@NonNull ChangePlanEngine.ApplyResult result,
                                    @NonNull ProjectWorkspace workspace) {
        if (binding == null || !isAdded()) return;
        binding.btnCodeReviewApply.setVisibility(View.GONE);
        SketchwareUtil.toast("Applied " + result.appliedFiles.size() + " file(s) to #" + workspace.getProjectId());
        if (activeMode == AiGenerationMode.FIX_ERRORS) {
            renderVerificationResult(new FixVerificationState.Result(
                    FixVerificationState.APPLIED_UNVERIFIED,
                    FixVerificationState.APPLIED_UNVERIFIED.getDefaultHeadline(),
                    "Modified files: " + String.join(", ", result.appliedFiles)
                            + "\nRun Static Check or Rebuild APK to verify this fix actually compiles cleanly.",
                    null,
                    null
            ));
        }
    }

    private void loadCompileLogAndAnalyze(boolean toastIfEmpty) {
        if (activeProjectId == null || activeProjectId.isEmpty()) {
            if (toastIfEmpty) {
                SketchwareUtil.toast("Select a Sketchware project to load its compile log");
            }
            return;
        }
        final String scId = activeProjectId;
        executor.execute(() -> {
            String log = new CompileErrorSaver(scId).getLogsFromFile();
            if (log == null || log.trim().isEmpty()) {
                List<BuildRecord> history = buildHistoryRepository.listBuilds(scId);
                for (BuildRecord rec : history) {
                    if (!rec.getLogSnippet().trim().isEmpty()) {
                        log = rec.getLogSnippet();
                        break;
                    }
                }
            }
            final String resolved = log != null ? log.trim() : "";
            mainHandler.post(() -> {
                if (binding == null || !isAdded()) return;
                if (!resolved.isEmpty()) {
                    binding.inputDebugLog.setText(resolved);
                }
                runLocalDiagnostics(toastIfEmpty);
            });
        });
    }

    private void runLocalDiagnostics(boolean toastIfEmpty) {
        if (binding == null) return;
        final String rawLog = binding.inputDebugLog.getText() != null
                ? binding.inputDebugLog.getText().toString() : "";
        final String scId = activeProjectId;
        executor.execute(() -> {
            ProjectWorkspace ws = scId != null && !scId.isEmpty()
                    ? ProjectWorkspace.forSketchwareProject(scId) : null;
            DiagnosticReport report = diagnosticAnalyzer.analyze(
                    rawLog.trim().isEmpty() ? "Workspace Static Check" : "Compiler & Runtime Analysis",
                    rawLog,
                    ws,
                    new ProjectContextScanner.DefaultSketchwareMetadataAdapter()
            );
            latestDiagnosticReport = report;
            mainHandler.post(() -> {
                if (binding == null || !isAdded()) return;
                if (!report.hasFindings()) {
                    binding.debugFindingsCard.setVisibility(View.GONE);
                    if (toastIfEmpty) {
                        SketchwareUtil.toast(getString(R.string.ai_debug_no_log_or_errors));
                    }
                    return;
                }
                binding.debugFindingsCard.setVisibility(View.VISIBLE);
                binding.debugFindingsBreakdown.setText(report.formatCategoryBreakdown());
                binding.debugFindingsDetails.setText(report.formatHumanSummary());
                int quickCount = report.getQuickFixSpecs().size();
                if (quickCount > 0) {
                    binding.btnDebugQuickFix.setVisibility(View.VISIBLE);
                    binding.btnDebugQuickFix.setText(getString(R.string.ai_debug_quick_fix_btn, quickCount));
                } else {
                    binding.btnDebugQuickFix.setVisibility(View.GONE);
                }
            });
        });
    }

    private void prepareQuickImportFixPlan() {
        DiagnosticReport report = latestDiagnosticReport;
        if (report == null || report.getQuickFixSpecs().isEmpty()) return;
        if (activeProjectId == null || activeProjectId.isEmpty()) {
            SketchwareUtil.toastError(getString(R.string.ai_editor_select_project));
            return;
        }
        final String scId = activeProjectId;
        executor.execute(() -> {
            try {
                ProjectWorkspace ws = ProjectWorkspace.forSketchwareProject(scId);
                ChangePlan plan = changePlanEngine.buildPlanFromSpecs(
                        ws,
                        "Auto-Fix Missing Java Imports",
                        "Add resolved Android/Java import statements detected by LogDiagnosticAnalyzer.",
                        report.getQuickFixSpecs()
                );
                mainHandler.post(() -> {
                    if (!isAdded()) return;
                    currentPlan = plan;
                    new ChangePlanReviewBottomSheet().show(getChildFragmentManager(), "debug_quick_fix_review");
                });
            } catch (Exception e) {
                mainHandler.post(() -> SketchwareUtil.toastError(
                        e.getMessage() != null ? e.getMessage() : "Unable to stage quick fix plan"));
            }
        });
    }

    private void runPostFixStaticVerification() {
        if (activeProjectId == null || activeProjectId.isEmpty() || verifyBuildRunning) {
            SketchwareUtil.toastError(getString(R.string.ai_editor_select_project));
            return;
        }
        final String scId = activeProjectId;
        binding.debugVerifyProgress.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            FixVerificationState.Result result = verificationEngine.verifyStaticChecks(
                    ProjectWorkspace.forSketchwareProject(scId),
                    new ProjectContextScanner.DefaultSketchwareMetadataAdapter());
            mainHandler.post(() -> {
                if (binding == null || !isAdded()) return;
                binding.debugVerifyProgress.setVisibility(View.GONE);
                renderVerificationResult(result);
            });
        });
    }

    private void runPostFixRebuildVerification() {
        if (activeProjectId == null || activeProjectId.isEmpty() || verifyBuildRunning) {
            SketchwareUtil.toastError(getString(R.string.ai_editor_select_project));
            return;
        }
        final String scId = activeProjectId;
        final Context appCtx = requireContext().getApplicationContext();
        verifyBuildRunning = true;
        binding.btnVerifyRebuild.setEnabled(false);
        binding.btnVerifyStatic.setEnabled(false);
        binding.debugVerifyProgress.setVisibility(View.VISIBLE);
        binding.debugVerifyBadge.setText("Rebuilding Debug APK via ProjectBuilder");

        verifyBuildHandle = buildRunner.startBuild(
                appCtx,
                scId,
                BuildType.DEBUG_APK,
                false,
                buildHistoryRepository,
                signingRepository,
                new HeadlessBuildRunner.Listener() {
                    @Override
                    public void onProgress(int step, int totalSteps, @NonNull String message) {
                        mainHandler.post(() -> {
                            if (binding != null && isAdded()) {
                                binding.debugVerifyDetails.setText("Step " + step + " / " + totalSteps + ": " + message);
                            }
                        });
                    }

                    @Override
                    public void onLog(@NonNull String line) {
                    }

                    @Override
                    public void onFinished(@NonNull BuildRecord record) {
                        executor.execute(() -> {
                            FixVerificationState.Result verified = verificationEngine.evaluateBuildOutcome(
                                    record,
                                    ProjectWorkspace.forSketchwareProject(scId),
                                    new ProjectContextScanner.DefaultSketchwareMetadataAdapter());
                            mainHandler.post(() -> {
                                verifyBuildRunning = false;
                                verifyBuildHandle = null;
                                if (binding == null || !isAdded()) return;
                                binding.btnVerifyRebuild.setEnabled(true);
                                binding.btnVerifyStatic.setEnabled(true);
                                binding.debugVerifyProgress.setVisibility(View.GONE);
                                renderVerificationResult(verified);
                                if (verified.getLatestDiagnostics() != null) {
                                    latestDiagnosticReport = verified.getLatestDiagnostics();
                                    if (!record.getLogSnippet().isEmpty()) {
                                        binding.inputDebugLog.setText(record.getLogSnippet());
                                    }
                                    runLocalDiagnostics(false);
                                }
                            });
                        });
                    }
                }
        );
    }

    private void renderVerificationResult(@NonNull FixVerificationState.Result result) {
        if (binding == null) return;
        binding.debugVerifyCard.setVisibility(View.VISIBLE);
        binding.debugVerifyBadge.setText(result.getHeadline());
        binding.debugVerifyDetails.setText(result.getDetails());
        int colorAttr = switch (result.getState()) {
            case BUILD_VERIFIED, STATIC_VALIDATED -> R.attr.colorCoolGreen;
            case VALIDATION_FAILED, BUILD_STILL_FAILING -> R.attr.colorError;
            default -> R.attr.colorPrimary;
        };
        binding.debugVerifyBadge.setTextColor(ThemeUtils.getColor(binding.debugVerifyBadge, colorAttr));
    }

    private void setRunning(boolean busy) {
        running = busy;
        activeHandle = busy ? activeHandle : null;
        if (binding == null) return;
        binding.codeProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        binding.btnCodeGenerate.setText(busy ? R.string.ai_builder_stop : R.string.ai_code_generate);
        binding.inputCodePrompt.setEnabled(!busy);
    }

    private void cancelTask() {
        if (activeCancelFlag != null) activeCancelFlag.set(true);
        if (activeHandle != null) activeHandle.cancel();
        setRunning(false);
    }
}
