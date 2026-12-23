package pro.sketchware.ai.ui;

import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import a.a.a.jC;
import pro.sketchware.R;
import pro.sketchware.activities.preview.LayoutPreviewActivity;
import pro.sketchware.ai.context.ProjectMemoryStore;
import pro.sketchware.ai.design.UiLayoutInspector;
import pro.sketchware.ai.generator.AppGenerationParser;
import pro.sketchware.ai.model.AiGenerationMode;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.ChangePlan;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.FileChangeProposal;
import pro.sketchware.ai.model.ProjectContextSnapshot;
import pro.sketchware.ai.model.ProjectFileCategory;
import pro.sketchware.ai.model.ProjectFileEntry;
import pro.sketchware.ai.model.UiPreviewSummary;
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
import pro.sketchware.databinding.FragmentAiDesignerBinding;
import pro.sketchware.utility.SketchwareUtil;
import pro.sketchware.utility.ThemeUtils;

/**
 * Interactive AI UI/UX Designer supporting screen creation & redesign, live color palette
 * swatch extraction, parsed XML widget hierarchy inspection, native LayoutPreviewActivity launch,
 * and safe diff-backed application into Sketchware projects.
 */
public class AiUiDesignerFragment extends Fragment implements ChangePlanReviewBottomSheet.Host {

    private static final String ARG_PROJECT_ID = "project_id";
    private static final String STATE_PROJECT_ID = "state_project_id";
    private static final String STATE_REDESIGN = "state_redesign";
    private static final String STATE_THEME_IDX = "state_theme_idx";

    private static final String[] THEME_VARIANTS = {
            "DayNight Material 3 (Light & Dark)",
            "Dark Theme Material 3",
            "Light Theme Material 3"
    };

    private static final String[][] DESIGN_PRESETS = {
            {
                    "Sign-In Flow",
                    "Design a Material 3 login and registration screen with an outlined header block, email and password TextInputLayouts, primary submit button, and outlined secondary sign-in button on a 4dp grid."
            },
            {
                    "Analytics Workbench",
                    "Design an analytics home screen with neutral surface cards, one tabular KPI row, a primary chart container, quick action triggers, and a recent activity list."
            },
            {
                    "Product Catalog",
                    "Design an e-commerce catalog screen with search bar, horizontal category filter chips, featured banner card, and a 2-column RecyclerView item card layout."
            },
            {
                    "Settings & Profile",
                    "Design a Material 3 user profile and settings screen with compact account header, grouped hairline preference cards, MaterialSwitches, and structured labels."
            }
    };

    private FragmentAiDesignerBinding binding;
    @Nullable
    private String activeProjectId;
    private boolean redesignMode = false;
    private int themeVariantIndex = 0;

    @Nullable
    private ChangePlan currentPlan;
    @Nullable
    private String latestPreviewLayoutName;
    @Nullable
    private String latestPreviewXml;
    @Nullable
    private String latestPreviewColorsXml;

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

    public static AiUiDesignerFragment newInstance(@Nullable String projectId) {
        AiUiDesignerFragment fragment = new AiUiDesignerFragment();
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
        binding = FragmentAiDesignerBinding.inflate(inflater, container, false);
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
        activeProjectId = args != null ? args.getString(ARG_PROJECT_ID) : null;
        if (savedInstanceState != null) {
            activeProjectId = savedInstanceState.getString(STATE_PROJECT_ID, activeProjectId);
            redesignMode = savedInstanceState.getBoolean(STATE_REDESIGN, false);
            themeVariantIndex = savedInstanceState.getInt(STATE_THEME_IDX, 0);
        }

        populatePresetChips();
        setupListeners();
        binding.designerModeToggle.check(redesignMode
                ? binding.btnDesignerRedesign.getId() : binding.btnDesignerCreate.getId());
        refreshProjectAndThemeChips();

        if (activeProjectId != null && !activeProjectId.isEmpty()) {
            loadExistingLayoutForPreview("files/resource/layout/main.xml", false);
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (activeProjectId != null) {
            outState.putString(STATE_PROJECT_ID, activeProjectId);
        }
        outState.putBoolean(STATE_REDESIGN, redesignMode);
        outState.putInt(STATE_THEME_IDX, themeVariantIndex);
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

    private void populatePresetChips() {
        int marginEnd = (int) (8 * getResources().getDisplayMetrics().density);
        for (String[] preset : DESIGN_PRESETS) {
            Chip chip = new Chip(requireContext());
            chip.setText(preset[0]);
            chip.setCheckable(false);
            ViewGroup.MarginLayoutParams lp = new ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(marginEnd);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                if (binding != null && !generating) {
                    binding.inputDesignerPrompt.setText(preset[1]);
                }
            });
            binding.designerPresetsRow.addView(chip);
        }
    }

