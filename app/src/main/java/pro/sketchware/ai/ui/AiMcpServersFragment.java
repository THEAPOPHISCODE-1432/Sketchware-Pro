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
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import pro.sketchware.R;
import pro.sketchware.ai.mcp.McpConnectionManager;
import pro.sketchware.ai.mcp.McpServerRepository;
import pro.sketchware.ai.model.McpPromptInfo;
import pro.sketchware.ai.model.McpResourceInfo;
import pro.sketchware.ai.model.McpServerConfig;
import pro.sketchware.ai.model.McpToolExecutionResult;
import pro.sketchware.ai.model.McpToolInfo;
import pro.sketchware.databinding.FragmentAiMcpServersBinding;
import pro.sketchware.databinding.ItemMcpServerBinding;
import pro.sketchware.utility.SketchwareUtil;
import pro.sketchware.utility.ThemeUtils;

/**
 * Configures and connects Streamable HTTP MCP servers, browses discovered tools/resources/prompts,
 * and enforces explicit user approval prior to executing remote MCP tools.
 */
public class AiMcpServersFragment extends Fragment {

    private FragmentAiMcpServersBinding binding;
    private McpServerRepository repository;
    private final McpConnectionManager connectionManager = McpConnectionManager.getInstance();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private McpServerAdapter adapter;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentAiMcpServersBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        repository = new McpServerRepository(requireContext());
        adapter = new McpServerAdapter();
        binding.mcpServersRecycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.mcpServersRecycler.setAdapter(adapter);
        binding.addMcpFab.setOnClickListener(v -> openEditor(null));

