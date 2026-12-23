package pro.sketchware.ai.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import pro.sketchware.R;
import pro.sketchware.ai.auth.AuthenticationManager;
import pro.sketchware.ai.auth.OAuthCallbackDispatcher;
import pro.sketchware.ai.auth.OAuthManager;
import pro.sketchware.ai.auth.OAuthPkceUtil;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.ProviderAuthMethod;
import pro.sketchware.ai.model.ProviderModelInfo;
import pro.sketchware.ai.model.ProviderPreset;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.model.ReasoningEffort;
import pro.sketchware.ai.providers.AIProviderManager;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.providers.ProviderConnectionTester;
import pro.sketchware.ai.providers.ProviderPresetCatalog;
import pro.sketchware.ai.security.EndpointValidator;
import pro.sketchware.databinding.DialogAiProviderEditorBinding;
import pro.sketchware.databinding.DialogGithubDeviceFlowBinding;
import pro.sketchware.utility.SketchwareUtil;

/**
 * Multi-AI account connection & configuration sheet supporting official Google OAuth 2.0 PKCE,
 * GitHub OAuth Device Flow, Anthropic Claude API keys, OpenAI API keys, Google Antigravity
 * Interactions endpoints, and Custom URL compatible servers.
 */
public class ProviderEditorBottomSheet extends BottomSheetDialogFragment {

    public static final String RESULT_KEY = "provider_editor_saved";
    private static final String ARG_PROVIDER_ID = "provider_id";
    private static final String ARG_PRESET_TYPE = "preset_type";

    private static final ProviderType[] FAMILY_VALUES = ProviderType.values();
    private static final ProviderAuthMethod[] AUTH_METHOD_VALUES = ProviderAuthMethod.values();
    private static final ReasoningEffort[] EFFORT_VALUES = ReasoningEffort.values();

    private DialogAiProviderEditorBinding binding;
    private AIProviderManager providerManager;
    private AiProviderRepository repository;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Nullable
    private AiProviderConfig editingProvider;
    private ProviderType selectedFamily = ProviderType.OPENAI;
    private ProviderAuthMethod selectedAuthMethod = ProviderAuthMethod.API_KEY;
    private AuthType selectedHttpAuthType = AuthType.BEARER_TOKEN;
    private ProviderPreset selectedPreset = ProviderPreset.OPENAI_COMPATIBLE;
    private ReasoningEffort selectedEffort = ReasoningEffort.DEFAULT;

    public static ProviderEditorBottomSheet newInstance(@Nullable String providerId) {
        return newInstance(providerId, null);
    }

    public static ProviderEditorBottomSheet newInstance(@Nullable String providerId,
                                                        @Nullable ProviderType presetType) {
        ProviderEditorBottomSheet sheet = new ProviderEditorBottomSheet();
        Bundle args = new Bundle();
        if (providerId != null) {
            args.putString(ARG_PROVIDER_ID, providerId);
        }
        if (presetType != null) {
            args.putString(ARG_PRESET_TYPE, presetType.name());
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
        providerManager = new AIProviderManager(requireContext());
        repository = providerManager.getRepository();

        Bundle args = getArguments();
        String providerId = args != null ? args.getString(ARG_PROVIDER_ID) : null;
        editingProvider = providerId != null ? repository.getProvider(providerId) : null;

        String rawPresetType = args != null ? args.getString(ARG_PRESET_TYPE) : null;
        ProviderType initialType = null;
        if (rawPresetType != null) {
            try {
                initialType = ProviderType.valueOf(rawPresetType);
            } catch (IllegalArgumentException ignored) {
            }
        }

        setupDropdowns();
        setupModeToggle();
        populateInitialValues(initialType);

        binding.btnFetchModels.setOnClickListener(v -> runProbe(true));
        binding.btnTestConnection.setOnClickListener(v -> runProbe(false));
        binding.btnAuthorizePkce.setOnClickListener(v -> startGooglePkceAuth());
        binding.btnPasteOauthCallback.setOnClickListener(v -> showManualCallbackPasteDialog());
        binding.btnGithubDeviceFlow.setOnClickListener(v -> startGitHubDeviceFlow());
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
        String[] familyLabels = new String[FAMILY_VALUES.length];
        for (int i = 0; i < FAMILY_VALUES.length; i++) {
            familyLabels[i] = FAMILY_VALUES[i].getDisplayName();
        }
        binding.providerFamilyDropdown.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_list_item_1, familyLabels));
        binding.providerFamilyDropdown.setOnItemClickListener((p, v, pos, id) -> {
            applyProviderFamilyDefaults(FAMILY_VALUES[pos], true);
        });

