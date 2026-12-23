package pro.sketchware.ai.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import pro.sketchware.R;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSection;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.prompt.PromptVariableEngine;
import pro.sketchware.ai.prompt.SlashCommand;
import pro.sketchware.ai.prompt.SlashCommandRegistry;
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
    private SlashCommandRegistry slashCommandRegistry;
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
        slashCommandRegistry = new SlashCommandRegistry(
                new AiProviderRepository.SharedPrefsConfigStorage(requireContext()));
        binding.btnManageSlashCommands.setOnClickListener(v -> showSlashCommandsDialog());
        binding.btnOpenMcpAdvanced.setOnClickListener(v -> {
            if (getActivity() instanceof AiStudioActivity studio) {
                studio.navigateToSection(AiStudioSection.MCP_SERVERS);
            }
        });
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

        binding.switchPromptVariables.setChecked(settings.isPromptVariablesEnabled());
        StringBuilder varLines = new StringBuilder();
        for (Map.Entry<String, String> e : settings.getPromptVariables().entrySet()) {
            if (varLines.length() > 0) varLines.append('\n');
            varLines.append(e.getKey()).append('=').append(e.getValue());
        }
        binding.inputPromptVariables.setText(varLines.toString());
        binding.switchLightTheme.setChecked(settings.isLightTheme());
        binding.inputBridgeUrl.setText(settings.getBridgeBaseUrl());
    }

    private void showSlashCommandsDialog() {
        List<SlashCommand> cmds = slashCommandRegistry.listCommands();
        String[] labels = new String[cmds.size()];
        for (int i = 0; i < cmds.size(); i++) {
            SlashCommand c = cmds.get(i);
            labels[i] = "/" + c.getName() + (c.isBuiltIn() ? " [built-in]" : " [custom]")
                    + "\n" + c.getDescription();
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_settings_manage_slash_btn)
                .setItems(labels, (d, which) -> {
                    SlashCommand picked = cmds.get(which);
                    if (picked.isBuiltIn()) {
                        new MaterialAlertDialogBuilder(requireContext())
                                .setTitle("/" + picked.getName())
                                .setMessage(picked.getExpansion())
                                .setPositiveButton(android.R.string.ok, null)
                                .show();
                    } else {
                        new MaterialAlertDialogBuilder(requireContext())
                                .setTitle("/" + picked.getName())
                                .setMessage(picked.getExpansion())
                                .setNegativeButton(R.string.ai_providers_delete, (d2, w2) -> {
                                    slashCommandRegistry.deleteCustomCommand(picked.getName());
                                    SketchwareUtil.toast("Deleted /" + picked.getName());
                                })
                                .setPositiveButton(android.R.string.ok, null)
                                .show();
                    }
                })
                .setPositiveButton(R.string.ai_settings_add_slash_btn, (d, w) -> showAddSlashCommandDialog())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showAddSlashCommandDialog() {
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout container = new LinearLayout(requireContext());
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, 0);

        EditText nameEt = new EditText(requireContext());
        nameEt.setHint("Command name (no slash, e.g. audit)");
        EditText descEt = new EditText(requireContext());
        descEt.setHint("Short description");
        EditText expEt = new EditText(requireContext());
        expEt.setHint("Expansion template (use $ARGUMENTS)");
        expEt.setMinLines(3);

        container.addView(nameEt);
        container.addView(descEt);
        container.addView(expEt);

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_settings_add_slash_btn)
                .setView(container)
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .setPositiveButton(R.string.ai_providers_save, (d, w) -> {
                    try {
                        slashCommandRegistry.saveCustomCommand(new SlashCommand(
                                textOf(nameEt), textOf(descEt), textOf(expEt), false));
                        SketchwareUtil.toast("Saved /" + textOf(nameEt));
                    } catch (IllegalArgumentException e) {
                        SketchwareUtil.toastError(e.getMessage());
                    }
                })
                .show();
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
        binding.promptVariablesLayout.setError(null);

        Map<String, String> parsedVars;
        try {
            parsedVars = PromptVariableEngine.parseLines(textOf(binding.inputPromptVariables));
        } catch (IllegalArgumentException e) {
            binding.promptVariablesLayout.setError(e.getMessage());
            return;
        }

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

        String bridgeUrl = textOf(binding.inputBridgeUrl);
        boolean nextLightTheme = binding.switchLightTheme.isChecked();
        boolean themeChanged = nextLightTheme != repository.getSettings().isLightTheme();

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
                .promptVariablesEnabled(binding.switchPromptVariables.isChecked())
                .promptVariables(parsedVars)
                .themeMode(nextLightTheme ? AiStudioSettings.THEME_LIGHT_WHITE : AiStudioSettings.THEME_DARK_NEON)
                .bridgeBaseUrl(bridgeUrl)
                .build();

        try {
            repository.saveSettings(updated);
            SketchwareUtil.toast(getString(R.string.ai_settings_saved));
            if (themeChanged && getActivity() instanceof AiStudioActivity studio) {
                studio.applyThemeAndRecreate(nextLightTheme);
            }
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
