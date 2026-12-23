package pro.sketchware.ai.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import pro.sketchware.R;
import pro.sketchware.ai.accounts.BridgeHubClient;
import pro.sketchware.ai.agents.AgentConfigState;
import pro.sketchware.ai.agents.AgentKind;
import pro.sketchware.ai.agents.AgentRegistry;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSection;
import pro.sketchware.ai.providers.AIProviderManager;
import pro.sketchware.ai.runtime.AgentRuntimeManager;
import pro.sketchware.ai.runtime.AgentRuntimeStatus;
import pro.sketchware.ai.runtime.RuntimeTargetMode;
import pro.sketchware.databinding.FragmentAiAgentsBinding;
import pro.sketchware.databinding.ItemAiAgentBinding;
import pro.sketchware.utility.SketchwareUtil;

/**
 * AI Agents Manager & Runtime Engine screen (Modules 2 & 3).
 * Displays Antigravity, Claude Code, OpenCode, OpenAI Codex, DeepSeek Harness, and On-Device AI
 * with real availability/installation inspection, enablement checkboxes, runtime switching, and logs.
 */
public class AiAgentsFragment extends Fragment {

    private FragmentAiAgentsBinding binding;
    private AIProviderManager providerManager;
    private AgentRegistry agentRegistry;
    private AgentRuntimeManager runtimeManager;
    private AgentsAdapter adapter;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    public static AiAgentsFragment newInstance() {
        return new AiAgentsFragment();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentAiAgentsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        providerManager = new AIProviderManager(requireContext());
        agentRegistry = new AgentRegistry(requireContext());
        runtimeManager = new AgentRuntimeManager(providerManager, agentRegistry, new BridgeHubClient());

        adapter = new AgentsAdapter();
        binding.agentsRecycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.agentsRecycler.setAdapter(adapter);

        binding.btnAgentsRefresh.setOnClickListener(v -> refreshAll(true));
        refreshAll(true);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    private void refreshAll(boolean probeNetwork) {
        if (binding == null) return;
        String bridgeUrl = providerManager.getRepository().getSettings().getBridgeBaseUrl();
        binding.agentsBridgeBanner.setText("Bridge Endpoint: " + bridgeUrl);
        List<AgentConfigState> configs = agentRegistry.listAgents();
        adapter.submit(configs);

        if (probeNetwork) {
            executor.execute(() -> {
                BridgeHubClient.BridgeStatus bs = runtimeManager.getBridgeClient().probeBridge(
                        bridgeUrl, null,
                        bridgeUrl.toLowerCase(java.util.Locale.ROOT).startsWith("http://127.0.0.1")
                                || bridgeUrl.toLowerCase(java.util.Locale.ROOT).startsWith("http://localhost"));
                for (AgentConfigState cfg : configs) {
                    runtimeManager.refreshStatus(cfg.getKind(), true);
                }
                if (!isAdded() || binding == null) return;
                requireActivity().runOnUiThread(() -> {
                    if (!isAdded() || binding == null) return;
                    binding.agentsBridgeBanner.setText(bs.reachable
                            ? "AntiGem Bridge Online" + (bs.version.isEmpty() ? "" : " v" + bs.version) + " at " + bridgeUrl
                            : "AntiGem Bridge Offline (" + bridgeUrl + ") — Android In-App APIs remain available");
                    adapter.notifyDataSetChanged();
                });
            });
        }
    }

    private void showRuntimeModePicker(@NonNull AgentConfigState cfg) {
        RuntimeTargetMode[] modes = RuntimeTargetMode.values();
        String[] labels = new String[modes.length];
        int checked = 0;
        for (int i = 0; i < modes.length; i++) {
            labels[i] = modes[i].getDisplayName() + "\n" + modes[i].getDescription();
            if (modes[i] == cfg.getRuntimeTarget()) checked = i;
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Runtime Mode: " + cfg.getKind().getDisplayName())
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    AgentConfigState updated = cfg.toBuilder().runtimeTarget(modes[which]).build();
                    agentRegistry.saveAgent(updated);
                    d.dismiss();
                    refreshAll(true);
                })
                .setNegativeButton(R.string.common_word_cancel, null)
                .show();
    }

