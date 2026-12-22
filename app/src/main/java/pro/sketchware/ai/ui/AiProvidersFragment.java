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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import pro.sketchware.R;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.ProviderPreset;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.providers.ProviderConnectionTester;
import pro.sketchware.databinding.FragmentAiProvidersBinding;
import pro.sketchware.databinding.ItemAiProviderBinding;
import pro.sketchware.utility.SketchwareUtil;
import pro.sketchware.utility.ThemeUtils;

/**
 * Manages configured OpenAI-compatible and Custom URL AI providers with Keystore-backed credentials.
 */
public class AiProvidersFragment extends Fragment {

    private FragmentAiProvidersBinding binding;
    private AiProviderRepository repository;
    private ProviderAdapter adapter;
    private final ProviderConnectionTester connectionTester = new ProviderConnectionTester();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Map<String, ProviderConnectionTester.ConnectionResult> testResults = new HashMap<>();

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentAiProvidersBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        repository = new AiProviderRepository(requireContext());
        adapter = new ProviderAdapter();
        binding.providersRecycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.providersRecycler.setAdapter(adapter);
        binding.addProviderFab.setOnClickListener(v -> openEditor(null));

        getChildFragmentManager().setFragmentResultListener(
                ProviderEditorBottomSheet.RESULT_KEY,
                getViewLifecycleOwner(),
                (requestKey, bundle) -> refreshList()
        );
        refreshList();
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

    private void refreshList() {
        if (binding == null) return;
        List<AiProviderConfig> providers = repository.listProviders();
        AiProviderConfig active = repository.getActiveProvider();
        String activeId = active != null ? active.getId() : "";
        binding.emptyCard.setVisibility(providers.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.submit(providers, activeId);
    }

    private void openEditor(@Nullable String providerId) {
        ProviderEditorBottomSheet.newInstance(providerId)
                .show(getChildFragmentManager(), "provider_editor");
    }

    private void confirmDelete(@NonNull AiProviderConfig provider) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_providers_delete_confirm_title)
                .setMessage(getString(R.string.ai_providers_delete_confirm_msg, provider.getName()))
                .setNegativeButton(R.string.common_word_cancel, null)
                .setPositiveButton(R.string.ai_providers_delete, (d, w) -> {
                    repository.deleteProvider(provider.getId());
                    testResults.remove(provider.getId());
                    SketchwareUtil.toast(getString(R.string.ai_providers_deleted));
                    refreshList();
                })
                .show();
    }

    private void runConnectionTest(@NonNull AiProviderConfig provider) {
        String apiKey = repository.getApiKey(provider.getId());
        Map<String, String> customHeaders = repository.getCustomHeaders(provider);
        SketchwareUtil.toast(getString(R.string.ai_providers_testing));
        executor.execute(() -> {
            ProviderConnectionTester.ConnectionResult result =
                    connectionTester.testConnection(provider, apiKey, customHeaders);
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                if (binding == null || !isAdded()) return;
                testResults.put(provider.getId(), result);
                adapter.notifyDataSetChanged();
            });
        });
    }

    private class ProviderAdapter extends RecyclerView.Adapter<ProviderAdapter.ViewHolder> {
        private final List<AiProviderConfig> items = new ArrayList<>();
        private String activeId = "";

        void submit(List<AiProviderConfig> providers, String activeProviderId) {
            items.clear();
            items.addAll(providers);
            activeId = activeProviderId != null ? activeProviderId : "";
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemAiProviderBinding itemBinding = ItemAiProviderBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new ViewHolder(itemBinding);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            AiProviderConfig item = items.get(position);
            boolean isActive = item.getId().equals(activeId);
            holder.binding.providerName.setText(item.getName());
            holder.binding.providerPresetChip.setText(
                    item.getPreset() == ProviderPreset.CUSTOM_URL
                            ? R.string.ai_providers_preset_custom
                            : R.string.ai_providers_preset_openai
            );
            holder.binding.providerActiveChip.setVisibility(isActive ? View.VISIBLE : View.GONE);
            holder.binding.providerUrl.setText(item.getBaseUrl());

            String modelText = item.getModelId().isEmpty() ? "-" : item.getModelId();
            holder.binding.providerMeta.setText(
                    modelText + " • " + item.getAuthType().name()
                            + " • temp " + item.getTemperature()
                            + " • " + item.getTimeoutSeconds() + "s"
            );

            String masked = repository.getMaskedApiKey(item.getId());
            if (!item.getAuthType().requiresSecret()) {
                holder.binding.providerSecretStatus.setText(R.string.ai_providers_auth_none_label);
            } else if (!masked.isEmpty()) {
                holder.binding.providerSecretStatus.setText(
                        getString(R.string.ai_providers_key_saved, masked));
            } else {
                holder.binding.providerSecretStatus.setText(R.string.ai_providers_key_missing);
            }

            ProviderConnectionTester.ConnectionResult result = testResults.get(item.getId());
            if (result != null) {
                holder.binding.providerTestStatus.setVisibility(View.VISIBLE);
                holder.binding.providerTestStatus.setText(
                        result.getMessage() + " (" + result.getLatencyMs() + " ms)");
                holder.binding.providerTestStatus.setTextColor(ThemeUtils.getColor(
                        holder.itemView,
                        result.isSuccess() ? R.attr.colorPrimary : R.attr.colorError
                ));
            } else {
                holder.binding.providerTestStatus.setVisibility(View.GONE);
            }

            holder.binding.btnSetActive.setEnabled(!isActive);
            holder.binding.btnSetActive.setOnClickListener(v -> {
                repository.setActiveProvider(item.getId());
                SketchwareUtil.toast(getString(R.string.ai_providers_activated, item.getName()));
                refreshList();
            });
            holder.binding.btnTest.setOnClickListener(v -> runConnectionTest(item));
            holder.binding.btnEdit.setOnClickListener(v -> openEditor(item.getId()));
            holder.binding.btnDelete.setOnClickListener(v -> confirmDelete(item));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            final ItemAiProviderBinding binding;

            ViewHolder(ItemAiProviderBinding binding) {
                super(binding.getRoot());
                this.binding = binding;
            }
        }
    }
}
