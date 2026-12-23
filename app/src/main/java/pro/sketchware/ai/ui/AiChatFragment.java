package pro.sketchware.ai.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import io.noties.markwon.Markwon;
import pro.sketchware.R;
import pro.sketchware.ai.chat.ChatHistoryRepository;
import pro.sketchware.ai.context.ProjectMemoryStore;
import pro.sketchware.ai.mcp.McpConnectionManager;
import pro.sketchware.ai.model.AiGenerationMode;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSection;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.AiToolDefinition;
import pro.sketchware.ai.model.ChatConversation;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.ReasoningEffort;
import pro.sketchware.ai.model.ToolCallRequest;
import pro.sketchware.ai.network.AiChatHandle;
import pro.sketchware.ai.network.AiChatListener;
import pro.sketchware.ai.network.AiChatRequest;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;
import pro.sketchware.ai.prompt.ProjectSummaryReader;
import pro.sketchware.ai.prompt.PromptComposer;
import pro.sketchware.ai.prompt.SlashCommand;
import pro.sketchware.ai.prompt.SlashCommandRegistry;
import pro.sketchware.ai.providers.AIProviderManager;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.providers.SessionUsageTracker;
import pro.sketchware.ai.tools.AgentToolLoopCoordinator;
import pro.sketchware.databinding.FragmentAiChatBinding;
import pro.sketchware.databinding.ItemChatMessageBinding;
import pro.sketchware.utility.SketchwareUtil;
import pro.sketchware.utility.ThemeUtils;

/**
 * Multi-turn streaming AI chat interface backed by OpenAI-compatible/Custom URL providers,
 * bounded project-aware prompt composition, Markdown rendering, history, cancel, and retry.
 */
public class AiChatFragment extends Fragment {

    private static final String ARG_PROJECT_ID = "project_id";
    private static final String STATE_PROJECT_ID = "state_project_id";
    private static final String STATE_CONVERSATION_ID = "state_conversation_id";
    private static final String STATE_MODEL_OVERRIDE = "state_model_override";
    private static final String STATE_TOOLS_ENABLED = "state_tools_enabled";
    private static final long STREAM_UI_THROTTLE_MS = 75L;
    private static final Object PAYLOAD_STREAM_UPDATE = new Object();

    private FragmentAiChatBinding binding;
    @Nullable
    private String projectId;
    @Nullable
    private String modelOverride;
    @Nullable
    private ReasoningEffort reasoningOverride;
    private boolean toolsEnabled = true;

    private AiProviderRepository providerRepository;
    private AIProviderManager providerManager;
    private SlashCommandRegistry slashCommands;
    private ChatHistoryRepository historyRepository;
    private final AgentToolLoopCoordinator toolCoordinator = new AgentToolLoopCoordinator();
    private final McpConnectionManager mcpManager = McpConnectionManager.getInstance();
    private final ProjectSummaryReader.SummarySource summarySource =
            new ProjectSummaryReader.SketchwareSummarySource();
    private PromptComposer promptComposer;
    private final ExecutorService backgroundExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private ChatConversation currentConversation;
    private final List<ChatMessage> displayedMessages = new ArrayList<>();
    private ChatMessageAdapter adapter;

    private final Object streamLock = new Object();
    private final StringBuilder streamBuffer = new StringBuilder();
    private boolean flushScheduled = false;
    private long lastStreamUiUpdateMs = 0L;
    private long activeRequestSeq = 0L;
    private AtomicBoolean activeRequestCancelled;
    @Nullable
    private AiChatHandle activeHandle;
    private int streamingAdapterIndex = -1;
    private boolean isStreaming = false;
    private String activeStreamModelId = "";

    private final Runnable streamFlushRunnable = new Runnable() {
        @Override
        public void run() {
            String snapshot;
            long seq;
            synchronized (streamLock) {
                flushScheduled = false;
                snapshot = streamBuffer.toString();
                seq = activeRequestSeq;
                lastStreamUiUpdateMs = SystemClock.uptimeMillis();
            }
            applyStreamingSnapshot(seq, snapshot);
        }
    };

    public static AiChatFragment newInstance(@Nullable String projectId) {
        AiChatFragment fragment = new AiChatFragment();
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
        binding = FragmentAiChatBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Bundle args = getArguments();
        projectId = args != null ? args.getString(ARG_PROJECT_ID) : null;
        if (savedInstanceState != null) {
            projectId = savedInstanceState.getString(STATE_PROJECT_ID, projectId);
            toolsEnabled = savedInstanceState.getBoolean(STATE_TOOLS_ENABLED, true);
        }

        Context appContext = requireContext().getApplicationContext();
        providerManager = new AIProviderManager(appContext);
        providerRepository = providerManager.getRepository();
        historyRepository = new ChatHistoryRepository(appContext);
        promptComposer = new PromptComposer(summarySource, new ProjectMemoryStore(appContext));
        slashCommands = new SlashCommandRegistry(new AiProviderRepository.SharedPrefsConfigStorage(appContext));

        adapter = new ChatMessageAdapter(requireContext(), this::copyMessageToClipboard);
        LinearLayoutManager layoutManager = new LinearLayoutManager(requireContext());
        binding.chatRecycler.setLayoutManager(layoutManager);
        binding.chatRecycler.setAdapter(adapter);

        restoreOrInitConversation(savedInstanceState);
        setupListeners();
        loadProjectContextBanner();
        refreshControlChips();
        renderMessages(false);
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshControlChips();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (projectId != null) {
            outState.putString(STATE_PROJECT_ID, projectId);
        }
        if (currentConversation != null) {
            outState.putString(STATE_CONVERSATION_ID, currentConversation.getId());
        }
        if (modelOverride != null && !modelOverride.isEmpty()) {
            outState.putString(STATE_MODEL_OVERRIDE, modelOverride);
        }
        outState.putBoolean(STATE_TOOLS_ENABLED, toolsEnabled);
    }

