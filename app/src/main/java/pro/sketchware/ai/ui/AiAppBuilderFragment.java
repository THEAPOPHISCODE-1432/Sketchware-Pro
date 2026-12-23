package pro.sketchware.ai.ui;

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

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import pro.sketchware.R;
import pro.sketchware.ai.context.ProjectMemoryStore;
import pro.sketchware.ai.generator.AppGenerationParser;
import pro.sketchware.ai.model.AiGenerationMode;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSection;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.ChangePlan;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.ProjectContextSnapshot;
import pro.sketchware.ai.network.AiChatHandle;
import pro.sketchware.ai.network.AiChatListener;
import pro.sketchware.ai.network.AiChatRequest;
import pro.sketchware.ai.project.ChangePlanEngine;
import pro.sketchware.ai.project.ProjectBackupManager;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;
import pro.sketchware.ai.project.SketchwareProjectCreator;
import pro.sketchware.ai.prompt.ProjectSummaryReader;
import pro.sketchware.ai.prompt.PromptComposer;
import pro.sketchware.ai.providers.AIProviderManager;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.databinding.FragmentAiAppBuilderBinding;
import pro.sketchware.utility.SketchwareUtil;

/**
 * Natural-language Android App Builder that creates full multi-file Sketchware Pro projects
 * (or populates an existing project) via structured AI plans, diff review, and ZIP backup.
 */
public class AiAppBuilderFragment extends Fragment implements ChangePlanReviewBottomSheet.Host {

    private static final String ARG_PROJECT_ID = "project_id";
    private static final String STATE_TARGET_EXISTING = "state_target_existing";
    private static final String STATE_EXISTING_ID = "state_existing_id";

    private static final String[][] STARTER_TEMPLATES = {
            {
                    "E-Commerce Store",
                    "Create a complete Material 3 e-commerce application with product listings, search filter, product detail screen, interactive shopping cart, checkout summary, order history screen, and local repository models."
            },
            {
                    "Offline Notes DB",
                    "Create a Material 3 notes and tasks manager with category filtering, search, pin-to-top support, RecyclerView cards, add/edit editor screen, and a full SQLiteOpenHelper database repository."
            },
            {
                    "Fitness Tracker",
                    "Create a Material 3 fitness and habit dashboard with daily progress metrics, workout log screen, goal settings activity, and SharedPreferences persistence."
            },
            {
                    "REST Browser",
                    "Create a REST API browser with OkHttp and Gson networking, loading/error/empty states, swipe-to-refresh list rows, detail activity, and offline JSON cache."
            }
    };

    private FragmentAiAppBuilderBinding binding;
    @Nullable
    private String existingProjectId;
    private boolean targetExistingProject = false;
    @Nullable
    private String lastAppliedProjectId;
    @Nullable
    private ChangePlan currentPlan;
    @Nullable
    private SketchwareProjectCreator.NewProjectSpec pendingProjectSpec;

    private AiProviderRepository providerRepository;
    private AIProviderManager providerManager;
    private ProjectMemoryStore memoryStore;
    private PromptComposer promptComposer;
    private final ProjectContextScanner scanner = new ProjectContextScanner();
    private final ChangePlanEngine changePlanEngine =
            new ChangePlanEngine(scanner, new ProjectBackupManager());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private boolean generating = false;
    private long activeSeq = 0L;
    @Nullable
    private AiChatHandle activeHandle;
    private AtomicBoolean activeCancelFlag;

