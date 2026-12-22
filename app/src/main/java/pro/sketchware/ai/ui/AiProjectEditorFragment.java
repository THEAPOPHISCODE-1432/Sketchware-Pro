package pro.sketchware.ai.ui;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import a.a.a.MapUtils;
import a.a.a.lC;
import io.noties.markwon.Markwon;
import pro.sketchware.R;
import pro.sketchware.ai.context.JavaXmlSymbolInspector;
import pro.sketchware.ai.context.ProjectMemoryStore;
import pro.sketchware.ai.model.AiGenerationMode;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSection;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.BackupRecord;
import pro.sketchware.ai.model.ChangePlan;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.CodeSearchMatch;
import pro.sketchware.ai.model.FileChangeProposal;
import pro.sketchware.ai.model.ProjectContextSnapshot;
import pro.sketchware.ai.model.ProjectFileCategory;
import pro.sketchware.ai.model.ProjectFileEntry;
import pro.sketchware.ai.model.ProjectMemory;
import pro.sketchware.ai.model.ProjectSymbolInfo;
import pro.sketchware.ai.network.AiChatHandle;
import pro.sketchware.ai.network.AiChatListener;
import pro.sketchware.ai.network.AiChatRequest;
import pro.sketchware.ai.network.OpenAiChatClient;
import pro.sketchware.ai.project.AiFileEditParser;
import pro.sketchware.ai.project.ChangePlanEngine;
import pro.sketchware.ai.project.ProjectBackupManager;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;
import pro.sketchware.ai.prompt.ProjectSummaryReader;
import pro.sketchware.ai.prompt.PromptComposer;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.databinding.FragmentAiProjectEditorBinding;
import pro.sketchware.databinding.ItemChangeProposalBinding;
import pro.sketchware.databinding.ItemProjectFileBinding;
import pro.sketchware.utility.SketchwareUtil;
import pro.sketchware.utility.ThemeUtils;

/**
 * Visual AI Project Editor supporting project file inspection, code search, symbol extraction,
 * ZIP backup/restore, persistent project memory, structured AI edit planning, unified diff preview,
 * per-file/batch approval, and rollback-safe application.
 */
public class AiProjectEditorFragment extends Fragment {

    private static final String ARG_PROJECT_ID = "project_id";
    private static final String STATE_PROJECT_ID = "state_project_id";
    private static final String STATE_SELECTED_FILE = "state_selected_file";
    private static final String STATE_SHOWING_CHANGES = "state_showing_changes";
    private static final int MAX_PROMPT_FILE_CHARS = 20_000;

    private FragmentAiProjectEditorBinding binding;
    @Nullable
    private String activeProjectId;
    @Nullable
    private ProjectWorkspace activeWorkspace;
    @Nullable
    private ProjectContextSnapshot currentSnapshot;
    @Nullable
    private ProjectFileEntry selectedFileEntry;
    private String selectedFileContent = "";
    @Nullable
    private ChangePlan currentPlan;

    @Nullable
    private ProjectFileCategory activeCategoryFilter = null;
    private boolean fileListExpanded = true;
    private boolean showingChangesTab = false;
    private boolean aiBusy = false;

    private AiProviderRepository providerRepository;
    private ProjectMemoryStore memoryStore;
    private PromptComposer promptComposer;
    private final ProjectContextScanner scanner = new ProjectContextScanner();
    private final ProjectContextScanner.MetadataAdapter metadataAdapter =
            new ProjectContextScanner.DefaultSketchwareMetadataAdapter();
    private final ProjectBackupManager backupManager = new ProjectBackupManager();
    private final ChangePlanEngine changePlanEngine = new ChangePlanEngine(scanner, backupManager);
    private final OpenAiChatClient chatClient = new OpenAiChatClient();

    private final ExecutorService backgroundExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Markwon markwon;

    private FileListAdapter fileListAdapter;
    private ProposalAdapter proposalAdapter;

    private long activeAiSeq = 0L;
    @Nullable
    private AiChatHandle activeAiHandle;
    private AtomicBoolean activeAiCancelled;

    public static AiProjectEditorFragment newInstance(@Nullable String projectId) {
        AiProjectEditorFragment fragment = new AiProjectEditorFragment();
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
        binding = FragmentAiProjectEditorBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Context appContext = requireContext().getApplicationContext();
        providerRepository = new AiProviderRepository(appContext);
        memoryStore = new ProjectMemoryStore(appContext);
        promptComposer = new PromptComposer(new ProjectSummaryReader.SketchwareSummarySource(), memoryStore);
        markwon = Markwon.create(appContext);

        Bundle args = getArguments();
        String initialProject = args != null ? args.getString(ARG_PROJECT_ID) : null;
        String restoreFile = null;
        if (savedInstanceState != null) {
            activeProjectId = savedInstanceState.getString(STATE_PROJECT_ID, initialProject);
            restoreFile = savedInstanceState.getString(STATE_SELECTED_FILE);
            showingChangesTab = savedInstanceState.getBoolean(STATE_SHOWING_CHANGES, false);
        } else {
            activeProjectId = initialProject;
        }

        setupAdapters();
        setupListeners();
        binding.editorViewToggle.check(showingChangesTab
                ? binding.btnViewChanges.getId() : binding.btnViewFiles.getId());

        if (activeProjectId != null && !activeProjectId.trim().isEmpty()) {
            loadProjectWorkspace(activeProjectId.trim(), restoreFile);
        } else {
            renderProjectPresenceState();
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (activeProjectId != null) {
            outState.putString(STATE_PROJECT_ID, activeProjectId);
        }
        if (selectedFileEntry != null) {
            outState.putString(STATE_SELECTED_FILE, selectedFileEntry.getRelativePath());
        }
        outState.putBoolean(STATE_SHOWING_CHANGES, showingChangesTab);
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        cancelAiTask();
        backgroundExecutor.shutdownNow();
        super.onDestroy();
    }

    private void setupAdapters() {
        fileListAdapter = new FileListAdapter(this::selectAndLoadFile);
        binding.filesRecycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.filesRecycler.setAdapter(fileListAdapter);

        proposalAdapter = new ProposalAdapter(
                (proposalId, newState) -> {
                    if (currentPlan == null) return;
                    currentPlan = changePlanEngine.setProposalApproval(currentPlan, proposalId, newState);
                    renderChangePlan();
                }
        );
        binding.proposalsRecycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.proposalsRecycler.setAdapter(proposalAdapter);
    }

    private void setupListeners() {
        binding.chipProject.setOnClickListener(v -> showProjectPicker());
        binding.btnSelectProjectEmpty.setOnClickListener(v -> showProjectPicker());
        binding.chipSearchCode.setOnClickListener(v -> showSearchDialog());
        binding.chipSymbols.setOnClickListener(v -> showSymbolsDialog());
        binding.chipBackups.setOnClickListener(v -> showBackupsDialog());
        binding.chipMemory.setOnClickListener(v -> showMemoryDialog());
        binding.chipRefresh.setOnClickListener(v -> {
            if (activeProjectId != null) {
                loadProjectWorkspace(activeProjectId,
                        selectedFileEntry != null ? selectedFileEntry.getRelativePath() : null);
            }
        });

        binding.editorViewToggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            showingChangesTab = (checkedId == binding.btnViewChanges.getId());
            updatePanelVisibility();
        });