    @Override
    public void onDestroyView() {
        mainHandler.removeCallbacks(streamFlushRunnable);
        binding = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        cancelActiveRequest(false);
        backgroundExecutor.shutdownNow();
        super.onDestroy();
    }

    private void restoreOrInitConversation(@Nullable Bundle savedInstanceState) {
        String restoreId = savedInstanceState != null ? savedInstanceState.getString(STATE_CONVERSATION_ID) : null;
        if (savedInstanceState != null) {
            modelOverride = savedInstanceState.getString(STATE_MODEL_OVERRIDE);
        }
        ChatConversation loaded = restoreId != null ? historyRepository.getConversation(restoreId) : null;
        if (loaded == null) {
            List<ChatConversation> existing = historyRepository.listConversations(projectId);
            if (!existing.isEmpty()) {
                loaded = existing.get(0);
            }
        }
        if (loaded == null) {
            loaded = new ChatConversation.Builder()
                    .projectId(projectId != null ? projectId : "")
                    .mode(AiGenerationMode.GENERAL_CHAT)
                    .build();
        }
        setCurrentConversation(loaded);
    }

    private void setCurrentConversation(@NonNull ChatConversation conversation) {
        this.currentConversation = conversation;
        displayedMessages.clear();
        for (ChatMessage msg : conversation.getMessages()) {
            if (msg.getRole() != ChatMessage.Role.SYSTEM) {
                displayedMessages.add(msg);
            }
        }
        streamingAdapterIndex = -1;
    }

    private void setupListeners() {
        binding.chipChatProject.setOnClickListener(v -> {
            if (isStreaming) return;
            AiUiSupport.showProjectPicker(this, backgroundExecutor, mainHandler, projectId, scId -> {
                projectId = scId;
                restoreOrInitConversation(null);
                loadProjectContextBanner();
                refreshControlChips();
                renderMessages(false);
            });
        });
        binding.chipProvider.setOnClickListener(v -> showProviderPicker());
        binding.chipModel.setOnClickListener(v -> showModelOverrideDialog());
        binding.chipMode.setOnClickListener(v -> showModePicker());
        binding.chipEffort.setOnClickListener(v -> showReasoningEffortPicker());
        binding.chipSlash.setOnClickListener(v -> showSlashCommandPicker());
        binding.chipTools.setOnClickListener(v -> {
            if (isStreaming) return;
            toolsEnabled = !toolsEnabled;
            refreshControlChips();
        });
        binding.chipHistory.setOnClickListener(v -> showHistoryDialog());
        binding.chipNewChat.setOnClickListener(v -> startNewConversation());
        binding.btnConfigureProvider.setOnClickListener(v -> navigateToProviders());
        binding.btnRetry.setOnClickListener(v -> retryLastTurn());
        binding.btnSendOrStop.setOnClickListener(v -> {
            if (isStreaming) {
                cancelActiveRequest(true);
            } else {
                sendCurrentPrompt();
            }
        });
    }

    private void navigateToProviders() {
        if (getActivity() instanceof AiStudioActivity activity) {
            activity.navigateToSection(AiStudioSection.AI_PROVIDERS);
        }
    }

    private void loadProjectContextBanner() {
        if (projectId == null || projectId.trim().isEmpty()) {
            binding.contextStatusText.setText(R.string.ai_chat_global_context_on);
            return;
        }
        binding.contextStatusText.setText(getString(R.string.ai_chat_project_context_on, projectId));
        final String targetProjectId = projectId;
        backgroundExecutor.execute(() -> {
            ProjectSummaryReader.ProjectSummary summary = summarySource.readSummary(targetProjectId);
            if (summary == null || !isAdded()) return;
            mainHandler.post(() -> {
                if (binding == null || !isAdded()) return;
                String label = summary.appName.isEmpty() ? ("#" + summary.projectId) : summary.appName;
                if (!summary.packageName.isEmpty()) {
                    binding.contextStatusText.setText(
                            getString(R.string.ai_chat_project_context_on, label + " (" + summary.packageName + ")"));
                } else {
                    binding.contextStatusText.setText(
                            getString(R.string.ai_chat_project_context_on, label));
                }
            });
        });
    }