    private void setupListeners() {
        binding.chipDesignerProject.setOnClickListener(v ->
                AiUiSupport.showProjectPicker(this, executor, mainHandler, activeProjectId, scId -> {
                    activeProjectId = scId;
                    currentPlan = null;
                    refreshProjectAndThemeChips();
                    loadExistingLayoutForPreview(currentLayoutPath(), false);
                }));

        binding.chipDesignerPickLayout.setOnClickListener(v -> pickExistingProjectLayout());

        binding.chipDesignerTheme.setOnClickListener(v -> {
            themeVariantIndex = (themeVariantIndex + 1) % THEME_VARIANTS.length;
            refreshProjectAndThemeChips();
        });

        binding.designerModeToggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            redesignMode = (checkedId == binding.btnDesignerRedesign.getId());
        });

        binding.btnDesignerGenerate.setOnClickListener(v -> {
            if (generating) {
                cancelGeneration();
            } else {
                startUiGeneration();
            }
        });

        binding.btnLaunchNativePreview.setOnClickListener(v -> launchSketchwareLayoutPreview());

        binding.btnDesignerReviewApply.setOnClickListener(v -> {
            if (currentPlan == null) return;
            if (activeProjectId == null || activeProjectId.isEmpty()) {
                SketchwareUtil.toastError(getString(R.string.ai_designer_no_project_for_preview));
                binding.chipDesignerProject.performClick();
                return;
            }
            new ChangePlanReviewBottomSheet().show(getChildFragmentManager(), "ui_designer_review");
        });
    }

    private void refreshProjectAndThemeChips() {
        if (binding == null) return;
        binding.chipDesignerProject.setText(activeProjectId != null && !activeProjectId.isEmpty()
                ? getString(R.string.ai_studio_project_workspace, activeProjectId)
                : getString(R.string.ai_editor_select_project));
        binding.chipDesignerPickLayout.setEnabled(activeProjectId != null && !activeProjectId.isEmpty());
        binding.chipDesignerTheme.setText(
                getString(R.string.ai_designer_theme_polarity, THEME_VARIANTS[themeVariantIndex]));
    }

    private void pickExistingProjectLayout() {
        if (activeProjectId == null || activeProjectId.isEmpty()) {
            binding.chipDesignerProject.performClick();
            return;
        }
        final ProjectWorkspace ws = ProjectWorkspace.forSketchwareProject(activeProjectId);
        executor.execute(() -> {
            ProjectContextSnapshot snap = scanner.scanWorkspace(ws, null);
            List<String> layouts = new ArrayList<>();
            for (ProjectFileEntry entry : snap.getFiles()) {
                if (entry.getCategory() == ProjectFileCategory.LAYOUT_XML) {
                    layouts.add(entry.getRelativePath());
                }
            }
            mainHandler.post(() -> {
                if (!isAdded()) return;
                if (layouts.isEmpty()) {
                    SketchwareUtil.toast(getString(R.string.ai_editor_files_empty));
                    return;
                }
                String[] choices = layouts.toArray(new String[0]);
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.ai_designer_pick_layout)
                        .setItems(choices, (d, which) -> {
                            String chosen = choices[which];
                            if (binding != null) {
                                binding.inputLayoutPath.setText(chosen);
                                binding.designerModeToggle.check(binding.btnDesignerRedesign.getId());
                            }
                            loadExistingLayoutForPreview(chosen, true);
                        })
                        .setNegativeButton(R.string.ai_chat_cancel, null)
                        .show();
            });
        });
    }

    private void loadExistingLayoutForPreview(@NonNull String layoutRelPath, boolean toastIfMissing) {
        if (activeProjectId == null || activeProjectId.isEmpty()) return;
        final ProjectWorkspace ws = ProjectWorkspace.forSketchwareProject(activeProjectId);
        executor.execute(() -> {
            try {
                String xml = scanner.readFile(ws, layoutRelPath);
                String colorsXml = null;
                try {
                    colorsXml = scanner.readFile(ws, "files/resource/values/colors.xml");
                } catch (Exception ignored) {
                }
                UiPreviewSummary summary = UiLayoutInspector.inspectLayout(xml, colorsXml);
                final String finalColors = colorsXml;
                mainHandler.post(() -> renderPreviewCard(
                        extractLayoutBaseName(layoutRelPath), xml, finalColors, summary, false));
            } catch (Exception e) {
                if (toastIfMissing) {
                    mainHandler.post(() -> SketchwareUtil.toast("Layout not overridden on disk yet: " + layoutRelPath));
                }
            }
        });
    }

    private void startUiGeneration() {
        if (binding == null || generating) return;
        String designPrompt = binding.inputDesignerPrompt.getText() != null
                ? binding.inputDesignerPrompt.getText().toString().trim() : "";
        if (designPrompt.isEmpty()) {
            SketchwareUtil.toastError("Describe the screen layout or UI redesign you want");
            return;
        }
        AiProviderConfig provider = AiUiSupport.requireReadyProvider(this, providerManager);
        if (provider == null) return;

        String targetLayoutPath = currentLayoutPath();
        if (!targetLayoutPath.startsWith("files/resource/layout/") || !targetLayoutPath.endsWith(".xml")) {
            SketchwareUtil.toastError("Layout path must be under files/resource/layout/*.xml");
            return;
        }

        String seedHex = binding.inputSeedColor.getText() != null
                ? binding.inputSeedColor.getText().toString().trim() : "#2563EB";
        if (!seedHex.startsWith("#")) seedHex = "#" + seedHex;
        final String cleanSeedHex = seedHex;
        final boolean glass = binding.switchGlassGradients.isChecked();
        final String themeVariant = THEME_VARIANTS[themeVariantIndex];

        activeSeq++;
        final long seq = activeSeq;
        AtomicBoolean cancelFlag = new AtomicBoolean(false);
        activeCancelFlag = cancelFlag;
        activeHandle = null;
        setGenerating(true);

        final AiStudioSettings settings = providerRepository.getSettings();
        final Context appContext = requireContext().getApplicationContext();

        executor.execute(() -> {
            if (cancelFlag.get()) return;

            ProjectWorkspace ws = activeProjectId != null && !activeProjectId.isEmpty()
                    ? ProjectWorkspace.forSketchwareProject(activeProjectId)
                    : ProjectWorkspace.forDirectory("staging_ui",
                            new File(appContext.getCacheDir(), "ai_ui_staging"),
                            null,
                            new File(appContext.getCacheDir(), "ai_ui_backups"));

            String currentXml = null;
            String currentColors = null;
            if (activeProjectId != null && !activeProjectId.isEmpty()) {
                try {
                    currentXml = scanner.readFile(ws, targetLayoutPath);
                } catch (Exception ignored) {
                }
                try {
                    currentColors = scanner.readFile(ws, "files/resource/values/colors.xml");
                } catch (Exception ignored) {
                }
            }

            String fullPrompt = AppGenerationParser.buildUiDesignerPrompt(
                    targetLayoutPath,
                    redesignMode ? currentXml : null,
                    currentColors,
                    cleanSeedHex,
                    themeVariant,
                    glass,
                    designPrompt
            );

            AiGenerationMode mode = redesignMode ? AiGenerationMode.REDESIGN_UI : AiGenerationMode.CREATE_UI;
            List<ChatMessage> messages = promptComposer.composeMessages(
                    settings, mode, activeProjectId, List.of(ChatMessage.user(fullPrompt)));
            if (cancelFlag.get()) return;

            AiChatRequest req = new AiChatRequest.Builder()
                    .messages(messages)
                    .temperatureOverride(provider.getTemperature())
                    .maxTokensOverride(Math.max(provider.getMaxTokens(), 4096))
                    .streamOverride(provider.isStreamingEnabled())
                    .build();

            final String fallbackColors = currentColors;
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
                                handleGeneratedUi(seq, ws, targetLayoutPath, fallbackColors,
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
                                            AiUiDesignerFragment.this, providerManager, provider, sanitizedError,
                                            fallback -> {
                                                providerManager.setActiveProvider(fallback.getId());
                                                startUiGeneration();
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
                        SketchwareUtil.toastError(e.getMessage() != null ? e.getMessage() : "UI generation failed");
                    }
                });
            }
        });
    }

    private void handleGeneratedUi(long seq,
                                   @NonNull ProjectWorkspace ws,
                                   @NonNull String targetLayoutPath,
                                   @Nullable String existingColorsXml,
                                   @NonNull String rawResponse) {
        AiFileEditParser.ParsedEditResponse parsed = AiFileEditParser.parseResponse(rawResponse);
        if (parsed.parseError != null || !parsed.hasEdits()) {
            mainHandler.post(() -> {
                if (seq != activeSeq || !isAdded()) return;
                setGenerating(false);
                SketchwareUtil.toastError(parsed.parseError != null
                        ? parsed.parseError
                        : "Model did not output structured layout XML changes.");
            });
            return;
        }

        try {
            String title = !parsed.summary.isEmpty() ? parsed.summary : "UI Design Plan";
            ChangePlan plan = changePlanEngine.buildPlanFromSpecs(ws, title, parsed.summary, parsed.edits);

            String previewXml = null;
            String previewPath = targetLayoutPath;
            String previewColors = existingColorsXml;
            for (FileChangeProposal proposal : plan.getProposals()) {
                String path = proposal.getRelativePath();
                if (path.equals(targetLayoutPath)) {
                    previewXml = proposal.getProposedContent();
                } else if (previewXml == null && path.startsWith("files/resource/layout/") && path.endsWith(".xml")) {
                    previewXml = proposal.getProposedContent();
                    previewPath = path;
                } else if (path.equals("files/resource/values/colors.xml")) {
                    previewColors = proposal.getProposedContent();
                }
            }

            UiPreviewSummary summary = previewXml != null
                    ? UiLayoutInspector.inspectLayout(previewXml, previewColors)
                    : null;

            final String finalPath = previewPath;
            final String finalXml = previewXml;
            final String finalColors = previewColors;

            mainHandler.post(() -> {
                if (seq != activeSeq || binding == null || !isAdded()) return;
                setGenerating(false);
                currentPlan = plan;
                if (finalXml != null && summary != null) {
                    renderPreviewCard(extractLayoutBaseName(finalPath), finalXml, finalColors, summary, true);
                } else {
                    new ChangePlanReviewBottomSheet().show(getChildFragmentManager(), "ui_designer_review");
                }
            });
        } catch (Exception e) {
            mainHandler.post(() -> {
                if (seq != activeSeq || !isAdded()) return;
                setGenerating(false);
                SketchwareUtil.toastError(e.getMessage() != null ? e.getMessage() : "Unable to stage UI plan");
            });
        }
    }

    private void renderPreviewCard(@NonNull String layoutBaseName,
                                   @NonNull String xml,
                                   @Nullable String colorsXml,
                                   @NonNull UiPreviewSummary summary,
                                   boolean hasPendingPlan) {
        if (binding == null) return;
        latestPreviewLayoutName = layoutBaseName;
        latestPreviewXml = xml;
        latestPreviewColorsXml = colorsXml;

        binding.designerPreviewCard.setVisibility(View.VISIBLE);
        binding.designerValidationSummary.setText(
                summary.getValidationMessage()
                        + (summary.isUsesMaterialComponents() ? " · Material 3 components detected" : ""));
        binding.designerValidationSummary.setTextColor(ThemeUtils.getColor(
                binding.designerValidationSummary,
                summary.isValidXml() ? R.attr.colorPrimary : R.attr.colorError));

        // Render color palette swatches on a 4dp grid with 1dp outline hairlines
        binding.designerPaletteSwatches.removeAllViews();
        List<UiPreviewSummary.ColorSwatch> palette = summary.getPalette();
        binding.designerPaletteLabel.setVisibility(palette.isEmpty() ? View.GONE : View.VISIBLE);
        float density = getResources().getDisplayMetrics().density;
        int swatchSize = (int) (16 * density);
        int strokePx = Math.max(1, (int) density);
        int chipGap = (int) (8 * density);
        int outlineColor = ThemeUtils.getColor(binding.designerPreviewCard, R.attr.colorOutlineVariant);
        for (UiPreviewSummary.ColorSwatch swatch : palette) {
            Chip chip = new Chip(requireContext());
            chip.setText(swatch.getName() + " " + swatch.getHex());
            chip.setClickable(false);
            chip.setFocusable(false);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(swatch.getColorInt());
            circle.setStroke(strokePx, outlineColor);
            circle.setSize(swatchSize, swatchSize);
            chip.setChipIcon(circle);
            ViewGroup.MarginLayoutParams lp = new ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(chipGap);
            chip.setLayoutParams(lp);
            binding.designerPaletteSwatches.addView(chip);
        }

        // Render interactive parsed widget hierarchy preview
        binding.designerTreeContainer.removeAllViews();
        int padUnit = (int) (12 * density);
        int rowPad = (int) (4 * density);
        int rowCount = Math.min(summary.getNodes().size(), 45);
        for (int i = 0; i < rowCount; i++) {
            UiPreviewSummary.UiTreeNode node = summary.getNodes().get(i);
            TextView tv = new TextView(requireContext());
            StringBuilder line = new StringBuilder();
            line.append(node.getShortTag());
            if (!node.getViewId().isEmpty()) {
                line.append("  #").append(node.getViewId());
            }
            if (!node.getWidth().isEmpty() || !node.getHeight().isEmpty()) {
                line.append("  [").append(node.getWidth()).append(" x ").append(node.getHeight()).append("]");
            }
            if (!node.getDetail().isEmpty()) {
                line.append("  ").append(node.getDetail());
            }
            tv.setText(line.toString());
            tv.setTypeface(android.graphics.Typeface.MONOSPACE);
            tv.setTextSize(12f);
            tv.setPadding(node.getDepth() * padUnit, rowPad, rowPad, rowPad);
            tv.setTextColor(ThemeUtils.getColor(
                    tv, node.getDepth() == 0 ? R.attr.colorPrimary : R.attr.colorOnSurface));
            binding.designerTreeContainer.addView(tv);
        }
        if (summary.getNodes().size() > rowCount) {
            TextView more = new TextView(requireContext());
            more.setText("+ " + (summary.getNodes().size() - rowCount) + " additional views");
            more.setTextSize(12f);
            binding.designerTreeContainer.addView(more);
        }

        binding.btnLaunchNativePreview.setEnabled(summary.isValidXml());
        if (hasPendingPlan && currentPlan != null && !currentPlan.isApplied()) {
            binding.btnDesignerReviewApply.setVisibility(View.VISIBLE);
            binding.btnDesignerReviewApply.setText(getString(
                    R.string.ai_builder_review_btn, currentPlan.getProposals().size()));
        } else {
            binding.btnDesignerReviewApply.setVisibility(View.GONE);
        }
    }

    private void launchSketchwareLayoutPreview() {
        if (latestPreviewXml == null || latestPreviewXml.isEmpty()) return;
        if (activeProjectId == null || activeProjectId.isEmpty()) {
            SketchwareUtil.toastError(getString(R.string.ai_designer_no_project_for_preview));
            return;
        }
        try {
            jC.d(activeProjectId, false);
        } catch (Throwable ignored) {
        }
        Intent intent = new Intent(requireContext(), LayoutPreviewActivity.class);
        intent.putExtra("sc_id", activeProjectId);
        intent.putExtra("title", latestPreviewLayoutName != null ? latestPreviewLayoutName : "main.xml");
        intent.putExtra("xml", latestPreviewXml);
        startActivity(intent);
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
            throw new IllegalStateException("Select a Sketchware project first");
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
        binding.btnDesignerReviewApply.setVisibility(View.GONE);
        SketchwareUtil.toast("Applied " + result.appliedFiles.size() + " UI file(s) to #" + workspace.getProjectId());
    }

    private void setGenerating(boolean busy) {
        generating = busy;
        activeHandle = busy ? activeHandle : null;
        if (binding == null) return;
        binding.designerProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        binding.btnDesignerGenerate.setText(busy ? R.string.ai_builder_stop : R.string.ai_designer_generate);
        binding.inputDesignerPrompt.setEnabled(!busy);
    }

    private void cancelGeneration() {
        if (activeCancelFlag != null) activeCancelFlag.set(true);
        if (activeHandle != null) activeHandle.cancel();
        setGenerating(false);
    }

    private String currentLayoutPath() {
        String raw = binding != null && binding.inputLayoutPath.getText() != null
                ? binding.inputLayoutPath.getText().toString().trim() : "";
        return raw.isEmpty() ? "files/resource/layout/main.xml" : raw;
    }

    private static String extractLayoutBaseName(@NonNull String relPath) {
        int slash = relPath.lastIndexOf('/');
        return slash >= 0 && slash + 1 < relPath.length() ? relPath.substring(slash + 1) : relPath;
    }
}
