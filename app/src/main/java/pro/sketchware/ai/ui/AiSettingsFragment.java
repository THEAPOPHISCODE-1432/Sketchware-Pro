package pro.sketchware.ai.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import pro.sketchware.R;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.databinding.FragmentAiSettingsBinding;
import pro.sketchware.utility.SketchwareUtil;

/**
 * Configures global AI Studio prompts, default model parameters, and edit safety policies.
 */
public class AiSettingsFragment extends Fragment {

    private FragmentAiSettingsBinding binding;
    private AiProviderRepository repository;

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