    private void refreshControlChips() {
        if (binding == null) return;
        AiProviderConfig active = providerManager.getActiveOrSelectedProvider();
        if (active == null) {
            binding.noProviderBanner.setVisibility(View.VISIBLE);
            binding.chipProvider.setText(R.string.ai_chat_provider_select);
            binding.chipModel.setText(R.string.ai_chat_no_provider);
            binding.chipModel.setEnabled(false);
        } else {
            binding.noProviderBanner.setVisibility(View.GONE);
            binding.chipProvider.setText(active.getName());
            String effectiveModel = resolveEffectiveModel(active);
            String modelLabel = effectiveModel.isEmpty() ? "-" : effectiveModel;
            binding.chipModel.setText(getString(R.string.ai_chat_model_chip, modelLabel));
            binding.chipModel.setEnabled(!isStreaming);
        }

        AiGenerationMode mode = currentConversation != null
                ? currentConversation.getMode()
                : AiGenerationMode.GENERAL_CHAT;
        binding.chipMode.setText(getString(R.string.ai_chat_mode_chip, mode.getDisplayName()));

        ReasoningEffort effectiveEffort = reasoningOverride != null
                ? reasoningOverride
                : (active != null ? active.getReasoningEffort() : ReasoningEffort.DEFAULT);
        binding.chipEffort.setText(getString(R.string.ai_chat_effort_chip, effectiveEffort.getDisplayName()));

        if (active != null) {
            String usageSummary = SessionUsageTracker.getInstance().formatCompactSummary(active.getId());
            if (!usageSummary.isEmpty() && binding.contextStatusText.getText() != null) {
                String baseCtx = projectId == null || projectId.trim().isEmpty()
                        ? getString(R.string.ai_chat_global_context_on)
                        : getString(R.string.ai_chat_project_context_on, projectId);
                binding.contextStatusText.setText(baseCtx + "  •  " + usageSummary);
            }
        }

        boolean hasProject = projectId != null && !projectId.trim().isEmpty();
        binding.chipChatProject.setText(hasProject
                ? getString(R.string.ai_studio_project_workspace, projectId)
                : getString(R.string.ai_editor_select_project));

        int mcpTools = mcpManager.listAllConnectedTools().size();
        if (!toolsEnabled) {
            binding.chipTools.setText(R.string.ai_chat_tools_off);
        } else {
            String toolScope = hasProject
                    ? (mcpTools > 0 ? "Project + " + mcpTools + " MCP" : "Project")
                    : (mcpTools > 0 ? mcpTools + " MCP" : "Project (pick project)");
            binding.chipTools.setText(getString(R.string.ai_chat_tools_ready, toolScope));
        }

        boolean controlsEnabled = !isStreaming;
        binding.chipChatProject.setEnabled(controlsEnabled);
        binding.chipProvider.setEnabled(controlsEnabled);
        binding.chipMode.setEnabled(controlsEnabled);
        binding.chipEffort.setEnabled(controlsEnabled);
        binding.chipSlash.setEnabled(controlsEnabled);
        binding.chipTools.setEnabled(controlsEnabled);
        binding.chipHistory.setEnabled(controlsEnabled);
        binding.chipNewChat.setEnabled(controlsEnabled);
        updateComposerControls();
    }

    private void updateComposerControls() {
        if (binding == null) return;
        binding.streamingProgress.setVisibility(isStreaming ? View.VISIBLE : View.GONE);
        binding.btnSendOrStop.setIconResource(isStreaming ? R.drawable.ic_mtrl_stop : R.drawable.ic_mtrl_arrow_up);
        binding.btnSendOrStop.setContentDescription(getString(
                isStreaming ? R.string.ai_chat_stop : R.string.ai_chat_send));
        binding.inputPrompt.setEnabled(!isStreaming);

        boolean canRetry = !isStreaming && hasRetryableTurn();
        binding.btnRetry.setVisibility(canRetry ? View.VISIBLE : View.GONE);
    }

    private boolean hasRetryableTurn() {
        for (int i = displayedMessages.size() - 1; i >= 0; i--) {
            if (displayedMessages.get(i).getRole() == ChatMessage.Role.USER) {
                return true;
            }
        }
        return false;
    }

    private String resolveEffectiveModel(@NonNull AiProviderConfig provider) {
        if (modelOverride != null && !modelOverride.trim().isEmpty()) {
            return modelOverride.trim();
        }
        return provider.getModelId();
    }

    private void renderMessages(boolean scrollToBottom) {
        if (binding == null) return;
        boolean empty = displayedMessages.isEmpty();
        binding.emptyChatCard.setVisibility(empty ? View.VISIBLE : View.GONE);
        adapter.submit(displayedMessages);
        if (scrollToBottom && !displayedMessages.isEmpty()) {
            binding.chatRecycler.scrollToPosition(displayedMessages.size() - 1);
        }
        updateComposerControls();
    }

    private void sendCurrentPrompt() {
        if (binding == null || isStreaming) return;
        String prompt = binding.inputPrompt.getText() != null
                ? binding.inputPrompt.getText().toString().trim()
                : "";
        if (prompt.isEmpty()) return;

        AiProviderConfig active = AiUiSupport.requireReadyProvider(this, providerManager);
        if (active == null) {
            return;
        }

        String effectiveModel = resolveEffectiveModel(active);
        if (effectiveModel.isEmpty()) {
            showModelOverrideDialog();
            return;
        }

        binding.inputPrompt.setText("");
        ChatMessage userMessage = ChatMessage.user(prompt);
        List<ChatMessage> nextMessages = new ArrayList<>(displayedMessages);
        nextMessages.add(userMessage);
        currentConversation = currentConversation.toBuilder()
                .messages(nextMessages)
                .build();
        currentConversation = historyRepository.saveConversation(currentConversation);

        displayedMessages.clear();
        displayedMessages.addAll(currentConversation.getMessages());
        dispatchCompletion(active, effectiveModel, filterSendableHistory(currentConversation.getMessages()));
    }

    private void retryLastTurn() {
        if (isStreaming || displayedMessages.isEmpty()) return;
        AiProviderConfig active = AiUiSupport.requireReadyProvider(this, providerManager);
        if (active == null) {
            return;
        }
        String effectiveModel = resolveEffectiveModel(active);
        if (effectiveModel.isEmpty()) {
            showModelOverrideDialog();
            return;
        }

        List<ChatMessage> trimmed = new ArrayList<>(displayedMessages);
        while (!trimmed.isEmpty() && trimmed.get(trimmed.size() - 1).getRole() != ChatMessage.Role.USER) {
            trimmed.remove(trimmed.size() - 1);
        }
        if (trimmed.isEmpty()) return;

        currentConversation = historyRepository.saveConversation(
                currentConversation.toBuilder().messages(trimmed).build());
        displayedMessages.clear();
        displayedMessages.addAll(trimmed);
        dispatchCompletion(active, effectiveModel, filterSendableHistory(trimmed));
    }

