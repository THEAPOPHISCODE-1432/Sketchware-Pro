package pro.sketchware.ai.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import pro.sketchware.R;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.ProviderPreset;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.providers.ProviderConnectionTester;
import pro.sketchware.ai.security.EndpointValidator;
import pro.sketchware.databinding.DialogAiProviderEditorBinding;
import pro.sketchware.utility.SketchwareUtil;
import pro.sketchware.utility.ThemeUtils;

/**
 * Bottom sheet for adding or editing OpenAI-compatible and Custom URL AI providers.
 */
public class ProviderEditorBottomSheet extends BottomSheetDialogFragment {

    public static final String RESULT_KEY = "provider_editor_saved";
    private static final String ARG_PROVIDER_ID = "provider_id";

    private static final String[] QUICK_PRESETS = {
            "OpenAI (api.openai.com)",
            "OpenRouter (openrouter.ai)",
            "Groq (api.groq.com)",
            "Google Gemini OpenAI API",
            "Custom OpenAI-Compatible"
    };

    private static final String[] AUTH_LABELS = {
            "Bearer Token (Authorization)",
            "API Key Header",
            "Custom Header",
            "None"
    };

    private DialogAiProviderEditorBinding binding;
    private AiProviderRepository repository;
    private final ProviderConnectionTester connectionTester = new ProviderConnectionTester();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Nullable
    private AiProviderConfig editingProvider;
    private AuthType selectedAuthType = AuthType.BEARER_TOKEN;
    private ProviderPreset selectedPreset = ProviderPreset.OPENAI_COMPATIBLE;

    public static ProviderEditorBottomSheet newInstance(@Nullable String providerId) {
        ProviderEditorBottomSheet sheet = new ProviderEditorBottomSheet();
        Bundle args = new Bundle();
        if (providerId != null) {
            args.putString(ARG_PROVIDER_ID, providerId);
        }
        sheet.setArguments(args);
        return sheet;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = DialogAiProviderEditorBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        repository = new AiProviderRepository(requireContext());
        String providerId = getArguments() != null ? getArguments().getString(ARG_PROVIDER_ID) : null;
        editingProvider = providerId != null ? repository.getProvider(providerId) : null;

        setupDropdowns();
        setupModeToggle();
        populateInitialValues();

        binding.btnFetchModels.setOnClickListener(v -> runProbe(true));
        binding.btnTestConnection.setOnClickListener(v -> runProbe(false));
        binding.btnSaveProvider.setOnClickListener(v -> saveProvider());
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

    private void setupDropdowns() {
        binding.quickPresetDropdown.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_list_item_1, QUICK_PRESETS));
        binding.quickPresetDropdown.setOnItemClickListener((parent, v, position, id) -> applyQuickPreset(position));