        getChildFragmentManager().setFragmentResultListener(
                McpServerEditorBottomSheet.RESULT_KEY,
                getViewLifecycleOwner(),
                (requestKey, result) -> refreshList()
        );
        refreshList();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    private void refreshList() {
        if (binding == null) return;
        List<McpServerConfig> servers = repository.listServers();
        binding.mcpEmptyCard.setVisibility(servers.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.submit(servers);
    }

    private void openEditor(@Nullable String serverId) {
        McpServerEditorBottomSheet.newInstance(serverId)
                .show(getChildFragmentManager(), "mcp_editor");
    }

    private void connectServer(@NonNull McpServerConfig config) {
        SketchwareUtil.toast(getString(R.string.ai_mcp_connecting));
        executor.execute(() -> {
            McpConnectionManager.ServerState state =
                    connectionManager.connectAndDiscover(repository, config);
            mainHandler.post(() -> {
                if (binding == null || !isAdded()) return;
                refreshList();
                if (state.connected) {
                    SketchwareUtil.toast(getString(
                            R.string.ai_mcp_status_counts,
                            state.serverImplName,
                            state.tools.size(),
                            state.resources.size(),
                            state.prompts.size()));
                } else if (state.lastError != null) {
                    SketchwareUtil.toastError(state.lastError);
                }
            });
        });
    }

    private void disconnectServer(@NonNull McpServerConfig config) {
        executor.execute(() -> {
            connectionManager.disconnect(config.getId());
            mainHandler.post(() -> {
                if (binding == null || !isAdded()) return;
                refreshList();
                SketchwareUtil.toast("Disconnected " + config.getName());
            });
        });
    }

    private void confirmDeleteServer(@NonNull McpServerConfig config) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_providers_delete)
                .setMessage(getString(R.string.ai_mcp_delete_confirm, config.getName()))
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .setPositiveButton(R.string.ai_providers_delete, (d, w) -> {
                    connectionManager.disconnect(config.getId());
                    repository.deleteServer(config.getId());
                    refreshList();
                })
                .show();
    }

    private void showToolsDialog(@NonNull McpServerConfig config, @NonNull List<McpToolInfo> tools) {
        if (tools.isEmpty()) {
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(config.getName())
                    .setMessage(R.string.ai_mcp_tools_empty)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        String[] labels = new String[tools.size()];
        for (int i = 0; i < tools.size(); i++) {
            McpToolInfo t = tools.get(i);
            labels[i] = t.getName() + (t.getDescription().isEmpty() ? "" : "\n  " + t.getDescription());
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.ai_mcp_browse_tools, tools.size()))
                .setItems(labels, (d, which) -> showToolArgumentsDialog(config, tools.get(which)))
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .show();
    }

    private void showToolArgumentsDialog(@NonNull McpServerConfig config, @NonNull McpToolInfo tool) {
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(requireContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);

        TextInputLayout inputLayout = new TextInputLayout(requireContext());
        inputLayout.setHint(getString(R.string.ai_mcp_tool_args_hint));
        inputLayout.setHelperText("Schema: " + tool.getInputSchemaJson());
        TextInputEditText argsEdit = new TextInputEditText(requireContext());
        argsEdit.setText("{}");
        argsEdit.setMinLines(2);
        inputLayout.addView(argsEdit);
        box.addView(inputLayout);

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.ai_mcp_tool_args_title, tool.getName()))
                .setView(box)
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .setPositiveButton(R.string.ai_mcp_tool_review_btn, (d, w) -> {
                    String rawArgs = argsEdit.getText() != null ? argsEdit.getText().toString().trim() : "{}";
                    if (rawArgs.isEmpty()) rawArgs = "{}";
                    try {
                        JsonElement el = JsonParser.parseString(rawArgs);
                        if (!el.isJsonObject()) {
                            SketchwareUtil.toastError("Arguments must be a JSON object");
                            return;
                        }
                        confirmApproveAndRunTool(config, tool, el.getAsJsonObject());
                    } catch (RuntimeException e) {
                        SketchwareUtil.toastError("Invalid JSON: " + e.getMessage());
                    }
                })
                .show();
    }

    private void confirmApproveAndRunTool(@NonNull McpServerConfig config,
                                          @NonNull McpToolInfo tool,
                                          @NonNull JsonObject argsObj) {
        String prettyArgs = argsObj.toString();
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_mcp_approval_title)
                .setMessage(getString(
                        R.string.ai_mcp_approval_msg,
                        config.getName(),
                        config.getServerUrl(),
                        tool.getName(),
                        prettyArgs))
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .setPositiveButton(R.string.ai_mcp_approve_execute, (d, w) -> {
                    SketchwareUtil.toast("Executing " + tool.getName() + "...");
                    executor.execute(() -> {
                        McpToolExecutionResult result = connectionManager.executeToolWithApproval(
                                config.getId(), tool.getName(), argsObj, true);
                        mainHandler.post(() -> showTextOutputDialog(
                                tool.getName() + " (" + result.getLatencyMs() + " ms)",
                                result.getTextOutput()));
                    });
                })
                .show();
    }

    private void showResourcesDialog(@NonNull McpServerConfig config,
                                     @NonNull List<McpResourceInfo> resources) {
        if (resources.isEmpty()) {
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(config.getName())
                    .setMessage(R.string.ai_mcp_resources_empty)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        String[] labels = new String[resources.size()];
        for (int i = 0; i < resources.size(); i++) {
            McpResourceInfo r = resources.get(i);
            labels[i] = r.getName() + "\n  " + r.getUri();
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.ai_mcp_browse_resources, resources.size()))
                .setItems(labels, (d, which) -> {
                    McpResourceInfo target = resources.get(which);
                    executor.execute(() -> {
                        try {
                            String text = connectionManager.readResource(config.getId(), target.getUri());
                            mainHandler.post(() -> showTextOutputDialog(target.getName(), text));
                        } catch (Exception e) {
                            mainHandler.post(() -> SketchwareUtil.toastError(
                                    e.getMessage() != null ? e.getMessage() : "Unable to read resource"));
                        }
                    });
                })
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .show();
    }

    private void showPromptsDialog(@NonNull McpServerConfig config,
                                   @NonNull List<McpPromptInfo> prompts) {
        if (prompts.isEmpty()) {
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(config.getName())
                    .setMessage(R.string.ai_mcp_prompts_empty)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        String[] labels = new String[prompts.size()];
        for (int i = 0; i < prompts.size(); i++) {
            McpPromptInfo p = prompts.get(i);
            labels[i] = p.getName() + (p.getDescription().isEmpty() ? "" : "\n  " + p.getDescription());
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.ai_mcp_browse_prompts, prompts.size()))
                .setItems(labels, (d, which) -> {
                    McpPromptInfo target = prompts.get(which);
                    executor.execute(() -> {
                        try {
                            String text = connectionManager.getPrompt(config.getId(), target.getName(), null);
                            mainHandler.post(() -> showTextOutputDialog(target.getName(), text));
                        } catch (Exception e) {
                            mainHandler.post(() -> SketchwareUtil.toastError(
                                    e.getMessage() != null ? e.getMessage() : "Unable to load prompt"));
                        }
                    });
                })
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .show();
    }

    private void showTextOutputDialog(@NonNull String title, @NonNull String content) {
        if (!isAdded()) return;
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(title)
                .setMessage(content)
                .setNeutralButton(R.string.ai_chat_copy, (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) requireContext()
                            .getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("mcp_output", content));
                        SketchwareUtil.toast(getString(R.string.ai_chat_copied));
                    }
                })
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private class McpServerAdapter extends RecyclerView.Adapter<McpServerAdapter.ViewHolder> {

        private final List<McpServerConfig> items = new ArrayList<>();

        void submit(@NonNull List<McpServerConfig> servers) {
            items.clear();
            items.addAll(servers);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemMcpServerBinding b = ItemMcpServerBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new ViewHolder(b);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            McpServerConfig cfg = items.get(position);
            McpConnectionManager.ServerState state = connectionManager.getState(cfg.getId());
            boolean connected = state != null && state.connected;

            holder.binding.mcpServerName.setText(cfg.getName());
            holder.binding.mcpServerUrl.setText(cfg.getServerUrl());
            holder.binding.mcpServerMeta.setText(
                    cfg.getTransportType().getDisplayName()
                            + " · " + cfg.getAuthType().name()
                            + (cfg.isEnabled() ? " · enabled" : " · disabled"));

            holder.binding.mcpStatusChip.setText(connected
                    ? R.string.ai_mcp_connected_badge : R.string.ai_mcp_disconnected_badge);

            if (state != null && connected) {
                holder.binding.mcpServerSessionInfo.setVisibility(View.VISIBLE);
                holder.binding.mcpServerSessionInfo.setText(getString(
                        R.string.ai_mcp_status_counts,
                        state.serverImplName,
                        state.tools.size(),
                        state.resources.size(),
                        state.prompts.size()));
                holder.binding.mcpServerSessionInfo.setTextColor(
                        ThemeUtils.getColor(holder.itemView, R.attr.colorPrimary));

                holder.binding.mcpDiscoveryRow.setVisibility(View.VISIBLE);
                holder.binding.btnMcpTools.setText(getString(R.string.ai_mcp_browse_tools, state.tools.size()));
                holder.binding.btnMcpResources.setText(getString(R.string.ai_mcp_browse_resources, state.resources.size()));
                holder.binding.btnMcpPrompts.setText(getString(R.string.ai_mcp_browse_prompts, state.prompts.size()));
                holder.binding.btnMcpTools.setOnClickListener(v -> showToolsDialog(cfg, state.tools));
                holder.binding.btnMcpResources.setOnClickListener(v -> showResourcesDialog(cfg, state.resources));
                holder.binding.btnMcpPrompts.setOnClickListener(v -> showPromptsDialog(cfg, state.prompts));
            } else if (state != null && state.lastError != null && !state.lastError.isEmpty()) {
                holder.binding.mcpServerSessionInfo.setVisibility(View.VISIBLE);
                holder.binding.mcpServerSessionInfo.setText(state.lastError);
                holder.binding.mcpServerSessionInfo.setTextColor(
                        ThemeUtils.getColor(holder.itemView, R.attr.colorError));
                holder.binding.mcpDiscoveryRow.setVisibility(View.GONE);
            } else {
                holder.binding.mcpServerSessionInfo.setVisibility(View.GONE);
                holder.binding.mcpDiscoveryRow.setVisibility(View.GONE);
            }

            holder.binding.btnMcpConnectToggle.setText(connected ? R.string.ai_mcp_disconnect : R.string.ai_mcp_connect);
            holder.binding.btnMcpConnectToggle.setOnClickListener(v -> {
                if (connected) {
                    disconnectServer(cfg);
                } else {
                    connectServer(cfg);
                }
            });
            holder.binding.btnMcpEdit.setOnClickListener(v -> openEditor(cfg.getId()));
            holder.binding.btnMcpDelete.setOnClickListener(v -> confirmDeleteServer(cfg));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            final ItemMcpServerBinding binding;

            ViewHolder(ItemMcpServerBinding binding) {
                super(binding.getRoot());
                this.binding = binding;
            }
        }
    }
}