    @NonNull
    private static List<ChatMessage> filterSendableHistory(@NonNull List<ChatMessage> source) {
        List<ChatMessage> clean = new ArrayList<>(source.size());
        for (ChatMessage msg : source) {
            if (msg.getStatus() == ChatMessage.Status.ERROR || msg.getStatus() == ChatMessage.Status.STREAMING) {
                continue;
            }
            if (msg.getRole() == ChatMessage.Role.ASSISTANT
                    && msg.getContent().isEmpty()
                    && msg.getToolCalls().isEmpty()) {
                continue;
            }
            clean.add(msg);
        }
        return clean;
    }

    private void dispatchCompletion(@NonNull AiProviderConfig provider,
                                    @NonNull String effectiveModel,
                                    @NonNull List<ChatMessage> historyForPrompt) {
        final long seq;
        synchronized (streamLock) {
            activeRequestSeq++;
            seq = activeRequestSeq;
            streamBuffer.setLength(0);
            flushScheduled = false;
            lastStreamUiUpdateMs = 0L;
        }
        mainHandler.removeCallbacks(streamFlushRunnable);

        AtomicBoolean cancelFlag = new AtomicBoolean(false);
        activeRequestCancelled = cancelFlag;
        activeHandle = null;
        activeStreamModelId = effectiveModel;
        isStreaming = true;

        ChatMessage streamingPlaceholder = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, "")
                .modelId(effectiveModel)
                .status(ChatMessage.Status.STREAMING)
                .build();
        displayedMessages.add(streamingPlaceholder);
        streamingAdapterIndex = displayedMessages.size() - 1;
        renderMessages(true);
        refreshControlChips();