        String[] authLabels = new String[AUTH_METHOD_VALUES.length];
        for (int i = 0; i < AUTH_METHOD_VALUES.length; i++) {
            authLabels[i] = AUTH_METHOD_VALUES[i].getDisplayName();
        }
        binding.authTypeDropdown.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_list_item_1, authLabels));
        binding.authTypeDropdown.setOnItemClickListener((p, v, pos, id) -> {
            selectedAuthMethod = AUTH_METHOD_VALUES[pos];
            syncAuthTypeFromMethod(selectedAuthMethod);
            updateAuthUi();
        });

        binding.quickPresetDropdown.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_list_item_1, ProviderPresetCatalog.getPresetLabels()));
        binding.quickPresetDropdown.setOnItemClickListener((parent, v, position, id) -> applyQuickPreset(position));

        String[] effortLabels = new String[EFFORT_VALUES.length];
        for (int i = 0; i < EFFORT_VALUES.length; i++) {
            effortLabels[i] = EFFORT_VALUES[i].getDisplayName();
        }
        binding.dropdownReasoningEffort.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_list_item_1, effortLabels));
        binding.dropdownReasoningEffort.setOnItemClickListener((p, v, pos, id) -> {
            selectedEffort = EFFORT_VALUES[pos];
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

    private void populateInitialValues(@Nullable ProviderType requestedType) {
        AiStudioSettings defaults = repository.getSettings();
        if (editingProvider != null) {
            binding.editorTitle.setText(R.string.ai_providers_edit);
            selectedFamily = editingProvider.getProviderType();
            selectedAuthMethod = editingProvider.getAuthMethod();
            selectedHttpAuthType = editingProvider.getAuthType();
            selectedPreset = editingProvider.getPreset();

            binding.providerFamilyDropdown.setText(selectedFamily.getDisplayName(), false);
            binding.authTypeDropdown.setText(selectedAuthMethod.getDisplayName(), false);
            binding.presetModeGroup.check(selectedPreset == ProviderPreset.CUSTOM_URL
                    ? R.id.btn_mode_custom : R.id.btn_mode_openai);

            binding.inputName.setText(editingProvider.getName());
            binding.inputAccountLabel.setText(editingProvider.getAccountLabel());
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
            selectedEffort = editingProvider.getReasoningEffort();
            binding.dropdownReasoningEffort.setText(selectedEffort.getDisplayName(), false);

            binding.inputOauthClientId.setText(editingProvider.getOauthClientId());
            binding.inputGithubClientId.setText(editingProvider.getOauthClientId());
            binding.inputOauthScopes.setText(editingProvider.getOauthScopes().isEmpty()
                    ? defaultScopesFor(selectedFamily, selectedAuthMethod)
                    : editingProvider.getOauthScopes());
            binding.inputOauthAuthUrl.setText(editingProvider.getOauthAuthorizeUrl().isEmpty()
                    ? OAuthManager.GOOGLE_AUTH_URL : editingProvider.getOauthAuthorizeUrl());
            binding.inputOauthTokenUrl.setText(editingProvider.getOauthTokenUrl().isEmpty()
                    ? OAuthManager.GOOGLE_TOKEN_URL : editingProvider.getOauthTokenUrl());
            binding.inputOauthRedirect.setText(editingProvider.getOauthRedirectUri().isEmpty()
                    ? OAuthPkceUtil.DEFAULT_REDIRECT_URI : editingProvider.getOauthRedirectUri());
            binding.inputGcpProject.setText(editingProvider.getGoogleCloudProject());

            if (providerManager.getCredentialStore().hasAnyCredential(editingProvider.getId())) {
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
            binding.complianceNoticeText.setText(selectedFamily.getOfficialComplianceNote());
        } else {
            binding.editorTitle.setText(R.string.ai_providers_add);
            ProviderType initial = requestedType != null ? requestedType : ProviderType.OPENAI;
            binding.inputTemperature.setText(String.valueOf(defaults.getDefaultTemperature()));
            binding.inputMaxTokens.setText(String.valueOf(defaults.getDefaultMaxTokens()));
            binding.inputTimeout.setText(String.valueOf(defaults.getDefaultTimeoutSeconds()));
            binding.switchStreaming.setChecked(defaults.isStreamingByDefault());
            binding.switchLocalHttp.setChecked(false);
            selectedEffort = ReasoningEffort.DEFAULT;
            binding.dropdownReasoningEffort.setText(selectedEffort.getDisplayName(), false);
            applyProviderFamilyDefaults(initial, true);
        }

        updatePresetModeUi();
        updateAuthUi();
    }

    private void applyProviderFamilyDefaults(@NonNull ProviderType family, boolean overwriteFields) {
        selectedFamily = family;
        binding.providerFamilyDropdown.setText(family.getDisplayName(), false);
        binding.complianceNoticeText.setText(family.getOfficialComplianceNote());

        selectedAuthMethod = family.getDefaultAuthMethod();
        binding.authTypeDropdown.setText(selectedAuthMethod.getDisplayName(), false);
        selectedHttpAuthType = family.getDefaultAuthType();

        selectedPreset = family == ProviderType.CUSTOM_COMPATIBLE
                ? ProviderPreset.CUSTOM_URL : ProviderPreset.OPENAI_COMPATIBLE;
        binding.presetModeGroup.check(selectedPreset == ProviderPreset.CUSTOM_URL
                ? R.id.btn_mode_custom : R.id.btn_mode_openai);

        if (overwriteFields) {
            binding.inputName.setText(family.getDisplayName());
            binding.inputBaseUrl.setText(family.getDefaultBaseUrl());
            binding.inputChatPath.setText(family.getDefaultChatPath());
            binding.inputModelsPath.setText(family.getDefaultModelsPath());
            binding.inputAuthHeader.setText(family.getDefaultAuthHeaderName());
            binding.inputModel.setText(family.getDefaultModelId());
            if (family == ProviderType.GITLAB) {
                binding.inputOauthAuthUrl.setText(OAuthManager.gitlabAuthorizeUrl(family.getDefaultBaseUrl()));
                binding.inputOauthTokenUrl.setText(OAuthManager.gitlabTokenUrl(family.getDefaultBaseUrl()));
            } else {
                binding.inputOauthAuthUrl.setText(OAuthManager.GOOGLE_AUTH_URL);
                binding.inputOauthTokenUrl.setText(family == ProviderType.GITHUB_COPILOT
                        ? OAuthManager.GITHUB_ACCESS_TOKEN_URL : OAuthManager.GOOGLE_TOKEN_URL);
            }
            binding.inputOauthRedirect.setText(OAuthPkceUtil.DEFAULT_REDIRECT_URI);
            binding.inputOauthScopes.setText(defaultScopesFor(family, selectedAuthMethod));
            binding.switchLocalHttp.setChecked(family == ProviderType.ANTIGEM_BRIDGE);
        }

        updatePresetModeUi();
        updateAuthUi();
    }

    private void applyQuickPreset(int position) {
        List<ProviderPresetCatalog.PresetEntry> presets = ProviderPresetCatalog.listPresets();
        if (position < 0 || position >= presets.size()) return;
        ProviderPresetCatalog.PresetEntry entry = presets.get(position);
        binding.inputName.setText(entry.providerName);
        binding.inputBaseUrl.setText(entry.baseUrl);
        binding.inputChatPath.setText(entry.chatPath);
        binding.inputModelsPath.setText(entry.modelsPath);
        binding.inputModel.setText(entry.defaultModel);
        binding.switchLocalHttp.setChecked(entry.allowLocalCleartext);
        selectedPreset = entry.presetMode;
        binding.presetModeGroup.check(selectedPreset == ProviderPreset.CUSTOM_URL
                ? R.id.btn_mode_custom : R.id.btn_mode_openai);
        selectedEffort = entry.defaultEffort;
        binding.dropdownReasoningEffort.setText(selectedEffort.getDisplayName(), false);
        setAuthMethod(entry.authMethod);
    }

    private void setAuthMethod(@NonNull ProviderAuthMethod method) {
        selectedAuthMethod = method;
        binding.authTypeDropdown.setText(method.getDisplayName(), false);
        syncAuthTypeFromMethod(method);
        updateAuthUi();
    }

    private void syncAuthTypeFromMethod(@NonNull ProviderAuthMethod method) {
        switch (method) {
            case API_KEY -> {
                selectedHttpAuthType = selectedFamily == ProviderType.OPENAI
                        || selectedFamily == ProviderType.CUSTOM_COMPATIBLE
                        ? AuthType.BEARER_TOKEN : AuthType.API_KEY_HEADER;
                binding.inputAuthHeader.setText(selectedFamily == ProviderType.ANTHROPIC_CLAUDE
                        ? "x-api-key"
                        : (selectedFamily == ProviderType.GOOGLE_GEMINI
                        || selectedFamily == ProviderType.GOOGLE_ANTIGRAVITY
                        ? "x-goog-api-key" : selectedHttpAuthType.getDefaultHeaderName()));
            }
            case OAUTH2_PKCE, GITHUB_DEVICE_FLOW, BEARER_TOKEN -> {
                selectedHttpAuthType = AuthType.BEARER_TOKEN;
                binding.inputAuthHeader.setText("Authorization");
            }
            case CUSTOM_HEADER -> {
                selectedHttpAuthType = AuthType.CUSTOM_HEADER;
                if (textOf(binding.inputAuthHeader).isEmpty()) {
                    binding.inputAuthHeader.setText(AuthType.CUSTOM_HEADER.getDefaultHeaderName());
                }
            }
            case NONE -> {
                selectedHttpAuthType = AuthType.NONE;
                binding.inputAuthHeader.setText("");
            }
        }
    }

    private void updatePresetModeUi() {
        boolean showQuickPresets = selectedFamily == ProviderType.CUSTOM_COMPATIBLE;
        binding.presetModeGroup.setVisibility(showQuickPresets ? View.VISIBLE : View.GONE);
        binding.quickPresetLayout.setVisibility(
                showQuickPresets && selectedPreset == ProviderPreset.OPENAI_COMPATIBLE
                        ? View.VISIBLE : View.GONE);
    }

    private void updateAuthUi() {
        boolean pkce = selectedAuthMethod == ProviderAuthMethod.OAUTH2_PKCE;
        boolean deviceFlow = selectedAuthMethod == ProviderAuthMethod.GITHUB_DEVICE_FLOW;
        boolean manualSecret = selectedAuthMethod == ProviderAuthMethod.API_KEY
                || selectedAuthMethod == ProviderAuthMethod.BEARER_TOKEN
                || selectedAuthMethod == ProviderAuthMethod.CUSTOM_HEADER;

        binding.oauthPkceSection.setVisibility(pkce ? View.VISIBLE : View.GONE);
        binding.githubDeviceSection.setVisibility(deviceFlow ? View.VISIBLE : View.GONE);
        binding.authHeaderLayout.setVisibility(manualSecret ? View.VISIBLE : View.GONE);
        binding.apiKeyLayout.setVisibility((manualSecret || editingProvider != null)
                && selectedAuthMethod != ProviderAuthMethod.NONE ? View.VISIBLE : View.GONE);

        if (pkce && textOf(binding.inputOauthRedirect).isEmpty()) {
            binding.inputOauthRedirect.setText(OAuthPkceUtil.DEFAULT_REDIRECT_URI);
        }
        if (pkce && textOf(binding.inputOauthAuthUrl).isEmpty()) {
            binding.inputOauthAuthUrl.setText(OAuthManager.GOOGLE_AUTH_URL);
        }
        if (pkce && textOf(binding.inputOauthTokenUrl).isEmpty()) {
            binding.inputOauthTokenUrl.setText(OAuthManager.GOOGLE_TOKEN_URL);
        }
        if (pkce && textOf(binding.inputOauthScopes).isEmpty()) {
            binding.inputOauthScopes.setText(OAuthManager.GOOGLE_DEFAULT_SCOPES);
        }
    }

    private void startGooglePkceAuth() {
        ParsedForm form = parseForm();
        if (form == null) return;
        String clientId = textOf(binding.inputOauthClientId);
        if (clientId.isEmpty()) {
            binding.oauthClientIdLayout.setError("Enter your Google OAuth 2.0 Client ID");
            return;
        }
        AiProviderConfig draft = form.config.toBuilder()
                .authMethod(ProviderAuthMethod.OAUTH2_PKCE)
                .authType(AuthType.BEARER_TOKEN)
                .oauthClientId(clientId)
                .oauthScopes(textOf(binding.inputOauthScopes))
                .oauthAuthorizeUrl(textOf(binding.inputOauthAuthUrl))
                .oauthTokenUrl(textOf(binding.inputOauthTokenUrl))
                .oauthRedirectUri(textOf(binding.inputOauthRedirect))
                .googleCloudProject(textOf(binding.inputGcpProject))
                .build();

        try {
            String authUrl = providerManager.getAuthenticationManager()
                    .buildPkceAuthorizationUrl(requireContext(), draft);
            boolean launched = OAuthManager.launchCustomTabOrBrowser(requireContext(), authUrl);
            if (launched) {
                SketchwareUtil.toast(getString(R.string.ai_accounts_pkce_waiting));
                dismiss();
            } else {
                SketchwareUtil.toastError(getString(R.string.ai_accounts_pkce_launch_failed));
            }
        } catch (IllegalArgumentException e) {
            binding.oauthAuthUrlLayout.setError(e.getMessage());
        }
    }

    private void startGitHubDeviceFlow() {
        ParsedForm form = parseForm();
        if (form == null) return;
        String clientId = textOf(binding.inputGithubClientId);
        if (clientId.isEmpty()) {
            binding.githubClientIdLayout.setError("Enter your GitHub OAuth App Client ID");
            return;
        }
        AiProviderConfig draft = form.config.toBuilder()
                .providerType(ProviderType.GITHUB_COPILOT)
                .authMethod(ProviderAuthMethod.GITHUB_DEVICE_FLOW)
                .authType(AuthType.BEARER_TOKEN)
                .oauthClientId(clientId)
                .oauthScopes(OAuthManager.GITHUB_DEFAULT_SCOPES)
                .oauthTokenUrl(OAuthManager.GITHUB_ACCESS_TOKEN_URL)
                .build();

        setTestingState(true);
        executor.execute(() -> {
            OAuthManager.DeviceCodeResult codeRes = providerManager.getOAuthManager().requestGitHubDeviceCode(
                    OAuthManager.GITHUB_DEVICE_CODE_URL, clientId, OAuthManager.GITHUB_DEFAULT_SCOPES, false);
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                if (!isAdded()) return;
                setTestingState(false);
                if (!codeRes.isSuccess()) {
                    SketchwareUtil.toastError(codeRes.getErrorMessage());
                    return;
                }
                showGitHubDeviceDialog(draft, codeRes);
            });
        });
    }

    private void showGitHubDeviceDialog(@NonNull AiProviderConfig draft,
                                        @NonNull OAuthManager.DeviceCodeResult codeRes) {
        DialogGithubDeviceFlowBinding dlgBinding = DialogGithubDeviceFlowBinding.inflate(getLayoutInflater());
        dlgBinding.deviceUserCode.setText(codeRes.getUserCode());
        dlgBinding.deviceVerificationUri.setText(codeRes.getVerificationUri());

        AtomicBoolean cancelled = new AtomicBoolean(false);
        AlertDialog dialog = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_accounts_device_title)
                .setView(dlgBinding.getRoot())
                .setCancelable(false)
                .create();

        dlgBinding.btnCopyAndOpenGithub.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("GitHub Device Code", codeRes.getUserCode()));
            }
            String target = !codeRes.getVerificationUriComplete().isEmpty()
                    ? codeRes.getVerificationUriComplete() : codeRes.getVerificationUri();
            OAuthManager.launchCustomTabOrBrowser(requireContext(), target);
            SketchwareUtil.toast("Code copied: " + codeRes.getUserCode());
        });

        dlgBinding.btnCancelDeviceFlow.setOnClickListener(v -> {
            cancelled.set(true);
            dialog.dismiss();
        });

        dialog.show();

        executor.execute(() -> {
            AuthenticationManager.AuthFlowOutcome outcome =
                    providerManager.getAuthenticationManager().completeGitHubDeviceFlow(
                            draft,
                            codeRes,
                            OAuthManager.GITHUB_ACCESS_TOKEN_URL,
                            OAuthManager.GITHUB_USER_URL,
                            cancelled::get
                    );
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                if (dialog.isShowing()) {
                    dialog.dismiss();
                }
                if (!isAdded()) return;
                if (outcome.isSuccess()) {
                    SketchwareUtil.toast(outcome.getMessage());
                    getParentFragmentManager().setFragmentResult(RESULT_KEY, Bundle.EMPTY);
                    dismiss();
                } else if (!outcome.isCancelled()) {
                    SketchwareUtil.toastError(outcome.getMessage());
                }
            });
        });
    }

    private ParsedForm parseForm() {
        clearErrors();
        String name = textOf(binding.inputName);
        String accountLabel = textOf(binding.inputAccountLabel);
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
            customHeaders = EndpointValidator.parseCustomHeaders(textOf(binding.inputCustomHeaders));
        } catch (IllegalArgumentException e) {
            binding.customHeadersLayout.setError(e.getMessage());
            return null;
        }

        String oauthClient = selectedAuthMethod == ProviderAuthMethod.GITHUB_DEVICE_FLOW
                ? textOf(binding.inputGithubClientId)
                : textOf(binding.inputOauthClientId);

        AiProviderConfig.Builder builder = editingProvider != null
                ? editingProvider.toBuilder()
                : new AiProviderConfig.Builder();

        AiProviderConfig candidate = builder
                .name(name)
                .accountLabel(accountLabel)
                .providerType(selectedFamily)
                .authMethod(selectedAuthMethod)
                .preset(selectedPreset)
                .baseUrl(baseUrl)
                .chatCompletionsPath(chatPath.isEmpty() && selectedFamily != ProviderType.GITHUB_COPILOT
                        ? AiProviderConfig.DEFAULT_CHAT_PATH : chatPath)
                .modelsPath(modelsPath)
                .authType(selectedHttpAuthType)
                .authHeaderName(authHeader)
                .modelId(modelId)
                .oauthClientId(oauthClient)
                .oauthScopes(textOf(binding.inputOauthScopes))
                .oauthAuthorizeUrl(textOf(binding.inputOauthAuthUrl))
                .oauthTokenUrl(textOf(binding.inputOauthTokenUrl))
                .oauthRedirectUri(textOf(binding.inputOauthRedirect))
                .googleCloudProject(textOf(binding.inputGcpProject))
                .customHeaderNames(new ArrayList<>(customHeaders.keySet()))
                .temperature(temperature)
                .maxTokens(maxTokens)
                .timeoutSeconds(timeoutSeconds)
                .streamingEnabled(binding.switchStreaming.isChecked())
                .allowLocalCleartext(binding.switchLocalHttp.isChecked())
                .reasoningEffort(selectedEffort)
                .build();

        try {
            AiProviderRepository.validateProvider(candidate, customHeaders);
        } catch (IllegalArgumentException e) {
            String msg = e.getMessage() != null ? e.getMessage() : "Invalid configuration";
            if (msg.contains("name")) {
                binding.nameLayout.setError(msg);
            } else if (msg.contains("Temperature")) {
                binding.temperatureLayout.setError(msg);
            } else if (msg.contains("Max tokens")) {
                binding.maxTokensLayout.setError(msg);
            } else if (msg.contains("Timeout")) {
                binding.timeoutLayout.setError(msg);
            } else if (msg.contains("redirect")) {
                binding.oauthRedirectLayout.setError(msg);
            } else {
                binding.baseUrlLayout.setError(msg);
            }
            return null;
        }

        String enteredKey = textOf(binding.inputApiKey);
        boolean clearKey = binding.checkboxClearKey.isChecked();
        String effectiveKey = !enteredKey.isEmpty()
                ? enteredKey
                : (!clearKey && editingProvider != null
                ? providerManager.getCredentialStore().getEffectiveAccessSecret(editingProvider.getId()) : null);

        return new ParsedForm(candidate, enteredKey, clearKey, effectiveKey, customHeaders);
    }

    private void runProbe(boolean pickModel) {
        ParsedForm form = parseForm();
        if (form == null) return;

        setTestingState(true);
        executor.execute(() -> {
            ProviderConnectionTester.ConnectionResult result =
                    providerManager.getRegistry().getAdapter(form.config).testConnection(
                            form.config, form.effectiveApiKey, form.customHeaders, new okhttp3.OkHttpClient());
            List<ProviderModelInfo> richModels = pickModel && result.isSuccess()
                    ? providerManager.getRegistry().getAdapter(form.config).listSupportedModels(
                    form.config, form.effectiveApiKey, form.customHeaders, new okhttp3.OkHttpClient())
                    : new ArrayList<>();
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                if (binding == null || !isAdded()) return;
                setTestingState(false);
                binding.testResultText.setVisibility(View.VISIBLE);
                binding.testResultText.setText(result.getMessage() + " (" + result.getLatencyMs() + " ms)");
                binding.testResultText.setTextColor(ContextCompat.getColor(
                        requireContext(),
                        result.isSuccess() ? R.color.ai_neon_green : R.color.ai_neon_red));

                if (pickModel && result.isSuccess()) {
                    List<ProviderModelInfo> choices = new ArrayList<>(richModels);
                    if (choices.isEmpty() && !result.getDiscoveredModels().isEmpty()) {
                        for (String id : result.getDiscoveredModels()) {
                            choices.add(new ProviderModelInfo(
                                    id, id, form.config.getProviderType(), true, true, false,
                                    form.config.getMaxTokens(), "Discovered"));
                        }
                    }
                    if (choices.isEmpty()) {
                        choices.addAll(providerManager.getModelRegistry().getDefaultModels(form.config.getProviderType()));
                    }
                    if (choices.isEmpty()) {
                        SketchwareUtil.toast(getString(R.string.ai_providers_no_models_found));
                    } else {
                        String[] arr = new String[choices.size()];
                        for (int i = 0; i < choices.size(); i++) {
                            ProviderModelInfo m = choices.get(i);
                            arr[i] = m.getId() + "\n" + m.formatCapabilitySummary();
                        }
                        new MaterialAlertDialogBuilder(requireContext())
                                .setTitle(R.string.ai_providers_pick_model)
                                .setItems(arr, (dialog, which) -> binding.inputModel.setText(choices.get(which).getId()))
                                .show();
                    }
                }
            });
        });
    }

    private void showManualCallbackPasteDialog() {
        OAuthCallbackDispatcher.PendingTransaction pending =
                OAuthCallbackDispatcher.getPendingTransaction(requireContext());
        if (pending == null) {
            SketchwareUtil.toastError("Tap Authorize in Browser (PKCE) first to start an OAuth state session.");
            return;
        }
        EditText input = new EditText(requireContext());
        input.setHint(R.string.ai_accounts_paste_callback_hint);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad, pad, pad);
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_accounts_paste_callback_title)
                .setView(input)
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .setPositiveButton(R.string.ai_chat_apply, (d, w) -> {
                    String pasted = textOf(input);
                    if (pasted.isEmpty()) return;
                    setTestingState(true);
                    executor.execute(() -> {
                        AuthenticationManager.AuthFlowOutcome outcome =
                                providerManager.getAuthenticationManager().completePkceCallback(
                                        pending.draftConfig, pasted, pending.state, pending.codeVerifier, null);
                        if (!isAdded()) return;
                        requireActivity().runOnUiThread(() -> {
                            if (!isAdded()) return;
                            setTestingState(false);
                            if (outcome.isSuccess()) {
                                OAuthCallbackDispatcher.clearPendingTransaction(requireContext());
                                SketchwareUtil.toast(outcome.getMessage());
                                getParentFragmentManager().setFragmentResult(RESULT_KEY, Bundle.EMPTY);
                                dismiss();
                            } else {
                                SketchwareUtil.toastError(outcome.getMessage());
                            }
                        });
                    });
                })
                .show();
    }

    private void saveProvider() {
        ParsedForm form = parseForm();
        if (form == null) return;
        if (form.config.getAuthMethod().isOAuthBased()
                && (form.effectiveApiKey == null || form.effectiveApiKey.isEmpty())) {
            SketchwareUtil.toastError("Tap Authorize / Sign In above to acquire OAuth tokens first, or switch Auth Flow to API Key.");
            return;
        }
        if (form.config.getAuthType().requiresSecret()
                && (form.effectiveApiKey == null || form.effectiveApiKey.isEmpty())) {
            binding.apiKeyLayout.setError("API key / token is required for " + form.config.getAuthMethod().getDisplayName());
            return;
        }
        providerManager.getAuthenticationManager().connectApiKeyAccount(
                form.config,
                form.enteredApiKey,
                form.clearExistingKey,
                form.customHeaders,
                form.config.getAccountLabel()
        );
        providerManager.getModelRegistry().clearCache(form.config.getId());
        SketchwareUtil.toast(getString(R.string.ai_providers_saved));
        getParentFragmentManager().setFragmentResult(RESULT_KEY, Bundle.EMPTY);
        dismiss();
    }

    private void setTestingState(boolean testing) {
        binding.testProgress.setVisibility(testing ? View.VISIBLE : View.GONE);
        binding.btnTestConnection.setEnabled(!testing);
        binding.btnFetchModels.setEnabled(!testing);
        binding.btnSaveProvider.setEnabled(!testing);
        binding.btnAuthorizePkce.setEnabled(!testing);
        binding.btnPasteOauthCallback.setEnabled(!testing);
        binding.btnGithubDeviceFlow.setEnabled(!testing);
    }

    private void clearErrors() {
        binding.nameLayout.setError(null);
        binding.baseUrlLayout.setError(null);
        binding.chatPathLayout.setError(null);
        binding.modelsPathLayout.setError(null);
        binding.authHeaderLayout.setError(null);
        binding.apiKeyLayout.setError(null);
        binding.customHeadersLayout.setError(null);
        binding.oauthClientIdLayout.setError(null);
        binding.oauthAuthUrlLayout.setError(null);
        binding.oauthRedirectLayout.setError(null);
        binding.githubClientIdLayout.setError(null);
        binding.temperatureLayout.setError(null);
        binding.maxTokensLayout.setError(null);
        binding.timeoutLayout.setError(null);
    }

    private static String defaultScopesFor(ProviderType family, ProviderAuthMethod method) {
        if (method == ProviderAuthMethod.GITHUB_DEVICE_FLOW || family == ProviderType.GITHUB_COPILOT) {
            return OAuthManager.GITHUB_DEFAULT_SCOPES;
        }
        if (family == ProviderType.GITLAB) {
            return OAuthManager.GITLAB_DEFAULT_SCOPES;
        }
        if (family == ProviderType.GOOGLE_GEMINI || family == ProviderType.GOOGLE_ANTIGRAVITY) {
            return OAuthManager.GOOGLE_DEFAULT_SCOPES;
        }
        return "";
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