    public static AiAppBuilderFragment newInstance(@Nullable String projectId) {
        AiAppBuilderFragment fragment = new AiAppBuilderFragment();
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
        binding = FragmentAiAppBuilderBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Context appContext = requireContext().getApplicationContext();
        providerManager = new AIProviderManager(appContext);
        providerRepository = providerManager.getRepository();
        memoryStore = new ProjectMemoryStore(appContext);
        promptComposer = new PromptComposer(new ProjectSummaryReader.SketchwareSummarySource(), memoryStore);

        Bundle args = getArguments();
        existingProjectId = args != null ? args.getString(ARG_PROJECT_ID) : null;
        if (savedInstanceState != null) {
            targetExistingProject = savedInstanceState.getBoolean(STATE_TARGET_EXISTING, false);
            existingProjectId = savedInstanceState.getString(STATE_EXISTING_ID, existingProjectId);
        }

        populateStarterChips();
        setupListeners();
        binding.builderTargetToggle.check(targetExistingProject
                ? binding.btnTargetExisting.getId() : binding.btnTargetNew.getId());
        renderTargetMode();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_TARGET_EXISTING, targetExistingProject);
        if (existingProjectId != null) {
            outState.putString(STATE_EXISTING_ID, existingProjectId);
        }
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        cancelGeneration();
        executor.shutdownNow();
        super.onDestroy();
    }

    private void populateStarterChips() {
        int marginEnd = (int) (8 * getResources().getDisplayMetrics().density);
        for (String[] template : STARTER_TEMPLATES) {
            Chip chip = new Chip(requireContext());
            chip.setText(template[0]);
            chip.setCheckable(false);
            ViewGroup.MarginLayoutParams lp = new ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(marginEnd);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                if (binding != null && !generating) {
                    binding.inputBuilderPrompt.setText(template[1]);
                }
            });
            binding.builderTemplatesRow.addView(chip);
        }
    }

    private void setupListeners() {
        binding.builderTargetToggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            targetExistingProject = (checkedId == binding.btnTargetExisting.getId());
            renderTargetMode();
        });

        binding.btnPickExistingProject.setOnClickListener(v ->
                AiUiSupport.showProjectPicker(this, executor, mainHandler, existingProjectId, scId -> {
                    existingProjectId = scId;
                    renderTargetMode();
                }));

        binding.btnBuilderGenerate.setOnClickListener(v -> {
            if (generating) {
                cancelGeneration();
            } else {
                startAppGeneration();
            }
        });

        binding.btnBuilderReviewApply.setOnClickListener(v -> {
            if (currentPlan == null) return;
            if (targetExistingProject && (existingProjectId == null || existingProjectId.isEmpty())) {
                SketchwareUtil.toastError(getString(R.string.ai_builder_pick_existing_prompt));
                return;
            }
            new ChangePlanReviewBottomSheet().show(getChildFragmentManager(), "app_builder_review");
        });

        binding.btnBuilderOpenEditor.setOnClickListener(v -> {
            String target = lastAppliedProjectId != null ? lastAppliedProjectId : existingProjectId;
            if (target != null && !target.isEmpty() && getActivity() instanceof AiStudioActivity studio) {
                studio.switchProjectAndNavigate(target, AiStudioSection.PROJECT_EDITOR);
            }
        });
    }

    private void renderTargetMode() {
        if (binding == null) return;
        binding.newProjectConfigCard.setVisibility(targetExistingProject ? View.GONE : View.VISIBLE);
        binding.existingProjectCard.setVisibility(targetExistingProject ? View.VISIBLE : View.GONE);
        if (existingProjectId != null && !existingProjectId.isEmpty()) {
            binding.existingProjectLabel.setText(
                    getString(R.string.ai_studio_project_workspace, existingProjectId));
        } else {
            binding.existingProjectLabel.setText(R.string.ai_builder_pick_existing_prompt);
        }
    }

    private void startAppGeneration() {
        if (binding == null || generating) return;
        String promptText = textOf(binding.inputBuilderPrompt);
        if (promptText.isEmpty()) {
            SketchwareUtil.toastError("Enter a description of the app you want to build");
            return;
        }

        AiProviderConfig provider = AiUiSupport.requireReadyProvider(this, providerManager);
        if (provider == null) return;

        final SketchwareProjectCreator.NewProjectSpec newSpec;
        final String targetAppName;
        final String targetPackageName;
        final boolean dayNight;

        if (!targetExistingProject) {
            binding.appNameLayout.setError(null);
            binding.packageNameLayout.setError(null);
            String appName = textOf(binding.inputAppName);
            String pkgName = textOf(binding.inputPackageName);
            int minSdk = parseIntOrDefault(textOf(binding.inputMinSdk), 26);
            int targetSdk = parseIntOrDefault(textOf(binding.inputTargetSdk), 34);
            dayNight = binding.switchDaynightTheme.isChecked();
            boolean viewBinding = binding.switchBuilderViewbinding.isChecked();

            newSpec = new SketchwareProjectCreator.NewProjectSpec.Builder()
                    .appName(appName)
                    .packageName(pkgName)
                    .minSdk(minSdk)
                    .targetSdk(targetSdk)
                    .viewBindingEnabled(viewBinding)
                    .bridgelessThemesEnabled(true)
                    .build();
            try {
                SketchwareProjectCreator.validateSpec(newSpec);
            } catch (IllegalArgumentException e) {
                String msg = e.getMessage() != null ? e.getMessage() : "Invalid project config";
                if (msg.toLowerCase().contains("package")) {
                    binding.packageNameLayout.setError(msg);
                } else if (msg.toLowerCase().contains("app name")) {
                    binding.appNameLayout.setError(msg);
                } else {
                    SketchwareUtil.toastError(msg);
                }
                return;
            }
            targetAppName = appName;
            targetPackageName = pkgName;
        } else {
            if (existingProjectId == null || existingProjectId.isEmpty()) {
                SketchwareUtil.toastError(getString(R.string.ai_builder_pick_existing_prompt));
                return;
            }
            newSpec = null;
            targetAppName = "Project #" + existingProjectId;
            targetPackageName = "";
            dayNight = true;
        }

        List<String> stackTags = collectSelectedStackTags();
        activeSeq++;
        final long seq = activeSeq;
        AtomicBoolean cancelFlag = new AtomicBoolean(false);
        activeCancelFlag = cancelFlag;
        activeHandle = null;
        pendingProjectSpec = newSpec;
        setGenerating(true);

        final AiStudioSettings settings = providerRepository.getSettings();
        final Context appContext = requireContext().getApplicationContext();

        executor.execute(() -> {
            if (cancelFlag.get()) return;

            String resolvedApp = targetAppName;
            String resolvedPkg = targetPackageName;
            List<String> existingPerms = Collections.emptyList();
            List<String> existingActs = Collections.emptyList();
            ProjectWorkspace stagingWorkspace;

            if (targetExistingProject && existingProjectId != null) {
                stagingWorkspace = ProjectWorkspace.forSketchwareProject(existingProjectId);
                ProjectContextSnapshot snap = scanner.scanWorkspace(
                        stagingWorkspace, new ProjectContextScanner.DefaultSketchwareMetadataAdapter());
                if (!snap.getAppName().isEmpty()) resolvedApp = snap.getAppName();
                if (!snap.getPackageName().isEmpty()) resolvedPkg = snap.getPackageName();
                existingPerms = snap.getPermissions();
                existingActs = snap.getActivities();
            } else {
                File stagingDir = new File(appContext.getCacheDir(), "ai_app_builder_staging");
                File backupTmp = new File(appContext.getCacheDir(), "ai_app_builder_backups");
                stagingWorkspace = ProjectWorkspace.forDirectory("staging_new", stagingDir, null, backupTmp);
            }
            if (resolvedPkg.isEmpty()) {
                resolvedPkg = "com.example.generatedapp";
            }

            String fullPrompt = AppGenerationParser.buildAppBuilderPrompt(
                    resolvedApp, resolvedPkg, promptText, stackTags, dayNight);
            List<ChatMessage> messages = promptComposer.composeMessages(
                    settings,
                    AiGenerationMode.CREATE_APP,
                    targetExistingProject ? existingProjectId : null,
                    List.of(ChatMessage.user(fullPrompt))
            );
            if (cancelFlag.get()) return;

            AiChatRequest req = new AiChatRequest.Builder()
                    .messages(messages)
                    .temperatureOverride(provider.getTemperature())
                    .maxTokensOverride(Math.max(provider.getMaxTokens(), 4096))
                    .streamOverride(provider.isStreamingEnabled())
                    .build();

            final ProjectWorkspace diffWorkspace = stagingWorkspace;
            final List<String> permsSnapshot = existingPerms;
            final List<String> actsSnapshot = existingActs;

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
                                processGeneratedBlueprint(
                                        seq, diffWorkspace, permsSnapshot, actsSnapshot,
                                        assistantMessage.getContent());
                            }

                            @Override
                            public void onCancelled(@NonNull String partialContent) {
                                mainHandler.post(() -> {
                                    if (seq == activeSeq) setGenerating(false);
                                });
                            }

                            @Override
                            public void onError(@NonNull String sanitizedError, int httpCode) {
                                mainHandler.post(() -> {
                                    if (seq != activeSeq || !isAdded()) return;
                                    setGenerating(false);
                                    SketchwareUtil.toastError(sanitizedError);
                                    AiUiSupport.maybePromptFallback(
                                            AiAppBuilderFragment.this, providerManager, provider, sanitizedError,
                                            fallback -> {
                                                providerManager.setActiveProvider(fallback.getId());
                                                startAppGeneration();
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
                        setGenerating(false);
                        SketchwareUtil.toastError(e.getMessage() != null ? e.getMessage() : "Generation failed");
                    }
                });
            }
        });
    }

    private void processGeneratedBlueprint(long seq,
                                           @NonNull ProjectWorkspace diffWorkspace,
                                           @NonNull List<String> existingPerms,
                                           @NonNull List<String> existingActs,
                                           @NonNull String rawResponse) {
        AppGenerationParser.ParsedAppBlueprint blueprint =
                AppGenerationParser.parseAppResponse(rawResponse, existingPerms, existingActs);
        if (blueprint.parseError != null || !blueprint.hasGeneratedFiles()) {
            String msg = blueprint.parseError != null
                    ? blueprint.parseError
                    : "AI response did not include any structured project files.";
            mainHandler.post(() -> {
                if (seq != activeSeq || binding == null || !isAdded()) return;
                setGenerating(false);
                binding.builderResultCard.setVisibility(View.VISIBLE);
                binding.builderResultTitle.setText("Blueprint Parsing Issue");
                binding.builderResultSummary.setText(msg + "\n\n" + blueprint.proseFallback);
                binding.btnBuilderReviewApply.setVisibility(View.GONE);
            });
            return;
        }

        try {
            String title = !blueprint.summary.isEmpty() ? blueprint.summary : "Generated App Blueprint";
            ChangePlan plan = changePlanEngine.buildPlanFromSpecs(
                    diffWorkspace, title, blueprint.summary, blueprint.fileSpecs);
            mainHandler.post(() -> {
                if (seq != activeSeq || binding == null || !isAdded()) return;
                setGenerating(false);
                currentPlan = plan;
                binding.builderResultCard.setVisibility(View.VISIBLE);
                binding.builderResultTitle.setText(getString(
                        R.string.ai_builder_plan_ready, plan.getProposals().size()));
                StringBuilder sum = new StringBuilder(blueprint.summary);
                if (!blueprint.permissions.isEmpty()) {
                    sum.append("\nPermissions: ").append(String.join(", ", blueprint.permissions));
                }
                if (!blueprint.extraActivities.isEmpty()) {
                    sum.append("\nActivities: ").append(String.join(", ", blueprint.extraActivities));
                }
                binding.builderResultSummary.setText(sum.toString().trim());
                binding.btnBuilderReviewApply.setVisibility(View.VISIBLE);
                binding.btnBuilderReviewApply.setText(getString(
                        R.string.ai_builder_review_btn, plan.getProposals().size()));
                binding.btnBuilderOpenEditor.setVisibility(View.GONE);
            });
        } catch (Exception e) {
            mainHandler.post(() -> {
                if (seq != activeSeq || !isAdded()) return;
                setGenerating(false);
                SketchwareUtil.toastError(e.getMessage() != null ? e.getMessage() : "Failed to prepare files");
            });
        }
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
    public ProjectWorkspace resolveOrPrepareWorkspace() throws Exception {
        if (targetExistingProject && existingProjectId != null && !existingProjectId.isEmpty()) {
            return ProjectWorkspace.forSketchwareProject(existingProjectId);
        }
        SketchwareProjectCreator.NewProjectSpec spec = pendingProjectSpec;
        if (spec == null) {
            spec = new SketchwareProjectCreator.NewProjectSpec.Builder()
                    .appName(textOf(binding != null ? binding.inputAppName : null))
                    .packageName(textOf(binding != null ? binding.inputPackageName : null))
                    .build();
        }
        SketchwareProjectCreator creator = new SketchwareProjectCreator(requireContext().getApplicationContext());
        return creator.createNewProject(spec);
    }

    @Override
    public boolean isAutoBackupEnabled() {
        return providerRepository.getSettings().isAutoBackupBeforeEdit();
    }

    @Override
    public void onReviewPlanApplied(@NonNull ChangePlanEngine.ApplyResult result,
                                    @NonNull ProjectWorkspace workspace) {
        lastAppliedProjectId = workspace.getProjectId();
        if (getActivity() instanceof AiStudioActivity studio) {
            studio.setActiveProjectId(lastAppliedProjectId);
        }
        if (binding == null || !isAdded()) return;
        binding.builderResultCard.setVisibility(View.VISIBLE);
        binding.builderResultTitle.setText(getString(
                R.string.ai_builder_created_project,
                workspace.getProjectId(),
                result.appliedFiles.size()));
        binding.builderResultSummary.setText(String.join("\n", result.updatedPlan.getValidationReport()));
        binding.btnBuilderReviewApply.setVisibility(View.GONE);
        binding.btnBuilderOpenEditor.setVisibility(View.VISIBLE);
    }

    private void setGenerating(boolean busy) {
        generating = busy;
        activeHandle = busy ? activeHandle : null;
        if (binding == null) return;
        binding.builderProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        binding.btnBuilderGenerate.setText(busy ? R.string.ai_builder_stop : R.string.ai_builder_generate);
        binding.inputBuilderPrompt.setEnabled(!busy);
    }

    private void cancelGeneration() {
        if (activeCancelFlag != null) activeCancelFlag.set(true);
        if (activeHandle != null) activeHandle.cancel();
        setGenerating(false);
    }

    private List<String> collectSelectedStackTags() {
        List<String> tags = new ArrayList<>();
        if (binding == null) return tags;
        if (binding.chipStackM3.isChecked()) tags.add("Material Design 3");
        if (binding.chipStackBottomNav.isChecked()) tags.add("BottomNavigationView + Multi-Screen Navigation");
        if (binding.chipStackSqlite.isChecked()) tags.add("Offline SQLite Database + Models");
        if (binding.chipStackApi.isChecked()) tags.add("OkHttp + Gson Network Client");
        if (binding.chipStackAuth.isChecked()) tags.add("Login & Profile Screens");
        return tags;
    }

    private static String textOf(@Nullable com.google.android.material.textfield.TextInputEditText et) {
        return et != null && et.getText() != null ? et.getText().toString().trim() : "";
    }

    private static int parseIntOrDefault(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