    private void showLogsDialog(@NonNull AgentKind kind) {
        List<String> logs = runtimeManager.getLogs(kind);
        String text = logs.isEmpty() ? "No runtime logs recorded yet." : String.join("\n", logs);
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(kind.getDisplayName() + " Runtime Logs")
                .setMessage(text)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private class AgentsAdapter extends RecyclerView.Adapter<AgentsAdapter.ViewHolder> {
        private final List<AgentConfigState> items = new ArrayList<>();

        void submit(List<AgentConfigState> list) {
            items.clear();
            items.addAll(list);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new ViewHolder(ItemAiAgentBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            AgentConfigState cfg = items.get(position);
            AgentKind kind = cfg.getKind();
            AgentRuntimeStatus st = runtimeManager.getCachedOrInitialStatus(kind);

            holder.binding.agentIcon.setImageResource(kind.getIconResId());
            holder.binding.agentName.setText(kind.getDisplayName());
            holder.binding.agentDesc.setText(kind.getDescription());

            holder.binding.agentEnabledCheckbox.setOnCheckedChangeListener(null);
            holder.binding.agentEnabledCheckbox.setChecked(cfg.isEnabled());
            holder.binding.agentEnabledCheckbox.setOnCheckedChangeListener((btn, checked) -> {
                AgentConfigState updated = cfg.toBuilder().enabled(checked).build();
                agentRegistry.saveAgent(updated);
                int adapterPos = holder.getBindingAdapterPosition();
                if (adapterPos >= 0 && adapterPos < items.size()) {
                    items.set(adapterPos, updated);
                }
            });

            holder.binding.agentInstallBadge.setText(st.installed ? "Ready / Installed" : "Not Installed");
            holder.binding.agentAuthBadge.setText(st.authenticated ? "Authenticated" : "Sign-In Needed");
            holder.binding.agentVersionBadge.setText(st.version);
            holder.binding.agentRuntimeSummary.setText(st.summary);
            holder.binding.btnAgentRuntimeMode.setText(cfg.getRuntimeTarget().getDisplayName());

            holder.binding.btnAgentRuntimeMode.setOnClickListener(v -> showRuntimeModePicker(cfg));
            holder.binding.btnAgentLogs.setOnClickListener(v -> showLogsDialog(kind));

            holder.binding.btnAgentStart.setOnClickListener(v -> {
                SketchwareUtil.toast("Starting " + kind.getDisplayName() + "...");
                executor.execute(() -> {
                    AgentRuntimeStatus res = runtimeManager.startAgent(kind);
                    if (!isAdded()) return;
                    requireActivity().runOnUiThread(() -> {
                        if (!isAdded()) return;
                        SketchwareUtil.toast(res.summary);
                        adapter.notifyDataSetChanged();
                    });
                });
            });

            holder.binding.btnAgentStop.setOnClickListener(v -> executor.execute(() -> {
                AgentRuntimeStatus res = runtimeManager.stopAgent(kind);
                if (!isAdded()) return;
                requireActivity().runOnUiThread(() -> {
                    if (!isAdded()) return;
                    SketchwareUtil.toast(res.summary);
                    adapter.notifyDataSetChanged();
                });
            }));

            holder.binding.btnAgentRestart.setOnClickListener(v -> executor.execute(() -> {
                AgentRuntimeStatus res = runtimeManager.restartAgent(kind);
                if (!isAdded()) return;
                requireActivity().runOnUiThread(() -> {
                    if (!isAdded()) return;
                    SketchwareUtil.toast(res.summary);
                    adapter.notifyDataSetChanged();
                });
            }));

            holder.binding.btnAgentOpenChat.setOnClickListener(v -> {
                AiProviderConfig matched = runtimeManager.findMatchingProvider(kind, cfg);
                if (matched != null) {
                    providerManager.setActiveProvider(matched.getId());
                    if (getActivity() instanceof AiStudioActivity studio) {
                        studio.navigateToSection(AiStudioSection.AI_CHAT);
                    }
                } else {
                    String hint = switch (kind) {
                        case DEEPSEEK_HARNESS -> "deepseek";
                        case OPENCODE -> "opencode";
                        case ON_DEVICE_AI -> "ollama";
                        default -> "";
                    };
                    DirectLoginBottomSheet.newInstance(kind.getPrimaryProviderType(), hint)
                            .show(getChildFragmentManager(), "direct_login_agent");
                }
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            final ItemAiAgentBinding binding;

            ViewHolder(ItemAiAgentBinding b) {
                super(b.getRoot());
                this.binding = b;
            }
        }
    }
}