        final AiStudioSettings settings = providerRepository.getSettings();
        final AiGenerationMode mode = currentConversation.getMode();
        executeChatRound(seq, cancelFlag, provider, effectiveModel, settings, mode,
                null, Collections.emptyMap(), new ArrayList<>(historyForPrompt), new ArrayList<>(), 0);
    }

    private void executeChatRound(long seq,
                                  @NonNull AtomicBoolean cancelFlag,
                                  @NonNull AiProviderConfig provider,
                                  @NonNull String effectiveModel,
                                  @NonNull AiStudioSettings settings,
                                  @NonNull AiGenerationMode mode,
                                  @Nullable String apiKey,
                                  @NonNull Map<String, String> customHeaders,
                                  @NonNull List<ChatMessage> workingHistory,
                                  @NonNull List<String> usedToolLabels,
                                  int round) {
        backgroundExecutor.execute(() -> {
            if (cancelFlag.get()) {
                return;
            }
            List<ChatMessage> preparedHistory = new ArrayList<>(workingHistory.size());
            for (ChatMessage m : workingHistory) {
                if (m.getRole() == ChatMessage.Role.USER) {
                    String expanded = slashCommands.expandIfCommand(m.getContent());
                    expanded = promptComposer.expandUserPrompt(settings, projectId, expanded);
                    if (!expanded.equals(m.getContent())) {
                        preparedHistory.add(m.toBuilder().content(expanded).build());
                    } else {
                        preparedHistory.add(m);
                    }
                } else {
                    preparedHistory.add(m);
                }
            }
            List<ChatMessage> composed = promptComposer.composeMessages(
                    settings, mode, projectId, preparedHistory);
            List<AiToolDefinition> tools = round < AgentToolLoopCoordinator.MAX_TOOL_ROUNDS
                    ? toolCoordinator.collectAvailableTools(toolsEnabled, projectId)
                    : Collections.emptyList();
            if (cancelFlag.get()) {
                return;
            }

            AiChatRequest request = new AiChatRequest.Builder()
                    .messages(composed)
                    .tools(tools)
                    .modelOverride(effectiveModel)
                    .temperatureOverride(provider.getTemperature())
                    .maxTokensOverride(provider.getMaxTokens())
                    .streamOverride(provider.isStreamingEnabled())
                    .reasoningEffortOverride(reasoningOverride != null ? reasoningOverride : provider.getReasoningEffort())
                    .build();

            try {
                AiChatHandle handle = providerManager.sendChat(
                        provider,
                        request,
                        new AiChatListener() {
                            @Override
                            public void onDelta(@NonNull String textDelta) {
                                boolean schedule = false;
                                boolean immediate = false;
                                synchronized (streamLock) {
                                    if (seq != activeRequestSeq) return;
                                    streamBuffer.append(textDelta);
                                    long elapsed = SystemClock.uptimeMillis() - lastStreamUiUpdateMs;
                                    if (!flushScheduled) {
                                        if (elapsed >= STREAM_UI_THROTTLE_MS) {
                                            immediate = true;
                                            lastStreamUiUpdateMs = SystemClock.uptimeMillis();
                                        } else {
                                            flushScheduled = true;
                                            schedule = true;
                                        }
                                    }
                                }
                                if (immediate) {
                                    mainHandler.post(streamFlushRunnable);
                                } else if (schedule) {
                                    mainHandler.postDelayed(streamFlushRunnable, STREAM_UI_THROTTLE_MS);
                                }
                            }

                            @Override
                            public void onComplete(@NonNull ChatMessage assistantMessage,
                                                   @NonNull UsageInfo usage) {
                                mainHandler.removeCallbacks(streamFlushRunnable);
                                if (!assistantMessage.getToolCalls().isEmpty()
                                        && round < AgentToolLoopCoordinator.MAX_TOOL_ROUNDS
                                        && !cancelFlag.get()) {
                                    mainHandler.post(() -> handleToolCallsRound(
                                            seq, cancelFlag, provider, effectiveModel, settings, mode,
                                            apiKey, customHeaders, workingHistory, usedToolLabels,
                                            round, assistantMessage));
                                    return;
                                }
                                ChatMessage finalized = finalizeAssistantWithToolSummary(
                                        assistantMessage, usedToolLabels);
                                mainHandler.post(() -> finishStreamingSuccess(seq, finalized));
                            }

                            @Override
                            public void onCancelled(@NonNull String partialContent) {
                                mainHandler.removeCallbacks(streamFlushRunnable);
                                mainHandler.post(() -> finishStreamingCancelled(seq, partialContent));
                            }

                            @Override
                            public void onError(@NonNull String sanitizedError, int httpCode) {
                                mainHandler.removeCallbacks(streamFlushRunnable);
                                mainHandler.post(() -> {
                                    finishStreamingError(seq, sanitizedError);
                                    AiUiSupport.maybePromptFallbackOrAlternateModel(
                                            AiChatFragment.this, providerManager, provider,
                                            effectiveModel, sanitizedError, httpCode,
                                            fallback -> {
                                                providerManager.setActiveProvider(fallback.getId());
                                                modelOverride = null;
                                                refreshControlChips();
                                                retryLastTurn();
                                            },
                                            alternate -> {
                                                modelOverride = alternate.getId();
                                                refreshControlChips();
                                                retryLastTurn();
                                            });
                                });
                            }
                        });
                synchronized (streamLock) {
                    if (seq != activeRequestSeq || cancelFlag.get()) {
                        handle.cancel();
                    } else {
                        activeHandle = handle;
                    }
                }
            } catch (RuntimeException e) {
                String msg = e.getMessage() != null ? e.getMessage() : "Failed to dispatch AI request";
                mainHandler.post(() -> finishStreamingError(seq, msg));
            }
        });
    }

    private void handleToolCallsRound(long seq,
                                      @NonNull AtomicBoolean cancelFlag,
                                      @NonNull AiProviderConfig provider,
                                      @NonNull String effectiveModel,
                                      @NonNull AiStudioSettings settings,
                                      @NonNull AiGenerationMode mode,
                                      @Nullable String apiKey,
                                      @NonNull Map<String, String> customHeaders,
                                      @NonNull List<ChatMessage> workingHistory,
                                      @NonNull List<String> usedToolLabels,
                                      int round,
                                      @NonNull ChatMessage assistantToolCallMessage) {
        synchronized (streamLock) {
            if (seq != activeRequestSeq || cancelFlag.get()) return;
        }
        if (!isAdded() || binding == null) return;

        List<ToolCallRequest> calls = assistantToolCallMessage.getToolCalls();
        applyStreamingSnapshot(seq, getString(R.string.ai_chat_tools_running, calls.size()));

        AgentToolLoopCoordinator.BatchEvaluation eval = toolCoordinator.evaluateBatch(calls);
        if (!eval.requiresUserApproval()) {
            executeToolBatchAndContinue(seq, cancelFlag, provider, effectiveModel, settings, mode,
                    apiKey, customHeaders, workingHistory, usedToolLabels, round,
                    assistantToolCallMessage, Collections.emptyMap());
            return;
        }

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_chat_mcp_approval_title)
                .setMessage(AgentToolLoopCoordinator.buildApprovalPromptSummary(eval.approvalRequiredCalls))
                .setCancelable(false)
                .setPositiveButton(R.string.ai_chat_mcp_approve, (d, w) -> {
                    Map<String, Boolean> approved = new HashMap<>();
                    for (AgentToolLoopCoordinator.PendingApprovalItem item : eval.approvalRequiredCalls) {
                        approved.put(item.request.getId(), Boolean.TRUE);
                    }
                    executeToolBatchAndContinue(seq, cancelFlag, provider, effectiveModel, settings, mode,
                            apiKey, customHeaders, workingHistory, usedToolLabels, round,
                            assistantToolCallMessage, approved);
                })
                .setNegativeButton(R.string.ai_chat_mcp_decline, (d, w) ->
                        executeToolBatchAndContinue(seq, cancelFlag, provider, effectiveModel, settings, mode,
                                apiKey, customHeaders, workingHistory, usedToolLabels, round,
                                assistantToolCallMessage, Collections.emptyMap()))
                .show();
    }

    private void executeToolBatchAndContinue(long seq,
                                             @NonNull AtomicBoolean cancelFlag,
                                             @NonNull AiProviderConfig provider,
                                             @NonNull String effectiveModel,
                                             @NonNull AiStudioSettings settings,
                                             @NonNull AiGenerationMode mode,
                                             @Nullable String apiKey,
                                             @NonNull Map<String, String> customHeaders,
                                             @NonNull List<ChatMessage> workingHistory,
                                             @NonNull List<String> usedToolLabels,
                                             int round,
                                             @NonNull ChatMessage assistantToolCallMessage,
                                             @NonNull Map<String, Boolean> decisions) {
        backgroundExecutor.execute(() -> {
            if (cancelFlag.get()) return;
            ProjectWorkspace ws = projectId != null && !projectId.isEmpty()
                    ? ProjectWorkspace.forSketchwareProject(projectId) : null;
            AgentToolLoopCoordinator.ExecutionBatchResult execRes =
                    toolCoordinator.executeBatchWithDecisions(
                            assistantToolCallMessage.getToolCalls(),
                            ws,
                            new ProjectContextScanner.DefaultSketchwareMetadataAdapter(),
                            decisions);
            List<ChatMessage> nextWorking = new ArrayList<>(workingHistory);
            nextWorking.add(assistantToolCallMessage);
            nextWorking.addAll(execRes.toolResultMessages);
            List<String> nextLabels = new ArrayList<>(usedToolLabels);
            nextLabels.addAll(execRes.executedToolLabels);

            synchronized (streamLock) {
                if (seq != activeRequestSeq || cancelFlag.get()) return;
                streamBuffer.setLength(0);
                flushScheduled = false;
            }
            executeChatRound(seq, cancelFlag, provider, effectiveModel, settings, mode,
                    apiKey, customHeaders, nextWorking, nextLabels, round + 1);
        });
    }

    @NonNull
    private static ChatMessage finalizeAssistantWithToolSummary(@NonNull ChatMessage assistant,
                                                                @NonNull List<String> usedToolLabels) {
        if (usedToolLabels.isEmpty()) {
            return assistant;
        }
        String body = assistant.getContent();
        String banner = "> *Tools used: " + String.join(", ", usedToolLabels) + "*\n\n";
        return assistant.toBuilder().content(banner + body).build();
    }

    private void applyStreamingSnapshot(long seq, @NonNull String text) {
        if (binding == null || !isAdded() || !isStreaming) return;
        synchronized (streamLock) {
            if (seq != activeRequestSeq) return;
        }
        if (streamingAdapterIndex >= 0 && streamingAdapterIndex < displayedMessages.size()) {
            ChatMessage updated = displayedMessages.get(streamingAdapterIndex).toBuilder()
                    .content(text)
                    .build();
            displayedMessages.set(streamingAdapterIndex, updated);
            adapter.updateStreamingMessage(streamingAdapterIndex, updated);
            adapter.notifyItemChanged(streamingAdapterIndex, PAYLOAD_STREAM_UPDATE);
        }
    }

    private void finishStreamingSuccess(long seq, @NonNull ChatMessage assistantMessage) {
        synchronized (streamLock) {
            if (seq != activeRequestSeq) return;
            flushScheduled = false;
        }
        replaceTerminalStreamingMessage(assistantMessage);
        isStreaming = false;
        activeHandle = null;
        persistDisplayedMessages();
        refreshControlChips();
        renderMessages(true);
    }

    private void finishStreamingCancelled(long seq, @NonNull String partialContent) {
        synchronized (streamLock) {
            if (seq != activeRequestSeq) return;
            flushScheduled = false;
        }
        ChatMessage cancelledMsg = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, partialContent)
                .modelId(activeStreamModelId)
                .status(ChatMessage.Status.CANCELLED)
                .build();
        replaceTerminalStreamingMessage(cancelledMsg);
        isStreaming = false;
        activeHandle = null;
        persistDisplayedMessages();
        refreshControlChips();
        renderMessages(false);
    }

    private void finishStreamingError(long seq, @NonNull String errorMessage) {
        String partial;
        synchronized (streamLock) {
            if (seq != activeRequestSeq) return;
            flushScheduled = false;
            partial = streamBuffer.toString();
        }
        ChatMessage errMsg = new ChatMessage.Builder(ChatMessage.Role.ASSISTANT, partial)
                .modelId(activeStreamModelId)
                .status(ChatMessage.Status.ERROR)
                .errorMessage(errorMessage)
                .build();
        replaceTerminalStreamingMessage(errMsg);
        isStreaming = false;
        activeHandle = null;
        persistDisplayedMessages();
        refreshControlChips();
        renderMessages(true);
    }

    private void replaceTerminalStreamingMessage(@NonNull ChatMessage terminalMessage) {
        if (streamingAdapterIndex >= 0 && streamingAdapterIndex < displayedMessages.size()) {
            displayedMessages.set(streamingAdapterIndex, terminalMessage);
        } else {
            displayedMessages.add(terminalMessage);
        }
        streamingAdapterIndex = -1;
    }

    private void persistDisplayedMessages() {
        if (currentConversation == null) return;
        currentConversation = historyRepository.saveConversation(
                currentConversation.toBuilder()
                        .messages(displayedMessages)
                        .build()
        );
    }

    private void cancelActiveRequest(boolean updateUi) {
        if (activeRequestCancelled != null) {
            activeRequestCancelled.set(true);
        }
        AiChatHandle handleToCancel;
        String partial;
        long seq;
        synchronized (streamLock) {
            handleToCancel = activeHandle;
            partial = streamBuffer.toString();
            seq = activeRequestSeq;
        }
        if (handleToCancel != null) {
            handleToCancel.cancel();
        }
        if (updateUi && isStreaming) {
            finishStreamingCancelled(seq, partial);
        }
    }

    private void showProviderPicker() {
        if (isStreaming) return;
        List<AiProviderConfig> providers = providerRepository.listProviders();
        if (providers.isEmpty()) {
            navigateToProviders();
            return;
        }
        AiProviderConfig active = providerManager.getActiveOrSelectedProvider();
        String activeId = active != null ? active.getId() : "";
        String[] labels = new String[providers.size()];
        int checked = 0;
        for (int i = 0; i < providers.size(); i++) {
            AiProviderConfig p = providers.get(i);
            String model = p.getModelId().isEmpty() ? "-" : p.getModelId();
            labels[i] = p.getName() + " (" + model + ")";
            if (p.getId().equals(activeId)) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_chat_provider_dialog_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    providerRepository.setActiveProvider(providers.get(which).getId());
                    modelOverride = null;
                    reasoningOverride = null;
                    refreshControlChips();
                    dialog.dismiss();
                })
                .setNeutralButton(R.string.ai_providers_edit_btn, (d, w) -> navigateToProviders())
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .show();
    }

    private void showReasoningEffortPicker() {
        if (isStreaming) return;
        ReasoningEffort[] values = ReasoningEffort.values();
        String[] labels = new String[values.length];
        ReasoningEffort current = reasoningOverride != null ? reasoningOverride : ReasoningEffort.DEFAULT;
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            labels[i] = values[i].getDisplayName();
            if (values[i] == current) checked = i;
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_chat_effort_dialog_title)
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    reasoningOverride = values[which] == ReasoningEffort.DEFAULT ? null : values[which];
                    refreshControlChips();
                    d.dismiss();
                })
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .show();
    }

    private void showSlashCommandPicker() {
        if (isStreaming) return;
        List<SlashCommand> cmds = slashCommands.listCommands();
        String[] labels = new String[cmds.size()];
        for (int i = 0; i < cmds.size(); i++) {
            SlashCommand c = cmds.get(i);
            labels[i] = "/" + c.getName() + " — " + c.getDescription();
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_chat_slash_dialog_title)
                .setItems(labels, (d, which) -> {
                    String prefix = "/" + cmds.get(which).getName() + " ";
                    String cur = binding.inputPrompt.getText() != null
                            ? binding.inputPrompt.getText().toString() : "";
                    String next = cur.trim().isEmpty() ? prefix : (prefix + cur);
                    binding.inputPrompt.setText(next);
                    binding.inputPrompt.setSelection(next.length());
                })
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .show();
    }

    private void showModelOverrideDialog() {
        if (isStreaming) return;
        AiProviderConfig active = providerManager.getActiveOrSelectedProvider();
        if (active == null) {
            navigateToProviders();
            return;
        }
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout container = new LinearLayout(requireContext());
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, 0);

        TextInputLayout inputLayout = new TextInputLayout(requireContext());
        inputLayout.setHint(getString(R.string.ai_chat_model_dialog_hint));
        TextInputEditText editText = new TextInputEditText(requireContext());
        editText.setSingleLine(true);
        editText.setText(resolveEffectiveModel(active));
        inputLayout.addView(editText);
        container.addView(inputLayout);

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_chat_model_dialog_title)
                .setView(container)
                .setPositiveButton(R.string.ai_chat_apply, (d, w) -> {
                    String entered = editText.getText() != null ? editText.getText().toString().trim() : "";
                    if (entered.isEmpty() || entered.equals(active.getModelId())) {
                        modelOverride = null;
                    } else {
                        modelOverride = entered;
                    }
                    refreshControlChips();
                })
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .show();
    }

    private void showModePicker() {
        if (isStreaming) return;
        AiGenerationMode[] modes = AiGenerationMode.values();
        AiGenerationMode currentMode = currentConversation != null
                ? currentConversation.getMode()
                : AiGenerationMode.GENERAL_CHAT;
        String[] labels = new String[modes.length];
        int checked = 0;
        for (int i = 0; i < modes.length; i++) {
            labels[i] = modes[i].getDisplayName();
            if (modes[i] == currentMode) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_chat_mode_dialog_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    AiGenerationMode chosen = modes[which];
                    currentConversation = currentConversation.toBuilder().mode(chosen).build();
                    if (!currentConversation.getMessages().isEmpty()) {
                        currentConversation = historyRepository.saveConversation(currentConversation);
                    }
                    refreshControlChips();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .show();
    }

    private void showHistoryDialog() {
        if (isStreaming) return;
        List<ChatConversation> conversations = historyRepository.listConversations(projectId);
        if (conversations.isEmpty()) {
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.ai_chat_history_dialog_title)
                    .setMessage(R.string.ai_chat_history_empty)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        String[] labels = new String[conversations.size()];
        for (int i = 0; i < conversations.size(); i++) {
            ChatConversation c = conversations.get(i);
            labels[i] = c.getTitle() + " (" + getString(R.string.ai_chat_msg_count, c.getMessages().size()) + ")";
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_chat_history_dialog_title)
                .setItems(labels, (dialog, which) -> {
                    setCurrentConversation(conversations.get(which));
                    refreshControlChips();
                    renderMessages(true);
                })
                .setNeutralButton(R.string.ai_chat_delete, (d, w) -> showDeleteHistoryDialog(conversations, labels))
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .show();
    }

    private void showDeleteHistoryDialog(@NonNull List<ChatConversation> conversations,
                                         @NonNull String[] labels) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_chat_delete)
                .setItems(labels, (d, which) -> {
                    ChatConversation target = conversations.get(which);
                    new MaterialAlertDialogBuilder(requireContext())
                            .setMessage(getString(R.string.ai_chat_history_delete_confirm, target.getTitle()))
                            .setNegativeButton(R.string.ai_chat_cancel, null)
                            .setPositiveButton(R.string.ai_chat_delete, (d2, w2) -> {
                                historyRepository.deleteConversation(target.getId());
                                if (currentConversation != null && target.getId().equals(currentConversation.getId())) {
                                    startNewConversation();
                                }
                            })
                            .show();
                })
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .show();
    }

    private void startNewConversation() {
        if (isStreaming) return;
        AiGenerationMode keepMode = currentConversation != null
                ? currentConversation.getMode()
                : AiGenerationMode.GENERAL_CHAT;
        ChatConversation fresh = new ChatConversation.Builder()
                .projectId(projectId != null ? projectId : "")
                .mode(keepMode)
                .build();
        setCurrentConversation(fresh);
        refreshControlChips();
        renderMessages(false);
        SketchwareUtil.toast(getString(R.string.ai_chat_new_started));
    }

    private void copyMessageToClipboard(@NonNull ChatMessage msg) {
        String text = msg.getContent();
        if (text.isEmpty() && !msg.getErrorMessage().isEmpty()) {
            text = msg.getErrorMessage();
        }
        if (text.isEmpty()) return;
        ClipboardManager cm = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("ai_chat_message", text));
            SketchwareUtil.toast(getString(R.string.ai_chat_copied));
        }
    }

    private static class ChatMessageAdapter extends RecyclerView.Adapter<ChatMessageAdapter.ViewHolder> {

        interface CopyListener {
            void onCopy(@NonNull ChatMessage message);
        }

        private final List<ChatMessage> items = new ArrayList<>();
        private final Markwon markwon;
        private final CopyListener copyListener;

        ChatMessageAdapter(@NonNull Context context, @NonNull CopyListener copyListener) {
            this.markwon = Markwon.create(context.getApplicationContext());
            this.copyListener = copyListener;
        }

        void submit(@NonNull List<ChatMessage> messages) {
            items.clear();
            items.addAll(messages);
            notifyDataSetChanged();
        }

        void updateStreamingMessage(int index, @NonNull ChatMessage updated) {
            if (index >= 0 && index < items.size()) {
                items.set(index, updated);
            }
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemChatMessageBinding itemBinding = ItemChatMessageBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new ViewHolder(itemBinding);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            onBindViewHolder(holder, position, java.util.Collections.emptyList());
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position, @NonNull List<Object> payloads) {
            ChatMessage msg = items.get(position);
            if (!payloads.isEmpty() && payloads.contains(PAYLOAD_STREAM_UPDATE)) {
                renderContentText(holder, msg);
                return;
            }
            Context ctx = holder.itemView.getContext();
            boolean isUser = msg.getRole() == ChatMessage.Role.USER;
            boolean isError = msg.getStatus() == ChatMessage.Status.ERROR;

            int bgAttr = isUser
                    ? R.attr.colorPrimaryContainer
                    : (isError ? R.attr.colorErrorContainer : R.attr.colorSurfaceContainer);
            int roleAttr = isUser
                    ? R.attr.colorOnPrimaryContainer
                    : (isError ? R.attr.colorOnErrorContainer : R.attr.colorPrimary);
            int bodyAttr = isUser
                    ? R.attr.colorOnPrimaryContainer
                    : (isError ? R.attr.colorOnErrorContainer : R.attr.colorOnSurface);

            holder.binding.messageCard.setCardBackgroundColor(ThemeUtils.getColor(holder.itemView, bgAttr));
            holder.binding.messageRole.setTextColor(ThemeUtils.getColor(holder.itemView, roleAttr));
            holder.binding.messageContent.setTextColor(ThemeUtils.getColor(holder.itemView, bodyAttr));

            holder.binding.messageRole.setText(isUser ? R.string.ai_chat_role_user : R.string.ai_chat_role_assistant);

            List<String> metaParts = new ArrayList<>();
            if (!isUser && !msg.getModelId().isEmpty()) {
                metaParts.add(msg.getModelId());
            }
            if (msg.getStatus() == ChatMessage.Status.STREAMING) {
                metaParts.add(ctx.getString(R.string.ai_chat_status_streaming));
            } else if (msg.getStatus() == ChatMessage.Status.CANCELLED) {
                metaParts.add(ctx.getString(R.string.ai_chat_status_cancelled));
            } else if (msg.getStatus() == ChatMessage.Status.ERROR) {
                metaParts.add(ctx.getString(R.string.ai_chat_status_error));
            }
            if (metaParts.isEmpty()) {
                holder.binding.messageMeta.setVisibility(View.GONE);
            } else {
                holder.binding.messageMeta.setVisibility(View.VISIBLE);
                holder.binding.messageMeta.setText(TextUtils.join(" · ", metaParts));
            }

            renderContentText(holder, msg);

            if (!msg.getErrorMessage().isEmpty()) {
                holder.binding.messageError.setVisibility(View.VISIBLE);
                holder.binding.messageError.setText(msg.getErrorMessage());
                holder.binding.messageError.setTextColor(ThemeUtils.getColor(
                        holder.itemView, isError ? R.attr.colorOnErrorContainer : R.attr.colorError));
            } else {
                holder.binding.messageError.setVisibility(View.GONE);
            }

            boolean hasCopyable = !msg.getContent().isEmpty() || !msg.getErrorMessage().isEmpty();
            holder.binding.btnCopy.setVisibility(hasCopyable ? View.VISIBLE : View.GONE);
            holder.binding.btnCopy.setOnClickListener(v -> copyListener.onCopy(msg));
        }

        private void renderContentText(@NonNull ViewHolder holder, @NonNull ChatMessage msg) {
            if (msg.getRole() == ChatMessage.Role.USER) {
                holder.binding.messageContent.setVisibility(View.VISIBLE);
                holder.binding.messageContent.setText(msg.getContent());
                return;
            }
            String text = msg.getContent();
            if (text.isEmpty() && msg.getStatus() == ChatMessage.Status.STREAMING) {
                holder.binding.messageContent.setVisibility(View.VISIBLE);
                holder.binding.messageContent.setText(R.string.ai_chat_streaming_status);
            } else if (text.isEmpty()) {
                holder.binding.messageContent.setVisibility(View.GONE);
            } else {
                holder.binding.messageContent.setVisibility(View.VISIBLE);
                markwon.setMarkdown(holder.binding.messageContent, text);
            }
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            final ItemChatMessageBinding binding;

            ViewHolder(ItemChatMessageBinding binding) {
                super(binding.getRoot());
                this.binding = binding;
            }
        }
    }
}
