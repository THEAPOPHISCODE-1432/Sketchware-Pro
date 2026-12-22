package pro.sketchware.ai.tools;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import pro.sketchware.ai.mcp.McpConnectionManager;
import pro.sketchware.ai.model.AiToolDefinition;
import pro.sketchware.ai.model.ChatMessage;
import pro.sketchware.ai.model.McpToolInfo;
import pro.sketchware.ai.model.ToolCallRequest;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;

/**
 * Pure-Java multi-step agent tool-calling coordinator unifying safe local project tools
 * with approval-gated remote MCP tools across chat turns.
 */
public final class AgentToolLoopCoordinator {

    public static final int MAX_TOOL_ROUNDS = 5;

    public static final class PendingApprovalItem {
        public final ToolCallRequest request;
        public final McpToolInfo mcpTool;

        public PendingApprovalItem(@NonNull ToolCallRequest request, @NonNull McpToolInfo mcpTool) {
            this.request = request;
            this.mcpTool = mcpTool;
        }
    }

    public static final class BatchEvaluation {
        public final List<ToolCallRequest> safeCalls;
        public final List<PendingApprovalItem> approvalRequiredCalls;

        public BatchEvaluation(@NonNull List<ToolCallRequest> safeCalls,
                               @NonNull List<PendingApprovalItem> approvalRequiredCalls) {
            this.safeCalls = Collections.unmodifiableList(new ArrayList<>(safeCalls));
            this.approvalRequiredCalls = Collections.unmodifiableList(new ArrayList<>(approvalRequiredCalls));
        }

        public boolean requiresUserApproval() {
            return !approvalRequiredCalls.isEmpty();
        }
    }

    public static final class ExecutionBatchResult {
        public final List<ChatMessage> toolResultMessages;
        public final List<String> executedToolLabels;

        public ExecutionBatchResult(@NonNull List<ChatMessage> toolResultMessages,
                                    @NonNull List<String> executedToolLabels) {
            this.toolResultMessages = Collections.unmodifiableList(new ArrayList<>(toolResultMessages));
            this.executedToolLabels = Collections.unmodifiableList(new ArrayList<>(executedToolLabels));
        }
    }

    private final AgentToolExecutor executor;
    private final McpConnectionManager mcpManager;

    public AgentToolLoopCoordinator() {
        this(new AgentToolExecutor(), McpConnectionManager.getInstance());
    }

    public AgentToolLoopCoordinator(@NonNull AgentToolExecutor executor,
                                    @NonNull McpConnectionManager mcpManager) {
        this.executor = executor;
        this.mcpManager = mcpManager;
    }

    @NonNull
    public List<AiToolDefinition> collectAvailableTools(boolean includeTools, @Nullable String projectId) {
        if (!includeTools) {
            return Collections.emptyList();
        }
        boolean hasProject = projectId != null && !projectId.trim().isEmpty();
        boolean hasMcp = !mcpManager.listAllConnectedTools().isEmpty();
        if (!hasProject && !hasMcp) {
            return Collections.emptyList();
        }
        Map<String, AgentToolExecutor.RegisteredTool> registry = executor.buildRegistry(true);
        List<AiToolDefinition> defs = new ArrayList<>();
        for (AgentToolExecutor.RegisteredTool tool : registry.values()) {
            boolean isMcp = tool.mcpBinding != null;
            if (isMcp || hasProject) {
                defs.add(tool.definition);
            }
        }
        return Collections.unmodifiableList(defs);
    }

    @NonNull
    public BatchEvaluation evaluateBatch(@NonNull List<ToolCallRequest> toolCalls) {
        Map<String, AgentToolExecutor.RegisteredTool> registry = executor.buildRegistry(true);
        List<ToolCallRequest> safe = new ArrayList<>();
        List<PendingApprovalItem> approvals = new ArrayList<>();

        for (ToolCallRequest call : toolCalls) {
            AgentToolExecutor.RegisteredTool reg = registry.get(call.getName());
            if (reg != null
                    && reg.approvalPolicy == AgentToolExecutor.ApprovalPolicy.REQUIRE_USER_APPROVAL
                    && reg.mcpBinding != null) {
                approvals.add(new PendingApprovalItem(call, reg.mcpBinding));
            } else {
                safe.add(call);
            }
        }
        return new BatchEvaluation(safe, approvals);
    }

    @NonNull
    public ExecutionBatchResult executeBatchWithDecisions(
            @NonNull List<ToolCallRequest> toolCalls,
            @Nullable ProjectWorkspace workspace,
            @Nullable ProjectContextScanner.MetadataAdapter metadataAdapter,
            @Nullable Map<String, Boolean> approvalDecisions) {
        Map<String, AgentToolExecutor.RegisteredTool> registry = executor.buildRegistry(true);
        Map<String, Boolean> decisions = approvalDecisions != null
                ? approvalDecisions : Collections.emptyMap();
        List<ChatMessage> toolMessages = new ArrayList<>();
        Set<String> executedLabels = new LinkedHashSet<>();

        for (ToolCallRequest call : toolCalls) {
            AgentToolExecutor.RegisteredTool reg = registry.get(call.getName());
            boolean needsApproval = reg != null
                    && reg.approvalPolicy == AgentToolExecutor.ApprovalPolicy.REQUIRE_USER_APPROVAL;

            String resultJson;
            if (needsApproval && !Boolean.TRUE.equals(decisions.get(call.getId()))) {
                JsonObject denied = new JsonObject();
                denied.addProperty("approved", false);
                denied.addProperty("error", "User declined remote tool execution for: " + call.getName());
                resultJson = denied.toString();
                executedLabels.add(call.getName() + " (declined)");
            } else {
                boolean approved = !needsApproval || Boolean.TRUE.equals(decisions.get(call.getId()));
                resultJson = executor.executeTool(
                        call.getName(),
                        call.getArgumentsJson(),
                        workspace,
                        metadataAdapter,
                        approved
                );
                if (reg != null && reg.mcpBinding != null) {
                    executedLabels.add("MCP:" + reg.mcpBinding.getName());
                } else {
                    executedLabels.add(call.getName());
                }
            }

            toolMessages.add(new ChatMessage.Builder(ChatMessage.Role.TOOL, resultJson)
                    .toolCallId(call.getId())
                    .toolName(call.getName())
                    .status(ChatMessage.Status.COMPLETE)
                    .build());
        }
        return new ExecutionBatchResult(toolMessages, new ArrayList<>(executedLabels));
    }

    @NonNull
    public static String buildApprovalPromptSummary(@NonNull List<PendingApprovalItem> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            PendingApprovalItem item = items.get(i);
            if (i > 0) sb.append("\n\n");
            sb.append("Server: ").append(item.mcpTool.getServerName())
                    .append("\nTool: ").append(item.mcpTool.getName())
                    .append("\nArgs: ").append(item.request.getArgumentsJson());
        }
        return sb.toString();
    }
}
