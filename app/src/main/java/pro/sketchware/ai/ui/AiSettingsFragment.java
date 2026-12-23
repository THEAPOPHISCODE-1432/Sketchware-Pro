package pro.sketchware.ai.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

import pro.sketchware.R;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.databinding.FragmentAiSettingsBinding;
import pro.sketchware.utility.SketchwareUtil;

/**
 * Configures global AI Studio prompts, default model parameters, and edit safety policies.
 */
public class AiSettingsFragment extends Fragment {

    private static final String[] SELECTION_MODE_VALUES = {
            "MANUAL",
            "AUTO_CONNECTED_ONLY"
    };
    private static final String[] SELECTION_MODE_LABELS = {
            "Manual (Pinned Active Provider Only)",
            "Auto-Select First Connected Account"
    };

    private FragmentAiSettingsBinding binding;
    private AiProviderRepository repository;
    private String selectedMode = "MANUAL";
    private List<String> selectedFallbackIds = new ArrayList<>();

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentAiSettingsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        repository = new AiProviderRepository(requireContext());
        binding.dropdownSelectionMode.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_list_item_1, SELECTION_MODE_LABELS));
        binding.dropdownSelectionMode.setOnItemClickListener((p, v, pos, id) -> {
            selectedMode = SELECTION_MODE_VALUES[Math.max(0, Math.min(pos, SELECTION_MODE_VALUES.length - 1))];
        });
        binding.btnPickFallbacks.setOnClickListener(v -> showFallbackPicker());
        binding.switchAllowFallback.setOnCheckedChangeListener((b, checked) -> {
            binding.switchConfirmFallback.setEnabled(checked);
            binding.btnPickFallbacks.setEnabled(checked);
        });
        renderSettings(repository.getSettings());

        binding.btnSaveSettings.setOnClickListener(v -> saveSettings());
        binding.btnResetSettings.setOnClickListener(v -> {
            AiStudioSettings current = repository.getSettings();
            AiStudioSettings reset = AiStudioSettings.defaults().toBuilder()
                    .activeProviderId(current.getActiveProviderId())
                    .build();
            repository.saveSettings(reset);
            renderSettings(reset);
            SketchwareUtil.toast(getString(R.string.ai_settings_reset_done));
        });
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    private void renderSettings(AiStudioSettings settings) {
        binding.inputSystemPrompt.setText(settings.getSystemPrompt());
        binding.inputCustomInstructions.setText(settings.getCustomInstructions());
        binding.inputDefaultTemp.setText(String.valueOf(settings.getDefaultTemperature()));
        binding.inputDefaultTokens.setText(String.valueOf(settings.getDefaultMaxTokens()));
        binding.inputDefaultTimeout.setText(String.valueOf(settings.getDefaultTimeoutSeconds()));
        binding.switchDefaultStreaming.setChecked(settings.isStreamingByDefault());
        binding.switchAutoBackup.setChecked(settings.isAutoBackupBeforeEdit());
        binding.switchRequireApproval.setChecked(settings.isRequireApprovalBeforeEdit());
        selectedMode = settings.getProviderSelectionMode();
        int modeIdx = "AUTO_CONNECTED_ONLY".equals(selectedMode) ? 1 : 0;
        binding.dropdownSelectionMode.setText(SELECTION_MODE_LABELS[modeIdx], false);
        binding.switchAllowFallback.setChecked(settings.isAllowProviderFallback());
        binding.switchConfirmFallback.setChecked(settings.isRequireFallbackConfirmation());
        binding.switchConfirmFallback.setEnabled(settings.isAllowProviderFallback());
        binding.btnPickFallbacks.setEnabled(settings.isAllowProviderFallback());
        selectedFallbackIds = new ArrayList<>(settings.getFallbackProviderIds());
        updateFallbackSummary();
    }

    private void updateFallbackSummary() {
        if (binding == null) return;
        if (selectedFallbackIds.isEmpty()) {
            binding.fallbackSummaryText.setText(getString(
                    R.string.ai_settings_fallback_order_summary,
                    getString(R.string.ai_settings_fallback_none)));
            return;
        }
        List<String> names = new ArrayList<>();
        for (String id : selectedFallbackIds) {
            AiProviderConfig cfg = repository.getProvider(id);
            if (cfg != null) names.add(cfg.getName());
        }
        binding.fallbackSummaryText.setText(getString(
                R.string.ai_settings_fallback_order_summary,
                names.isEmpty() ? getString(R.string.ai_settings_fallback_none) : String.join(", ", names)));
    }

    private void showFallbackPicker() {
        List<AiProviderConfig> providers = repository.listProviders();
        if (providers.isEmpty()) {
            SketchwareUtil.toast(getString(R.string.ai_accounts_empty_connected));
            return;
        }
        String[] labels = new String[providers.size()];
        boolean[] checked = new boolean[providers.size()];
        for (int i = 0; i < providers.size(); i++) {
            AiProviderConfig p = providers.get(i);
            labels[i] = p.getName() + " (" + p.getProviderType().getShortTag() + ")";
            checked[i] = selectedFallbackIds.contains(p.getId());
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_settings_fallback_order_btn)
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setNegativeButton(R.string.common_word_cancel, null)
                .setPositiveButton(R.string.ai_chat_apply, (d, w) -> {
                    selectedFallbackIds.clear();
                    for (int i = 0; i < providers.size(); i++) {
                        if (checked[i]) selectedFallbackIds.add(providers.get(i).getId());
                    }
                    updateFallbackSummary();
                })
                .show();
    }

    private void saveSettings() {
        binding.defaultTempLayout.setError(null);
        binding.defaultTokensLayout.setError(null);
        binding.defaultTimeoutLayout.setError(null);

        double temp;
        try {
            temp = Double.parseDouble(textOf(binding.inputDefaultTemp));
        } catch (NumberFormatException e) {
            binding.defaultTempLayout.setError("Invalid number");
            return;
        }
        int tokens;
        try {
            tokens = Integer.parseInt(textOf(binding.inputDefaultTokens));
        } catch (NumberFormatException e) {
            binding.defaultTokensLayout.setError("Invalid integer");
            return;
        }
        int timeout;
        try {
            timeout = Integer.parseInt(textOf(binding.inputDefaultTimeout));
        } catch (NumberFormatException e) {
            binding.defaultTimeoutLayout.setError("Invalid integer");
            return;
        }

        AiStudioSettings updated = repository.getSettings().toBuilder()
                .systemPrompt(textOf(binding.inputSystemPrompt))
                .customInstructions(textOf(binding.inputCustomInstructions))
                .defaultTemperature(temp)
                .defaultMaxTokens(tokens)
                .defaultTimeoutSeconds(timeout)
                .streamingByDefault(binding.switchDefaultStreaming.isChecked())
                .autoBackupBeforeEdit(binding.switchAutoBackup.isChecked())
                .requireApprovalBeforeEdit(binding.switchRequireApproval.isChecked())
                .providerSelectionMode(selectedMode)
                .allowProviderFallback(binding.switchAllowFallback.isChecked())
                .requireFallbackConfirmation(binding.switchConfirmFallback.isChecked())
                .fallbackProviderIds(selectedFallbackIds)
                .build();

        try {
            repository.saveSettings(updated);
            SketchwareUtil.toast(getString(R.string.ai_settings_saved));
        } catch (IllegalArgumentException e) {
            String msg = e.getMessage() != null ? e.getMessage() : "Invalid value";
            if (msg.contains("Temperature")) {
                binding.defaultTempLayout.setError(msg);
            } else if (msg.contains("Max tokens")) {
                binding.defaultTokensLayout.setError(msg);
            } else if (msg.contains("Timeout")) {
                binding.defaultTimeoutLayout.setError(msg);
            }
        }
    }

    private static String textOf(android.widget.TextView view) {
        return view.getText() != null ? view.getText().toString().trim() : "";
    }
}