        binding.categoryChipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            int id = checkedIds.get(0);
            if (id == binding.chipCatJava.getId()) {
                activeCategoryFilter = ProjectFileCategory.JAVA;
            } else if (id == binding.chipCatLayout.getId()) {
                activeCategoryFilter = ProjectFileCategory.LAYOUT_XML;
            } else if (id == binding.chipCatResource.getId()) {
                activeCategoryFilter = ProjectFileCategory.RESOURCE_XML;
            } else if (id == binding.chipCatConfig.getId()) {
                activeCategoryFilter = ProjectFileCategory.CONFIG;
            } else {
                activeCategoryFilter = null;
            }
            renderFilteredFiles();
        });

        binding.btnToggleFileList.setOnClickListener(v -> {
            fileListExpanded = !fileListExpanded;
            binding.filesRecycler.setVisibility(fileListExpanded ? View.VISIBLE : View.GONE);
            binding.btnToggleFileList.setText(fileListExpanded
                    ? R.string.ai_editor_toggle_hide : R.string.ai_editor_toggle_show);
        });

        binding.btnExplainFile.setOnClickListener(v -> triggerExplainSelectedFile());
        binding.btnImproveFile.setOnClickListener(v -> prefillImproveInstruction());
        binding.btnRenameFile.setOnClickListener(v -> showRenameProposalDialog());
        binding.btnDeleteFile.setOnClickListener(v -> confirmDeleteProposal());
        binding.btnCloseExplanation.setOnClickListener(v ->
                binding.aiExplanationCard.setVisibility(View.GONE));

        binding.btnAiSendOrStop.setOnClickListener(v -> {
            if (aiBusy) {
                cancelAiTask();
            } else {
                dispatchAiEditInstruction();
            }
        });

        binding.btnApproveAll.setOnClickListener(v -> {
            if (currentPlan == null) return;
            currentPlan = changePlanEngine.setAllApproval(
                    currentPlan, FileChangeProposal.ApprovalState.APPROVED);
            renderChangePlan();
        });
        binding.btnRejectAll.setOnClickListener(v -> {
            if (currentPlan == null) return;
            currentPlan = changePlanEngine.setAllApproval(
                    currentPlan, FileChangeProposal.ApprovalState.REJECTED);
            renderChangePlan();
        });
        binding.btnApplyPlan.setOnClickListener(v -> confirmAndApplyPlan());
    }

    private void loadProjectWorkspace(@NonNull String scId, @Nullable String preferredFilePath) {
        activeProjectId = scId;
        activeWorkspace = ProjectWorkspace.forSketchwareProject(scId);
        renderProjectPresenceState();

        backgroundExecutor.execute(() -> {
            ProjectContextSnapshot snapshot = scanner.scanWorkspace(activeWorkspace, metadataAdapter);
            memoryStore.syncFromSnapshot(snapshot);
            mainHandler.post(() -> {
                if (binding == null || !isAdded()) return;
                currentSnapshot = snapshot;
                renderSnapshotHeader(snapshot);
                renderFilteredFiles();

                String targetPath = preferredFilePath;
                if (targetPath == null && !snapshot.getFiles().isEmpty()) {
                    for (ProjectFileEntry entry : snapshot.getFiles()) {
                        if (entry.isReadable()) {
                            targetPath = entry.getRelativePath();
                            break;
                        }
                    }
                }
                if (targetPath != null) {
                    for (ProjectFileEntry entry : snapshot.getFiles()) {
                        if (targetPath.equals(entry.getRelativePath())) {
                            selectAndLoadFile(entry);
                            return;
                        }
                    }
                }
                clearSelectedFile();
            });
        });
    }

    private void renderProjectPresenceState() {
        if (binding == null) return;
        boolean hasProject = activeProjectId != null && !activeProjectId.isEmpty();
        binding.panelNoProject.setVisibility(hasProject ? View.GONE : View.VISIBLE);
        binding.chipSearchCode.setEnabled(hasProject);
        binding.chipSymbols.setEnabled(hasProject);
        binding.chipBackups.setEnabled(hasProject);
        binding.chipMemory.setEnabled(hasProject);
        binding.chipRefresh.setEnabled(hasProject);
        binding.editorViewToggle.setEnabled(hasProject);

        if (!hasProject) {
            binding.chipProject.setText(R.string.ai_editor_select_project);
            binding.scanSummaryText.setText(R.string.ai_editor_no_project_title);
            binding.panelFiles.setVisibility(View.GONE);
            binding.panelChanges.setVisibility(View.GONE);
        } else {
            updatePanelVisibility();
        }
    }

    private void updatePanelVisibility() {
        if (binding == null) return;
        if (activeProjectId == null || activeProjectId.isEmpty()) {
            binding.panelFiles.setVisibility(View.GONE);
            binding.panelChanges.setVisibility(View.GONE);
            return;
        }
        binding.panelFiles.setVisibility(showingChangesTab ? View.GONE : View.VISIBLE);
        binding.panelChanges.setVisibility(showingChangesTab ? View.VISIBLE : View.GONE);
    }

    private void renderSnapshotHeader(@NonNull ProjectContextSnapshot snapshot) {
        if (binding == null) return;
        String appLabel = !snapshot.getAppName().isEmpty()
                ? snapshot.getAppName()
                : (!snapshot.getWorkspaceName().isEmpty() ? snapshot.getWorkspaceName() : "Project");
        binding.chipProject.setText(getString(R.string.ai_editor_project_chip, snapshot.getProjectId(), appLabel));

        String pkgLabel = !snapshot.getPackageName().isEmpty() ? snapshot.getPackageName() : "#" + snapshot.getProjectId();
        String baseSummary = getString(
                R.string.ai_editor_scan_status,
                pkgLabel,
                snapshot.getFiles().size(),
                snapshot.getActivities().size(),
                snapshot.getLayouts().size()
        );
        if (!snapshot.getExcludedSensitivePaths().isEmpty()) {
            baseSummary += getString(
                    R.string.ai_editor_scan_excluded_suffix,
                    snapshot.getExcludedSensitivePaths().size()
            );
        }
        binding.scanSummaryText.setText(baseSummary);
    }

    private void renderFilteredFiles() {
        if (binding == null) return;
        List<ProjectFileEntry> filtered = new ArrayList<>();
        if (currentSnapshot != null) {
            for (ProjectFileEntry entry : currentSnapshot.getFiles()) {
                if (activeCategoryFilter == null) {
                    filtered.add(entry);
                } else if (activeCategoryFilter == ProjectFileCategory.CONFIG) {
                    if (entry.getCategory() == ProjectFileCategory.CONFIG
                            || entry.getCategory() == ProjectFileCategory.MANIFEST_INJECTION) {
                        filtered.add(entry);
                    }
                } else if (entry.getCategory() == activeCategoryFilter) {
                    filtered.add(entry);
                }
            }
        }
        binding.filesHeaderText.setText(getString(R.string.ai_editor_workspace_files_header, filtered.size()));
        binding.filesEmptyText.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
        String selectedPath = selectedFileEntry != null ? selectedFileEntry.getRelativePath() : "";
        fileListAdapter.submit(filtered, selectedPath);
    }

    private void selectAndLoadFile(@NonNull ProjectFileEntry entry) {
        if (activeWorkspace == null) return;
        selectedFileEntry = entry;
        renderFilteredFiles();

        binding.selectedFilePath.setText(entry.getRelativePath());
        binding.selectedFileBadge.setText(entry.getCategory().getDisplayName()
                + (entry.isEditable() ? " · Editable" : " · Read-only"));
        binding.fileActionsScroll.setVisibility(View.VISIBLE);
        binding.btnRenameFile.setEnabled(entry.isEditable());
        binding.btnDeleteFile.setEnabled(entry.isEditable());

        if (!entry.isReadable()) {
            selectedFileContent = "";
            binding.selectedFileSymbols.setVisibility(View.GONE);
            binding.selectedFileCodeScroll.setVisibility(View.GONE);
            return;
        }

        final ProjectWorkspace ws = activeWorkspace;
        backgroundExecutor.execute(() -> {
            try {
                String content = scanner.readFile(ws, entry.getRelativePath());
                ProjectSymbolInfo symbols = JavaXmlSymbolInspector.inspectFile(entry.getRelativePath(), content);
                mainHandler.post(() -> {
                    if (binding == null || !isAdded()) return;
                    selectedFileContent = content;
                    String symText = symbols.toCompactSummary();
                    if (!symText.isEmpty()) {
                        binding.selectedFileSymbols.setVisibility(View.VISIBLE);
                        binding.selectedFileSymbols.setText(symText);
                    } else {
                        binding.selectedFileSymbols.setVisibility(View.GONE);
                    }
                    binding.selectedFileCodeScroll.setVisibility(View.VISIBLE);
                    binding.selectedFileContent.setText(content);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (binding == null || !isAdded()) return;
                    selectedFileContent = "";
                    binding.selectedFileSymbols.setVisibility(View.GONE);
                    binding.selectedFileCodeScroll.setVisibility(View.VISIBLE);
                    binding.selectedFileContent.setText("Unable to preview file: " + e.getMessage());
                });
            }
        });
    }

    private void clearSelectedFile() {
        selectedFileEntry = null;
        selectedFileContent = "";
        if (binding == null) return;
        binding.selectedFilePath.setText(R.string.ai_editor_select_file_prompt);
        binding.selectedFileBadge.setText("");
        binding.selectedFileSymbols.setVisibility(View.GONE);
        binding.fileActionsScroll.setVisibility(View.GONE);
        binding.selectedFileCodeScroll.setVisibility(View.GONE);
    }

    private void triggerExplainSelectedFile() {
        if (selectedFileEntry == null || selectedFileContent.isEmpty()) return;
        runAiProjectRequest(
                AiGenerationMode.EXPLAIN_CODE,
                "Explain " + selectedFileEntry.getRelativePath() + " in detail: responsibilities, methods/components, and any issues.",
                false
        );
    }

    private void prefillImproveInstruction() {
        if (selectedFileEntry == null || binding == null) return;
        String suggestion = selectedFileEntry.getCategory() == ProjectFileCategory.LAYOUT_XML
                ? "Modernize " + selectedFileEntry.getRelativePath() + " with Material 3 styling, proper spacing, and accessibility attributes."
                : "Improve error handling, readability, and edge cases in " + selectedFileEntry.getRelativePath() + ".";
        binding.inputAiInstruction.setText(suggestion);
        binding.inputAiInstruction.requestFocus();
    }

    private void dispatchAiEditInstruction() {
        if (binding == null || aiBusy || activeWorkspace == null) return;
        String instruction = binding.inputAiInstruction.getText() != null
                ? binding.inputAiInstruction.getText().toString().trim()
                : "";
        if (instruction.isEmpty()) return;

        AiGenerationMode mode = (selectedFileEntry != null
                && selectedFileEntry.getCategory() == ProjectFileCategory.LAYOUT_XML)
                ? AiGenerationMode.REDESIGN_UI
                : AiGenerationMode.EDIT_APP;
        runAiProjectRequest(mode, instruction, true);
    }

    private void runAiProjectRequest(@NonNull AiGenerationMode mode,
                                     @NonNull String userInstruction,
                                     boolean requestStructuredPlan) {
        if (activeWorkspace == null || activeProjectId == null || aiBusy) return;

        AiProviderConfig provider = providerRepository.getActiveProvider();
        if (provider == null) {
            SketchwareUtil.toastError(getString(R.string.ai_chat_no_provider_banner));
            if (getActivity() instanceof AiStudioActivity activity) {
                activity.navigateToSection(AiStudioSection.AI_PROVIDERS);
            }
            return;
        }
        String apiKey = providerRepository.getApiKey(provider.getId());
        if (provider.getAuthType().requiresSecret() && (apiKey == null || apiKey.trim().isEmpty())) {
            SketchwareUtil.toastError(getString(R.string.ai_chat_missing_key_error, provider.getName()));
            return;
        }

        activeAiSeq++;
        final long seq = activeAiSeq;
        AtomicBoolean cancelledFlag = new AtomicBoolean(false);
        activeAiCancelled = cancelledFlag;
        activeAiHandle = null;
        setAiBusy(true);

        final ProjectWorkspace ws = activeWorkspace;
        final ProjectContextSnapshot snap = currentSnapshot;
        final ProjectFileEntry focusedFile = selectedFileEntry;
        final String focusedContent = selectedFileContent;
        final Map<String, String> customHeaders = providerRepository.getCustomHeaders(provider);
        final AiStudioSettings settings = providerRepository.getSettings();

        backgroundExecutor.execute(() -> {
            if (cancelledFlag.get()) return;

            StringBuilder promptBody = new StringBuilder();
            if (requestStructuredPlan) {
                String hint = focusedFile != null ? focusedFile.getRelativePath() : "";
                promptBody.append(AiFileEditParser.buildEditPlanInstruction(hint)).append("\n\n");
            }
            if (snap != null) {
                promptBody.append(snap.toPromptSummary()).append("\n\n");
            }
            if (focusedFile != null && !focusedContent.isEmpty()) {
                String snippet = focusedContent.length() > MAX_PROMPT_FILE_CHARS
                        ? focusedContent.substring(0, MAX_PROMPT_FILE_CHARS) + "\n... [truncated]"
                        : focusedContent;
                promptBody.append("Focused File (").append(focusedFile.getRelativePath()).append("):\n```\n")
                        .append(snippet).append("\n```\n\n");
            }
            promptBody.append("User Request: ").append(userInstruction);

            List<ChatMessage> messages = promptComposer.composeMessages(
                    settings,
                    mode,
                    ws.getProjectId(),
                    List.of(ChatMessage.user(promptBody.toString()))
            );
            if (cancelledFlag.get()) return;

            AiChatRequest req = new AiChatRequest.Builder()
                    .messages(messages)
                    .temperatureOverride(provider.getTemperature())
                    .maxTokensOverride(provider.getMaxTokens())
                    .streamOverride(provider.isStreamingEnabled())
                    .build();

            try {
                AiChatHandle handle = chatClient.sendChat(
                        provider,
                        apiKey,
                        customHeaders,
                        req,
                        new AiChatListener() {
                            @Override
                            public void onDelta(@NonNull String textDelta) {
                            }

                            @Override
                            public void onComplete(@NonNull ChatMessage assistantMessage,
                                                   @NonNull UsageInfo usage) {
                                handleAiRawResponse(seq, ws, userInstruction, assistantMessage.getContent());
                            }

                            @Override
                            public void onCancelled(@NonNull String partialContent) {
                                mainHandler.post(() -> {
                                    if (seq != activeAiSeq) return;
                                    setAiBusy(false);
                                });
                            }

                            @Override
                            public void onError(@NonNull String sanitizedError, int httpCode) {
                                mainHandler.post(() -> {
                                    if (seq != activeAiSeq || binding == null || !isAdded()) return;
                                    setAiBusy(false);
                                    SketchwareUtil.toastError(sanitizedError);
                                });
                            }
                        });
                if (seq != activeAiSeq || cancelledFlag.get()) {
                    handle.cancel();
                } else {
                    activeAiHandle = handle;
                }
            } catch (RuntimeException e) {
                mainHandler.post(() -> {
                    if (seq != activeAiSeq) return;
                    setAiBusy(false);
                    SketchwareUtil.toastError(e.getMessage() != null ? e.getMessage() : "AI request failed");
                });
            }
        });
    }

    private void handleAiRawResponse(long seq,
                                     @NonNull ProjectWorkspace ws,
                                     @NonNull String userInstruction,
                                     @NonNull String rawResponse) {
        AiFileEditParser.ParsedEditResponse parsed = AiFileEditParser.parseResponse(rawResponse);
        if (parsed.hasEdits()) {
            try {
                String title = !parsed.summary.isEmpty() ? parsed.summary : "AI Change Plan";
                ChangePlan plan = changePlanEngine.buildPlanFromSpecs(ws, title, parsed.summary, parsed.edits);
                mainHandler.post(() -> {
                    if (seq != activeAiSeq || binding == null || !isAdded()) return;
                    setAiBusy(false);
                    currentPlan = plan;
                    binding.inputAiInstruction.setText("");
                    binding.applyResultCard.setVisibility(View.GONE);
                    renderChangePlan();
                    binding.editorViewToggle.check(binding.btnViewChanges.getId());
                });
                return;
            } catch (Exception e) {
                String errText = "Could not build diff plan from AI response: " + e.getMessage()
                        + "\n\n---\n\n" + rawResponse;
                mainHandler.post(() -> showAnalysisCard(seq, errText));
                return;
            }
        }
        String display = parsed.parseError != null
                ? "**" + parsed.parseError + "**\n\n" + parsed.prose
                : parsed.prose;
        mainHandler.post(() -> showAnalysisCard(seq, display));
    }

    private void showAnalysisCard(long seq, @NonNull String markdown) {
        if (seq != activeAiSeq || binding == null || !isAdded()) return;
        setAiBusy(false);
        binding.aiExplanationCard.setVisibility(View.VISIBLE);
        markwon.setMarkdown(binding.aiExplanationText, markdown);
    }

    private void setAiBusy(boolean busy) {
        aiBusy = busy;
        activeAiHandle = busy ? activeAiHandle : null;
        if (binding == null) return;
        binding.aiProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        binding.btnAiSendOrStop.setIconResource(busy ? R.drawable.ic_mtrl_stop : R.drawable.ic_mtrl_arrow_up);
        binding.inputAiInstruction.setEnabled(!busy);
        binding.btnExplainFile.setEnabled(!busy);
        binding.btnImproveFile.setEnabled(!busy);
    }

    private void cancelAiTask() {
        if (activeAiCancelled != null) {
            activeAiCancelled.set(true);
        }
        if (activeAiHandle != null) {
            activeAiHandle.cancel();
        }
        setAiBusy(false);
    }

    private void showRenameProposalDialog() {
        if (selectedFileEntry == null || activeWorkspace == null || !selectedFileEntry.isEditable()) return;
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(requireContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);

        TextInputLayout layout = new TextInputLayout(requireContext());
        layout.setHint(getString(R.string.ai_editor_rename_hint));
        TextInputEditText input = new TextInputEditText(requireContext());
        input.setSingleLine(true);
        input.setText(selectedFileEntry.getRelativePath());
        layout.addView(input);
        box.addView(layout);

        final ProjectWorkspace ws = activeWorkspace;
        final String oldPath = selectedFileEntry.getRelativePath();
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_editor_rename_title)
                .setView(box)
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .setPositiveButton(R.string.ai_editor_tab_changes, (d, w) -> {
                    String newPath = input.getText() != null ? input.getText().toString().trim() : "";
                    if (newPath.isEmpty() || newPath.equals(oldPath)) return;
                    stageManualSingleChangePlan(
                            ws,
                            "Rename " + oldPath,
                            "Rename file to " + newPath,
                            new AiFileEditParser.AiEditSpec(
                                    FileChangeProposal.Action.RENAME,
                                    oldPath,
                                    newPath,
                                    "Manual rename requested by user",
                                    ""
                            )
                    );
                })
                .show();
    }

    private void confirmDeleteProposal() {
        if (selectedFileEntry == null || activeWorkspace == null || !selectedFileEntry.isEditable()) return;
        final ProjectWorkspace ws = activeWorkspace;
        final String targetPath = selectedFileEntry.getRelativePath();
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_editor_btn_delete)
                .setMessage(getString(R.string.ai_editor_delete_plan_msg, targetPath))
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .setPositiveButton(R.string.ai_editor_tab_changes, (d, w) ->
                        stageManualSingleChangePlan(
                                ws,
                                "Delete " + targetPath,
                                "Delete file " + targetPath,
                                new AiFileEditParser.AiEditSpec(
                                        FileChangeProposal.Action.DELETE,
                                        targetPath,
                                        "",
                                        "Manual delete requested by user",
                                        ""
                                )
                        ))
                .show();
    }

    private void stageManualSingleChangePlan(@NonNull ProjectWorkspace ws,
                                             @NonNull String title,
                                             @NonNull String summary,
                                             @NonNull AiFileEditParser.AiEditSpec spec) {
        backgroundExecutor.execute(() -> {
            try {
                ChangePlan plan = changePlanEngine.buildPlanFromSpecs(ws, title, summary, List.of(spec));
                mainHandler.post(() -> {
                    if (binding == null || !isAdded()) return;
                    currentPlan = plan;
                    binding.applyResultCard.setVisibility(View.GONE);
                    renderChangePlan();
                    binding.editorViewToggle.check(binding.btnViewChanges.getId());
                });
            } catch (Exception e) {
                mainHandler.post(() -> SketchwareUtil.toastError(
                        e.getMessage() != null ? e.getMessage() : "Unable to stage change"));
            }
        });
    }

    private void renderChangePlan() {
        if (binding == null) return;
        if (currentPlan == null || currentPlan.getProposals().isEmpty()) {
            binding.emptyPlanCard.setVisibility(View.VISIBLE);
            binding.planHeaderCard.setVisibility(View.GONE);
            binding.proposalsRecycler.setVisibility(View.GONE);
            binding.btnViewChanges.setText(R.string.ai_editor_tab_changes);
            proposalAdapter.submit(Collections.emptyList(), false);
            return;
        }

        binding.emptyPlanCard.setVisibility(View.GONE);
        binding.planHeaderCard.setVisibility(View.VISIBLE);
        binding.proposalsRecycler.setVisibility(View.VISIBLE);

        int pending = currentPlan.countByState(FileChangeProposal.ApprovalState.PENDING);
        int approved = currentPlan.countByState(FileChangeProposal.ApprovalState.APPROVED);
        int rejected = currentPlan.countByState(FileChangeProposal.ApprovalState.REJECTED);

        binding.btnViewChanges.setText(getString(
                R.string.ai_editor_tab_changes_count, currentPlan.getProposals().size()));
        binding.planTitleText.setText(currentPlan.getTitle());
        if (!currentPlan.getSummary().isEmpty()) {
            binding.planSummaryText.setVisibility(View.VISIBLE);
            binding.planSummaryText.setText(currentPlan.getSummary());
        } else {
            binding.planSummaryText.setVisibility(View.GONE);
        }
        binding.planCountsText.setText(getString(
                R.string.ai_editor_plan_counts, pending, approved, rejected));

        boolean editable = !currentPlan.isApplied();
        binding.btnApproveAll.setEnabled(editable);
        binding.btnRejectAll.setEnabled(editable);
        binding.btnApplyPlan.setEnabled(editable && approved > 0);
        proposalAdapter.submit(currentPlan.getProposals(), currentPlan.isApplied());
    }

    private void confirmAndApplyPlan() {
        if (currentPlan == null || activeWorkspace == null || currentPlan.isApplied()) return;
        int approvedCount = currentPlan.countByState(FileChangeProposal.ApprovalState.APPROVED);
        if (approvedCount <= 0) return;

        boolean autoBackup = providerRepository.getSettings().isAutoBackupBeforeEdit();
        String backupNote = autoBackup ? getString(R.string.ai_editor_confirm_apply_backup_note) : "";
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_editor_confirm_apply_title)
                .setMessage(getString(R.string.ai_editor_confirm_apply_msg, approvedCount, backupNote))
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .setPositiveButton(R.string.ai_editor_apply_approved, (d, w) ->
                        executeApplyPlan(activeWorkspace, currentPlan, autoBackup))
                .show();
    }

    private void executeApplyPlan(@NonNull ProjectWorkspace ws,
                                  @NonNull ChangePlan plan,
                                  boolean createBackup) {
        setAiBusy(true);
        backgroundExecutor.execute(() -> {
            try {
                ChangePlanEngine.ApplyResult result = changePlanEngine.applyApprovedPlan(
                        ws, plan, createBackup, memoryStore);
                ProjectContextSnapshot refreshed = scanner.scanWorkspace(ws, metadataAdapter);
                memoryStore.syncFromSnapshot(refreshed);

                mainHandler.post(() -> {
                    if (binding == null || !isAdded()) return;
                    setAiBusy(false);
                    currentPlan = result.updatedPlan;
                    currentSnapshot = refreshed;
                    renderSnapshotHeader(refreshed);
                    renderFilteredFiles();
                    renderChangePlan();
                    showApplyResultCard(result);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (binding == null || !isAdded()) return;
                    setAiBusy(false);
                    SketchwareUtil.toastError(e.getMessage() != null ? e.getMessage() : "Apply failed");
                });
            }
        });
    }

    private void showApplyResultCard(@NonNull ChangePlanEngine.ApplyResult result) {
        if (binding == null) return;
        binding.applyResultCard.setVisibility(View.VISIBLE);
        boolean warn = result.hasWarnings();
        int bgAttr = warn ? R.attr.colorErrorContainer : R.attr.colorCoolGreenContainer;
        int fgAttr = warn ? R.attr.colorOnErrorContainer : R.attr.colorOnCoolGreenContainer;
        binding.applyResultCard.setCardBackgroundColor(ThemeUtils.getColor(binding.applyResultCard, bgAttr));
        int fg = ThemeUtils.getColor(binding.applyResultCard, fgAttr);
        binding.applyResultTitle.setTextColor(fg);
        binding.applyResultBody.setTextColor(fg);

        binding.applyResultTitle.setText(warn
                ? "Applied with Validation Warnings"
                : "Applied " + result.appliedFiles.size() + " File Change(s)");

        StringBuilder body = new StringBuilder();
        if (result.backupRecord != null) {
            body.append("Backup: ").append(result.backupRecord.getFileName()).append('\n');
        }
        for (String line : result.updatedPlan.getValidationReport()) {
            body.append("• ").append(line).append('\n');
        }
        binding.applyResultBody.setText(body.toString().trim());
    }

    private void showProjectPicker() {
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
                if (!isAdded()) return;
                if (projects.isEmpty()) {
                    new MaterialAlertDialogBuilder(requireContext())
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
                    if (id.equals(activeProjectId)) {
                        checked = i;
                    }
                }
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.ai_editor_pick_project_title)
                        .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                            currentPlan = null;
                            renderChangePlan();
                            loadProjectWorkspace(ids[which], null);
                            dialog.dismiss();
                        })
                        .setNegativeButton(R.string.ai_chat_cancel, null)
                        .show();
            });
        });
    }

    private void showSearchDialog() {
        if (activeWorkspace == null) return;
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(requireContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);

        TextInputLayout layout = new TextInputLayout(requireContext());
        layout.setHint(getString(R.string.ai_editor_search_hint));
        TextInputEditText input = new TextInputEditText(requireContext());
        input.setSingleLine(true);
        layout.addView(input);
        box.addView(layout);

        final ProjectWorkspace ws = activeWorkspace;
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_editor_search_dialog_title)
                .setView(box)
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .setPositiveButton(R.string.ai_editor_search_btn, (d, w) -> {
                    String query = input.getText() != null ? input.getText().toString().trim() : "";
                    if (query.isEmpty()) return;
                    backgroundExecutor.execute(() -> {
                        List<CodeSearchMatch> matches = scanner.searchSourceCode(ws, query, false, 60);
                        mainHandler.post(() -> showSearchResultsDialog(query, matches));
                    });
                })
                .show();
    }

    private void showSearchResultsDialog(@NonNull String query, @NonNull List<CodeSearchMatch> matches) {
        if (!isAdded()) return;
        if (matches.isEmpty()) {
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.ai_editor_search_dialog_title)
                    .setMessage(getString(R.string.ai_editor_search_no_matches, query))
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        String[] labels = new String[matches.size()];
        for (int i = 0; i < matches.size(); i++) {
            CodeSearchMatch m = matches.get(i);
            labels[i] = m.getRelativePath() + ":" + m.getLineNumber() + "\n  " + m.getLinePreview();
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(query + " (" + matches.size() + ")")
                .setItems(labels, (d, which) -> openPathByName(matches.get(which).getRelativePath()))
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .show();
    }

    private void showSymbolsDialog() {
        if (activeWorkspace == null) return;
        final ProjectWorkspace ws = activeWorkspace;
        backgroundExecutor.execute(() -> {
            List<ProjectSymbolInfo> symbols = scanner.extractSymbols(ws, null);
            mainHandler.post(() -> {
                if (!isAdded()) return;
                if (symbols.isEmpty()) {
                    new MaterialAlertDialogBuilder(requireContext())
                            .setTitle(R.string.ai_editor_symbols_title)
                            .setMessage(R.string.ai_editor_symbols_empty)
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                    return;
                }
                String[] labels = new String[symbols.size()];
                for (int i = 0; i < symbols.size(); i++) {
                    ProjectSymbolInfo info = symbols.get(i);
                    String detail = info.toCompactSummary();
                    labels[i] = info.getRelativePath() + (detail.isEmpty() ? "" : "\n  " + detail);
                }
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.ai_editor_symbols_title)
                        .setItems(labels, (d, which) -> openPathByName(symbols.get(which).getRelativePath()))
                        .setNegativeButton(R.string.ai_chat_cancel, null)
                        .show();
            });
        });
    }

    private void showBackupsDialog() {
        if (activeWorkspace == null) return;
        final ProjectWorkspace ws = activeWorkspace;
        backgroundExecutor.execute(() -> {
            List<BackupRecord> backups = backupManager.listBackups(ws);
            mainHandler.post(() -> {
                if (!isAdded()) return;
                DateFormat df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.getDefault());
                MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.ai_editor_backups_title)
                        .setNeutralButton(R.string.ai_editor_backup_create_now, (d, w) -> createManualBackup(ws))
                        .setNegativeButton(R.string.ai_chat_cancel, null);

                if (backups.isEmpty()) {
                    builder.setMessage(R.string.ai_editor_backups_empty);
                } else {
                    String[] labels = new String[backups.size()];
                    for (int i = 0; i < backups.size(); i++) {
                        BackupRecord b = backups.get(i);
                        labels[i] = b.getFileName() + "\n  " + df.format(new Date(b.getCreatedAtMs()))
                                + " · " + b.getFileCount() + " files";
                    }
                    builder.setItems(labels, (d, which) -> confirmRestoreBackup(ws, backups.get(which)));
                }
                builder.show();
            });
        });
    }

    private void createManualBackup(@NonNull ProjectWorkspace ws) {
        backgroundExecutor.execute(() -> {
            try {
                BackupRecord record = backupManager.createBackup(ws, "manual");
                mainHandler.post(() -> {
                    if (!isAdded()) return;
                    SketchwareUtil.toast(getString(
                            R.string.ai_editor_backup_created,
                            record.getFileName(),
                            record.getFileCount()));
                });
            } catch (Exception e) {
                mainHandler.post(() -> SketchwareUtil.toastError(
                        e.getMessage() != null ? e.getMessage() : "Backup failed"));
            }
        });
    }

    private void confirmRestoreBackup(@NonNull ProjectWorkspace ws, @NonNull BackupRecord record) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_editor_restore_confirm_title)
                .setMessage(getString(R.string.ai_editor_restore_confirm_msg, record.getFileName()))
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .setPositiveButton(R.string.ai_editor_restore_btn, (d, w) ->
                        backgroundExecutor.execute(() -> {
                            try {
                                ProjectBackupManager.RestoreResult res =
                                        backupManager.restoreBackup(ws, record.getFileName());
                                mainHandler.post(() -> {
                                    if (!isAdded()) return;
                                    SketchwareUtil.toast(res.message);
                                    loadProjectWorkspace(ws.getProjectId(), null);
                                });
                            } catch (Exception e) {
                                mainHandler.post(() -> SketchwareUtil.toastError(
                                        e.getMessage() != null ? e.getMessage() : "Restore failed"));
                            }
                        }))
                .show();
    }

    private void showMemoryDialog() {
        if (activeProjectId == null) return;
        final String projectId = activeProjectId;
        ProjectMemory memory = memoryStore.getMemory(projectId);

        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout container = new LinearLayout(requireContext());
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, 0);

        TextView summaryView = new TextView(requireContext());
        summaryView.setText(memory.toPromptBlock());
        summaryView.setTextIsSelectable(true);
        container.addView(summaryView);

        TextInputLayout inputLayout = new TextInputLayout(requireContext());
        inputLayout.setHint(getString(R.string.ai_editor_memory_instructions_hint));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = pad / 2;
        inputLayout.setLayoutParams(lp);
        TextInputEditText instructionsEdit = new TextInputEditText(requireContext());
        instructionsEdit.setMinLines(2);
        instructionsEdit.setText(memory.getCustomInstructions());
        inputLayout.addView(instructionsEdit);
        container.addView(inputLayout);

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_editor_memory_title)
                .setView(container)
                .setPositiveButton(R.string.ai_editor_memory_save, (d, w) -> {
                    String instr = instructionsEdit.getText() != null
                            ? instructionsEdit.getText().toString().trim() : "";
                    memoryStore.updateCustomInstructions(projectId, instr);
                    SketchwareUtil.toast(getString(R.string.ai_editor_memory_saved));
                })
                .setNeutralButton(R.string.ai_editor_memory_reset, (d, w) -> confirmResetMemory(projectId))
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .show();
    }

    private void confirmResetMemory(@NonNull String projectId) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_editor_memory_reset)
                .setMessage(R.string.ai_editor_memory_reset_confirm)
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .setPositiveButton(R.string.ai_editor_memory_reset, (d, w) -> {
                    memoryStore.clearMemory(projectId);
                    SketchwareUtil.toast(getString(R.string.ai_editor_memory_cleared));
                })
                .show();
    }

    private void openPathByName(@NonNull String relPath) {
        if (currentSnapshot == null) return;
        for (ProjectFileEntry entry : currentSnapshot.getFiles()) {
            if (relPath.equals(entry.getRelativePath())) {
                if (showingChangesTab && binding != null) {
                    binding.editorViewToggle.check(binding.btnViewFiles.getId());
                }
                selectAndLoadFile(entry);
                return;
            }
        }
    }

    private static class FileListAdapter extends RecyclerView.Adapter<FileListAdapter.ViewHolder> {

        interface OnFileClickListener {
            void onFileSelected(@NonNull ProjectFileEntry entry);
        }

        private final List<ProjectFileEntry> items = new ArrayList<>();
        private final OnFileClickListener listener;
        private String selectedPath = "";

        FileListAdapter(@NonNull OnFileClickListener listener) {
            this.listener = listener;
        }

        void submit(@NonNull List<ProjectFileEntry> entries, @NonNull String selectedPath) {
            this.items.clear();
            this.items.addAll(entries);
            this.selectedPath = selectedPath;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemProjectFileBinding b = ItemProjectFileBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new ViewHolder(b);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            ProjectFileEntry entry = items.get(position);
            boolean isSelected = entry.getRelativePath().equals(selectedPath);
            holder.binding.filePath.setText(entry.getRelativePath());
            holder.binding.filePath.setTextColor(ThemeUtils.getColor(
                    holder.itemView, isSelected ? R.attr.colorPrimary : R.attr.colorOnSurface));
            holder.binding.fileMeta.setText(
                    entry.getCategory().getDisplayName()
                            + " · " + entry.getSizeBytes() + " B"
                            + (entry.isEditable() ? "" : " · read-only"));
            holder.itemView.setOnClickListener(v -> listener.onFileSelected(entry));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            final ItemProjectFileBinding binding;

            ViewHolder(ItemProjectFileBinding binding) {
                super(binding.getRoot());
                this.binding = binding;
            }
        }
    }

    private static class ProposalAdapter extends RecyclerView.Adapter<ProposalAdapter.ViewHolder> {

        interface OnApprovalChangeListener {
            void onApprovalChanged(@NonNull String proposalId,
                                   @NonNull FileChangeProposal.ApprovalState newState);
        }

        private final List<FileChangeProposal> items = new ArrayList<>();
        private final OnApprovalChangeListener listener;
        private boolean lockedApplied = false;

        ProposalAdapter(@NonNull OnApprovalChangeListener listener) {
            this.listener = listener;
        }

        void submit(@NonNull List<FileChangeProposal> proposals, boolean applied) {
            this.items.clear();
            this.items.addAll(proposals);
            this.lockedApplied = applied;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemChangeProposalBinding b = ItemChangeProposalBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new ViewHolder(b);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            FileChangeProposal p = items.get(position);
            holder.binding.proposalActionChip.setText(p.getAction().name());
            holder.binding.proposalStats.setText("+" + p.getAddedLines() + "  -" + p.getRemovedLines());
            holder.binding.proposalPath.setText(p.getDisplayPath());

            if (!p.getReason().isEmpty()) {
                holder.binding.proposalReason.setVisibility(View.VISIBLE);
                holder.binding.proposalReason.setText(p.getReason());
            } else {
                holder.binding.proposalReason.setVisibility(View.GONE);
            }

            holder.binding.proposalDiffText.setText(formatColoredDiff(holder.itemView, p.getUnifiedDiff()));

            holder.binding.proposalApprovalGroup.clearOnButtonCheckedListeners();
            int checkedBtn = switch (p.getApprovalState()) {
                case APPROVED -> holder.binding.btnProposalApprove.getId();
                case REJECTED -> holder.binding.btnProposalReject.getId();
                case PENDING -> holder.binding.btnProposalPending.getId();
            };
            holder.binding.proposalApprovalGroup.check(checkedBtn);

            boolean buttonsEnabled = !lockedApplied;
            holder.binding.btnProposalPending.setEnabled(buttonsEnabled);
            holder.binding.btnProposalApprove.setEnabled(buttonsEnabled);
            holder.binding.btnProposalReject.setEnabled(buttonsEnabled);

            holder.binding.proposalApprovalGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
                if (!isChecked || lockedApplied) return;
                FileChangeProposal.ApprovalState next;
                if (checkedId == holder.binding.btnProposalApprove.getId()) {
                    next = FileChangeProposal.ApprovalState.APPROVED;
                } else if (checkedId == holder.binding.btnProposalReject.getId()) {
                    next = FileChangeProposal.ApprovalState.REJECTED;
                } else {
                    next = FileChangeProposal.ApprovalState.PENDING;
                }
                if (next != p.getApprovalState()) {
                    listener.onApprovalChanged(p.getId(), next);
                }
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        private static CharSequence formatColoredDiff(@NonNull View view, @NonNull String diff) {
            SpannableStringBuilder ssb = new SpannableStringBuilder(diff);
            int addBg = ThemeUtils.getColor(view, R.attr.colorCoolGreenContainer);
            int addFg = ThemeUtils.getColor(view, R.attr.colorOnCoolGreenContainer);
            int delBg = ThemeUtils.getColor(view, R.attr.colorErrorContainer);
            int delFg = ThemeUtils.getColor(view, R.attr.colorOnErrorContainer);
            int metaFg = ThemeUtils.getColor(view, R.attr.colorPrimary);

            int idx = 0;
            int len = diff.length();
            while (idx < len) {
                int lineEnd = diff.indexOf('\n', idx);
                if (lineEnd < 0) lineEnd = len;
                if (idx < lineEnd) {
                    String line = diff.substring(idx, lineEnd);
                    if (line.startsWith("@@") || line.startsWith("--- ") || line.startsWith("+++ ")) {
                        ssb.setSpan(new ForegroundColorSpan(metaFg), idx, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    } else if (line.startsWith("+")) {
                        ssb.setSpan(new BackgroundColorSpan(addBg), idx, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        ssb.setSpan(new ForegroundColorSpan(addFg), idx, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    } else if (line.startsWith("-")) {
                        ssb.setSpan(new BackgroundColorSpan(delBg), idx, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        ssb.setSpan(new ForegroundColorSpan(delFg), idx, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                }
                idx = lineEnd + 1;
            }
            return ssb;
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            final ItemChangeProposalBinding binding;

            ViewHolder(ItemChangeProposalBinding binding) {
                super(binding.getRoot());
                this.binding = binding;
            }
        }
    }
}