        binding.authTypeDropdown.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_list_item_1, AUTH_LABELS));
        binding.authTypeDropdown.setOnItemClickListener((parent, v, position, id) -> {
            selectedAuthType = AuthType.values()[position];
            updateAuthUi();
        });
    }

    private void setupModeToggle() {
        binding.presetModeGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            selectedPreset = checkedId == R.id.btn_mode_custom
                    ? ProviderPreset.CUSTOM_URL
                    : ProviderPreset.OPENAI_COMPATIBLE;
            updatePresetModeUi();
        });
    }

    private void populateInitialValues() {
        AiStudioSettings defaults = repository.getSettings();
        if (editingProvider != null) {
            binding.editorTitle.setText(R.string.ai_providers_edit);
            selectedPreset = editingProvider.getPreset();
            selectedAuthType = editingProvider.getAuthType();

            binding.presetModeGroup.check(selectedPreset == ProviderPreset.CUSTOM_URL
                    ? R.id.btn_mode_custom : R.id.btn_mode_openai);
            binding.inputName.setText(editingProvider.getName());
            binding.inputBaseUrl.setText(editingProvider.getBaseUrl());
            binding.inputChatPath.setText(editingProvider.getChatCompletionsPath());
            binding.inputModelsPath.setText(editingProvider.getModelsPath());
            binding.inputAuthHeader.setText(editingProvider.getAuthHeaderName());
            binding.inputModel.setText(editingProvider.getModelId());
            binding.inputTemperature.setText(String.valueOf(editingProvider.getTemperature()));
            binding.inputMaxTokens.setText(String.valueOf(editingProvider.getMaxTokens()));
            binding.inputTimeout.setText(String.valueOf(editingProvider.getTimeoutSeconds()));
            binding.switchStreaming.setChecked(editingProvider.isStreamingEnabled());
            binding.switchLocalHttp.setChecked(editingProvider.isAllowLocalCleartext());

            if (repository.hasApiKey(editingProvider.getId())) {
                binding.apiKeyLayout.setHelperText(getString(R.string.ai_providers_api_key_keep_helper));
                binding.checkboxClearKey.setVisibility(View.VISIBLE);
            }

            Map<String, String> existingHeaders = repository.getCustomHeaders(editingProvider);
            if (!existingHeaders.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (Map.Entry<String, String> entry : existingHeaders.entrySet()) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(entry.getKey()).append(": ").append(entry.getValue());
                }
                binding.inputCustomHeaders.setText(sb.toString());
            }
        } else {
            binding.editorTitle.setText(R.string.ai_providers_add);
            binding.presetModeGroup.check(R.id.btn_mode_openai);
            binding.inputBaseUrl.setText("https://api.openai.com/v1");
            binding.inputChatPath.setText(AiProviderConfig.DEFAULT_CHAT_PATH);
            binding.inputModelsPath.setText(AiProviderConfig.DEFAULT_MODELS_PATH);
            binding.inputAuthHeader.setText(AuthType.BEARER_TOKEN.getDefaultHeaderName());
            binding.inputModel.setText("gpt-4o-mini");
            binding.inputTemperature.setText(String.valueOf(defaults.getDefaultTemperature()));
            binding.inputMaxTokens.setText(String.valueOf(defaults.getDefaultMaxTokens()));
            binding.inputTimeout.setText(String.valueOf(defaults.getDefaultTimeoutSeconds()));
            binding.switchStreaming.setChecked(defaults.isStreamingByDefault());
            binding.switchLocalHttp.setChecked(false);
        }

        binding.authTypeDropdown.setText(AUTH_LABELS[selectedAuthType.ordinal()], false);
        updatePresetModeUi();
        updateAuthUi();
    }

    private void applyQuickPreset(int position) {
        switch (position) {
            case 0 -> {
                binding.inputName.setText("OpenAI");
                binding.inputBaseUrl.setText("https://api.openai.com/v1");
                binding.inputChatPath.setText("chat/completions");
                binding.inputModelsPath.setText("models");
                binding.inputModel.setText("gpt-4o-mini");
                setAuthType(AuthType.BEARER_TOKEN);
            }
            case 1 -> {
                binding.inputName.setText("OpenRouter");
                binding.inputBaseUrl.setText("https://openrouter.ai/api/v1");
                binding.inputChatPath.setText("chat/completions");
                binding.inputModelsPath.setText("models");
                binding.inputModel.setText("openai/gpt-4o-mini");
                setAuthType(AuthType.BEARER_TOKEN);
            }
            case 2 -> {
                binding.inputName.setText("Groq");
                binding.inputBaseUrl.setText("https://api.groq.com/openai/v1");
                binding.inputChatPath.setText("chat/completions");
                binding.inputModelsPath.setText("models");
                binding.inputModel.setText("llama-3.3-70b-versatile");
                setAuthType(AuthType.BEARER_TOKEN);
            }
            case 3 -> {
                binding.inputName.setText("Gemini OpenAI");
                binding.inputBaseUrl.setText("https://generativelanguage.googleapis.com/v1beta/openai");
                binding.inputChatPath.setText("chat/completions");
                binding.inputModelsPath.setText("models");
                binding.inputModel.setText("gemini-2.5-flash");
                setAuthType(AuthType.BEARER_TOKEN);
            }
            default -> {
                binding.inputChatPath.setText("chat/completions");
                binding.inputModelsPath.setText("models");
            }
        }
    }

    private void setAuthType(AuthType type) {
        selectedAuthType = type;
        binding.authTypeDropdown.setText(AUTH_LABELS[type.ordinal()], false);
        binding.inputAuthHeader.setText(type.getDefaultHeaderName());
        updateAuthUi();
    }

    private void updatePresetModeUi() {
        boolean isOpenAi = selectedPreset == ProviderPreset.OPENAI_COMPATIBLE;
        binding.quickPresetLayout.setVisibility(isOpenAi ? View.VISIBLE : View.GONE);
    }

    private void updateAuthUi() {
        boolean needsSecret = selectedAuthType.requiresSecret();
        binding.authHeaderLayout.setVisibility(needsSecret ? View.VISIBLE : View.GONE);
        binding.apiKeyLayout.setVisibility(needsSecret ? View.VISIBLE : View.GONE);
        if (needsSecret && textOf(binding.inputAuthHeader).isEmpty()) {
            binding.inputAuthHeader.setText(selectedAuthType.getDefaultHeaderName());
        }
    }

    private ParsedForm parseForm() {
        clearErrors();
        String name = textOf(binding.inputName);
        String baseUrl = textOf(binding.inputBaseUrl);
        String chatPath = textOf(binding.inputChatPath);
        String modelsPath = textOf(binding.inputModelsPath);
        String authHeader = textOf(binding.inputAuthHeader);
        String modelId = textOf(binding.inputModel);

        double temperature;
        try {
            temperature = Double.parseDouble(textOf(binding.inputTemperature));
        } catch (NumberFormatException e) {
            binding.temperatureLayout.setError("Invalid number");
            return null;
        }

        int maxTokens;
        try {
            maxTokens = Integer.parseInt(textOf(binding.inputMaxTokens));
        } catch (NumberFormatException e) {
            binding.maxTokensLayout.setError("Invalid integer");
            return null;
        }

        int timeoutSeconds;
        try {
            timeoutSeconds = Integer.parseInt(textOf(binding.inputTimeout));
        } catch (NumberFormatException e) {
            binding.timeoutLayout.setError("Invalid integer");
            return null;
        }

        Map<String, String> customHeaders;
        try {
            customHeaders = parseCustomHeaders(textOf(binding.inputCustomHeaders));
        } catch (IllegalArgumentException e) {
            binding.customHeadersLayout.setError(e.getMessage());
            return null;
        }

        AiProviderConfig.Builder builder = editingProvider != null
                ? editingProvider.toBuilder()
                : new AiProviderConfig.Builder();

        AiProviderConfig candidate = builder
                .name(name)
                .preset(selectedPreset)
                .baseUrl(baseUrl)
                .chatCompletionsPath(chatPath.isEmpty() ? AiProviderConfig.DEFAULT_CHAT_PATH : chatPath)
                .modelsPath(modelsPath)
                .authType(selectedAuthType)
                .authHeaderName(authHeader)
                .modelId(modelId)
                .customHeaderNames(new ArrayList<>(customHeaders.keySet()))
                .temperature(temperature)
                .maxTokens(maxTokens)
                .timeoutSeconds(timeoutSeconds)
                .streamingEnabled(binding.switchStreaming.isChecked())
                .allowLocalCleartext(binding.switchLocalHttp.isChecked())
                .build();

        try {
            AiProviderRepository.validateProvider(candidate, customHeaders);
        } catch (IllegalArgumentException e) {
            String msg = e.getMessage() != null ? e.getMessage() : "Invalid configuration";
            if (msg.contains("name")) {
                binding.nameLayout.setError(msg);
            } else if (msg.contains("URL") || msg.contains("HTTPS") || msg.contains("scheme")) {
                binding.baseUrlLayout.setError(msg);
            } else if (msg.contains("Temperature")) {
                binding.temperatureLayout.setError(msg);
            } else if (msg.contains("Max tokens")) {
                binding.maxTokensLayout.setError(msg);
            } else if (msg.contains("Timeout")) {
                binding.timeoutLayout.setError(msg);
            } else {
                binding.baseUrlLayout.setError(msg);
            }
            return null;
        }

        String enteredKey = textOf(binding.inputApiKey);
        boolean clearKey = binding.checkboxClearKey.isChecked();
        String effectiveKey = !enteredKey.isEmpty()
                ? enteredKey
                : (!clearKey && editingProvider != null ? repository.getApiKey(editingProvider.getId()) : null);

        return new ParsedForm(candidate, enteredKey, clearKey, effectiveKey, customHeaders);
    }

    private void runProbe(boolean pickModel) {
        ParsedForm form = parseForm();
        if (form == null) return;

        setTestingState(true);
        executor.execute(() -> {
            ProviderConnectionTester.ConnectionResult result =
                    connectionTester.testConnection(form.config, form.effectiveApiKey, form.customHeaders);
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                if (binding == null || !isAdded()) return;
                setTestingState(false);
                binding.testResultText.setVisibility(View.VISIBLE);
                binding.testResultText.setText(result.getMessage() + " (" + result.getLatencyMs() + " ms)");
                binding.testResultText.setTextColor(ThemeUtils.getColor(
                        binding.testResultText,
                        result.isSuccess() ? R.attr.colorPrimary : R.attr.colorError
                ));

                if (pickModel && result.isSuccess()) {
                    List<String> models = result.getDiscoveredModels();
                    if (models.isEmpty()) {
                        SketchwareUtil.toast(getString(R.string.ai_providers_no_models_found));
                    } else {
                        String[] arr = models.toArray(new String[0]);
                        new MaterialAlertDialogBuilder(requireContext())
                                .setTitle(R.string.ai_providers_pick_model)
                                .setItems(arr, (dialog, which) -> binding.inputModel.setText(arr[which]))
                                .show();
                    }
                }
            });
        });
    }

    private void saveProvider() {
        ParsedForm form = parseForm();
        if (form == null) return;
        if (form.config.getAuthType().requiresSecret()
                && (form.effectiveApiKey == null || form.effectiveApiKey.isEmpty())) {
            binding.apiKeyLayout.setError("API key is required for " + form.config.getAuthType().name());
            return;
        }
        repository.saveProvider(form.config, form.enteredApiKey, form.clearExistingKey, form.customHeaders);
        SketchwareUtil.toast(getString(R.string.ai_providers_saved));
        getParentFragmentManager().setFragmentResult(RESULT_KEY, Bundle.EMPTY);
        dismiss();
    }

    private void setTestingState(boolean testing) {
        binding.testProgress.setVisibility(testing ? View.VISIBLE : View.GONE);
        binding.btnTestConnection.setEnabled(!testing);
        binding.btnFetchModels.setEnabled(!testing);
        binding.btnSaveProvider.setEnabled(!testing);
    }

    private void clearErrors() {
        binding.nameLayout.setError(null);
        binding.baseUrlLayout.setError(null);
        binding.chatPathLayout.setError(null);
        binding.modelsPathLayout.setError(null);
        binding.authHeaderLayout.setError(null);
        binding.apiKeyLayout.setError(null);
        binding.customHeadersLayout.setError(null);
        binding.temperatureLayout.setError(null);
        binding.maxTokensLayout.setError(null);
        binding.timeoutLayout.setError(null);
    }

    private static Map<String, String> parseCustomHeaders(String raw) {
        Map<String, String> map = new LinkedHashMap<>();
        if (raw == null || raw.trim().isEmpty()) {
            return map;
        }
        String[] lines = raw.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            int sep = trimmed.indexOf(':');
            if (sep <= 0) {
                throw new IllegalArgumentException("Expected 'Header-Name: value' format");
            }
            String name = trimmed.substring(0, sep).trim();
            String value = trimmed.substring(sep + 1).trim();
            EndpointValidator.validateHeaderName(name);
            EndpointValidator.validateHeaderValue(value);
            map.put(name, value);
        }
        return map;
    }

    private static String textOf(android.widget.TextView editText) {
        return editText.getText() != null ? editText.getText().toString().trim() : "";
    }

    private static final class ParsedForm {
        final AiProviderConfig config;
        final String enteredApiKey;
        final boolean clearExistingKey;
        final String effectiveApiKey;
        final Map<String, String> customHeaders;

        ParsedForm(AiProviderConfig config, String enteredApiKey, boolean clearExistingKey,
                   String effectiveApiKey, Map<String, String> customHeaders) {
            this.config = config;
            this.enteredApiKey = enteredApiKey;
            this.clearExistingKey = clearExistingKey;
            this.effectiveApiKey = effectiveApiKey;
            this.customHeaders = customHeaders;
        }
    }
}
