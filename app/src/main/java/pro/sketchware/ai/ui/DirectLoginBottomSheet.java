package pro.sketchware.ai.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import pro.sketchware.R;
import pro.sketchware.ai.accounts.BridgeHubClient;
import pro.sketchware.ai.auth.AuthenticationManager;
import pro.sketchware.ai.auth.OAuthCallbackDispatcher;
import pro.sketchware.ai.auth.OAuthManager;
import pro.sketchware.ai.model.AccountSession;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.ProviderAuthMethod;
import pro.sketchware.ai.model.ProviderConnectionStatus;
import pro.sketchware.ai.model.ProviderModelInfo;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.providers.AIProviderManager;
import pro.sketchware.ai.providers.ProviderConnectionTester;
import pro.sketchware.ai.providers.ProviderMetadata;
import pro.sketchware.ai.providers.ProviderPresetCatalog;
import pro.sketchware.databinding.DialogDirectLoginBinding;
import pro.sketchware.utility.SketchwareUtil;

/**
 * Clean 1-step Direct Account Sign-In Bottom Sheet (No MCP required).
 * Combines AntiGem Bridge browser sign-in (Antigravity, Claude Code, Codex, OpenCode, DeepSeek),
 * official Browser OAuth PKCE / GitHub Device Flow, and clean single-key/preset login
 * while keeping advanced HTTP/Header fields collapsed behind an optional link.
 */
public class DirectLoginBottomSheet extends BottomSheetDialogFragment {

    public static final String RESULT_KEY = "direct_login_saved";
    private static final String ARG_FAMILY = "arg_family";
    private static final String ARG_PRESET_HINT = "arg_preset_hint";

    private DialogDirectLoginBinding binding;
    private AIProviderManager providerManager;
    private BridgeHubClient bridgeClient;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private ProviderType family = ProviderType.GOOGLE_ANTIGRAVITY;
    private String presetHint = "";
    @Nullable
    private ProviderPresetCatalog.PresetEntry selectedCatalogPreset;
    private final List<ProviderPresetCatalog.PresetEntry> filteredPresets = new ArrayList<>();
    @Nullable
    private String activeClaudeLoginId;

    public static DirectLoginBottomSheet newInstance(@NonNull ProviderType family,
                                                     @Nullable String presetHint) {
        DirectLoginBottomSheet sheet = new DirectLoginBottomSheet();
        Bundle args = new Bundle();
        args.putString(ARG_FAMILY, family.name());
        if (presetHint != null) args.putString(ARG_PRESET_HINT, presetHint);
        sheet.setArguments(args);
        return sheet;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = DialogDirectLoginBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        providerManager = new AIProviderManager(requireContext());
        bridgeClient = new BridgeHubClient();

        Bundle args = getArguments();
        if (args != null) {
            try {
                family = ProviderType.valueOf(args.getString(ARG_FAMILY, ProviderType.GOOGLE_ANTIGRAVITY.name()));
            } catch (IllegalArgumentException ignored) {
                family = ProviderType.GOOGLE_ANTIGRAVITY;
            }
            presetHint = args.getString(ARG_PRESET_HINT, "");
        }

        renderHeaderAndSections();
        probeBridgeAvailability();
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

    private void renderHeaderAndSections() {
        ProviderMetadata meta = providerManager.getRegistry().getAdapter(family).getMetadata();
        String displayTitle = meta.getTitle();
        if ("deepseek".equalsIgnoreCase(presetHint)) displayTitle = "DeepSeek Harness";
        else if ("opencode".equalsIgnoreCase(presetHint)) displayTitle = "OpenCode / Compatible";
        else if ("ollama".equalsIgnoreCase(presetHint)) displayTitle = "On-Device / Local AI";

        binding.dlLogo.setImageResource(meta.getIconResId());
        binding.dlTitle.setText(getString(R.string.ai_direct_login_title, displayTitle));
        binding.dlSubtitle.setText(meta.getTagline());
        binding.dlComplianceNote.setText(meta.getComplianceNote());

        boolean showBridge = family == ProviderType.GOOGLE_ANTIGRAVITY
                || family == ProviderType.ANTHROPIC_CLAUDE
                || family == ProviderType.OPENAI
                || "deepseek".equalsIgnoreCase(presetHint)
                || "opencode".equalsIgnoreCase(presetHint);
        binding.dlBridgeCard.setVisibility(showBridge ? View.VISIBLE : View.GONE);

        boolean showOauth = family == ProviderType.GOOGLE_ANTIGRAVITY
                || family == ProviderType.GOOGLE_GEMINI
                || family == ProviderType.GITLAB
                || family == ProviderType.GITHUB_COPILOT;
        binding.dlOauthSection.setVisibility(showOauth ? View.VISIBLE : View.GONE);

        if (family == ProviderType.GITHUB_COPILOT) {
            binding.dlClientIdLayout.setHint("GitHub OAuth App Client ID");
            binding.btnDlOauthLaunch.setText("GitHub 1-Tap Device Sign-In");
        } else if (family == ProviderType.GITLAB) {
            binding.dlClientIdLayout.setHint("GitLab Application Client ID");
            binding.btnDlOauthLaunch.setText("Sign in with GitLab (OAuth PKCE)");
        } else {
            binding.dlClientIdLayout.setHint("Google OAuth 2.0 Client ID (saved once)");
            String savedClientId = providerManager.getRepository().getSettings().getSavedGoogleClientId();
            if (!savedClientId.isEmpty()) {
                binding.dlInputClientId.setText(savedClientId);
            }
            binding.btnDlOauthLaunch.setText("Continue with Google Browser PKCE");
        }

        setupPresetDropdownIfNeeded();
        binding.dlInputModel.setText(selectedCatalogPreset != null
                ? selectedCatalogPreset.defaultModel
                : family.getDefaultModelId());

        if (family == ProviderType.ANTHROPIC_CLAUDE) {
            binding.dlKeyLayout.setHint("Anthropic Console API Key (sk-ant-...)");
        } else if (family == ProviderType.GOOGLE_GEMINI || family == ProviderType.GOOGLE_ANTIGRAVITY) {
            binding.dlKeyLayout.setHint("Gemini Developer API Key (AIza...)");
        } else if (family == ProviderType.GITHUB_COPILOT) {
            binding.dlKeyLayout.setHint("GitHub Personal Access Token (ghp_...)");
        } else if (family == ProviderType.GITLAB) {
            binding.dlKeyLayout.setHint("GitLab Personal Access Token (glpat-...)");
        } else {
            binding.dlKeyLayout.setHint(getString(R.string.ai_direct_login_key_hint));
        }

        binding.btnDlBridgeSignin.setOnClickListener(v -> triggerBridgeSignIn());
        binding.btnDlBridgeCheck.setOnClickListener(v -> checkBridgeSignedInAccount());
        binding.btnDlBridgeForward.setOnClickListener(v -> promptBridgeCallbackForward());
        binding.btnDlOauthLaunch.setOnClickListener(v -> launchBrowserOAuth());
        binding.btnDlPasteCallback.setOnClickListener(v -> promptPkcePasteCallback());
        binding.btnDlVerifyConnect.setOnClickListener(v -> verifyAndConnectDirectKey());
        binding.btnDlAdvanced.setOnClickListener(v -> {
            dismiss();
            ProviderEditorBottomSheet.newInstance(null, family)
                    .show(getParentFragmentManager(), "provider_editor");
        });
    }

    private void setupPresetDropdownIfNeeded() {
        filteredPresets.clear();
        if (family == ProviderType.CUSTOM_COMPATIBLE) {
            for (ProviderPresetCatalog.PresetEntry entry : ProviderPresetCatalog.listPresets()) {
                String lower = entry.providerName.toLowerCase(Locale.ROOT);
                if ("deepseek".equalsIgnoreCase(presetHint) && !lower.contains("deepseek")) continue;
                filteredPresets.add(entry);
            }
            if (filteredPresets.isEmpty()) {
                filteredPresets.addAll(ProviderPresetCatalog.listPresets());
            }
            binding.dlPresetLayout.setVisibility(View.VISIBLE);
            String[] labels = new String[filteredPresets.size()];
            for (int i = 0; i < filteredPresets.size(); i++) {
                labels[i] = filteredPresets.get(i).label;
            }
            binding.dlDropdownPreset.setAdapter(new ArrayAdapter<>(
                    requireContext(), android.R.layout.simple_list_item_1, labels));
            selectedCatalogPreset = filteredPresets.get(0);
            if ("ollama".equalsIgnoreCase(presetHint)) {
                for (ProviderPresetCatalog.PresetEntry e : filteredPresets) {
                    if (e.providerName.toLowerCase(Locale.ROOT).contains("ollama")) {
                        selectedCatalogPreset = e;
                        break;
                    }
                }
            }
            binding.dlDropdownPreset.setText(selectedCatalogPreset.label, false);
            binding.dlDropdownPreset.setOnItemClickListener((p, v, pos, id) -> {
                selectedCatalogPreset = filteredPresets.get(pos);
                binding.dlInputModel.setText(selectedCatalogPreset.defaultModel);
                binding.dlKeyLayout.setVisibility(
                        selectedCatalogPreset.authMethod == ProviderAuthMethod.NONE ? View.GONE : View.VISIBLE);
            });
            binding.dlKeyLayout.setVisibility(
                    selectedCatalogPreset.authMethod == ProviderAuthMethod.NONE ? View.GONE : View.VISIBLE);
        } else {
            binding.dlPresetLayout.setVisibility(View.GONE);
        }
    }

    private void probeBridgeAvailability() {
        if (binding == null || binding.dlBridgeCard.getVisibility() != View.VISIBLE) return;
        String bridgeUrl = providerManager.getRepository().getSettings().getBridgeBaseUrl();
        binding.dlBridgeStatus.setText("Checking AntiGem Bridge at " + bridgeUrl + "…");
        executor.execute(() -> {
            BridgeHubClient.BridgeStatus st = bridgeClient.probeBridge(bridgeUrl, findBridgeSecret(), isLoopback(bridgeUrl));
            if (!isAdded() || binding == null) return;
            requireActivity().runOnUiThread(() -> {
                if (!isAdded() || binding == null) return;
                if (st.reachable) {
                    String ver = st.version.isEmpty() ? "" : (" v" + st.version);
                    binding.dlBridgeStatus.setText("AntiGem Bridge Online" + ver
                            + (st.hubActive ? " • AGY Hub Ready" : ""));
                } else {
                    binding.dlBridgeStatus.setText("Bridge Offline (" + bridgeUrl
                            + ") — start AntiGem Bridge for CLI sign-in or use Direct API Key below.");
                }
            });
        });
    }

    private void triggerBridgeSignIn() {
        String bridgeUrl = providerManager.getRepository().getSettings().getBridgeBaseUrl();
        String secret = findBridgeSecret();
        boolean allowLocal = isLoopback(bridgeUrl);

        if (family == ProviderType.GOOGLE_ANTIGRAVITY) {
            SketchwareUtil.toast("Starting Antigravity Google sign-in via Bridge…");
            executor.execute(() -> {
                BridgeHubClient.ActionResult res = bridgeClient.startAntigravityLogin(bridgeUrl, secret, allowLocal);
                if (!isAdded()) return;
                requireActivity().runOnUiThread(() -> {
                    if (!isAdded()) return;
                    if (res.success && !res.url.isEmpty()) {
                        openExternalBrowser(res.url);
                        SketchwareUtil.toast("Approve Google login in browser, then tap Check Signed-In Account.");
                    } else if (res.success) {
                        SketchwareUtil.toast("Login started on Bridge. Complete browser auth then tap Check Signed-In Account.");
                    } else {
                        SketchwareUtil.toastError("Bridge unreachable or rejected: " + res.message);
                    }
                });
            });
            return;
        }

        if (family == ProviderType.ANTHROPIC_CLAUDE) {
            String[] choices = {"Claude Subscription (Pro / Max)", "Anthropic Console (API Billing)"};
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Claude Code Bridge Sign-In")
                    .setItems(choices, (d, which) -> {
                        String method = which == 0 ? "claudeai" : "console";
                        executor.execute(() -> {
                            BridgeHubClient.ClaudeLoginState st =
                                    bridgeClient.startClaudeLogin(bridgeUrl, secret, method, allowLocal);
                            if (!isAdded()) return;
                            requireActivity().runOnUiThread(() -> {
                                if (!isAdded()) return;
                                if (!st.success) {
                                    SketchwareUtil.toastError(st.error.isEmpty() ? "Claude Bridge login failed" : st.error);
                                    return;
                                }
                                activeClaudeLoginId = st.loginId;
                                String url = !st.automaticUrl.isEmpty() ? st.automaticUrl : st.manualUrl;
                                if (!url.isEmpty()) {
                                    openExternalBrowser(url);
                                }
                                if (!st.manualUrl.isEmpty()) {
                                    promptClaudeManualCode(st.loginId);
                                }
                            });
                        });
                    })
                    .show();
            return;
        }

        String slug = family == ProviderType.OPENAI ? "codex"
                : ("deepseek".equalsIgnoreCase(presetHint) ? "dsh" : "opencode");
        executor.execute(() -> {
            BridgeHubClient.AgentBridgeStatus st = bridgeClient.fetchAgentStatus(bridgeUrl, secret, slug, allowLocal);
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                if (!isAdded()) return;
                if (!st.reachable) {
                    SketchwareUtil.toastError("Bridge offline at " + bridgeUrl);
                } else if (!st.installed) {
                    SketchwareUtil.toastError(slug + " CLI is not installed on Bridge host.");
                } else {
                    saveBridgeConnectedProvider(family == ProviderType.OPENAI ? "OpenAI Codex (Bridge)" : "Bridge Agent",
                            slug, st.version, "", "");
                }
            });
        });
    }

    private void checkBridgeSignedInAccount() {
        String bridgeUrl = providerManager.getRepository().getSettings().getBridgeBaseUrl();
        String secret = findBridgeSecret();
        boolean allowLocal = isLoopback(bridgeUrl);

        if (family == ProviderType.GOOGLE_ANTIGRAVITY) {
            executor.execute(() -> {
                BridgeHubClient.AntigravityAccountsState agy =
                        bridgeClient.fetchAntigravityAccounts(bridgeUrl, secret, allowLocal);
                BridgeHubClient.QuotaSnapshot quota = agy.signedIn
                        ? bridgeClient.fetchQuotas(bridgeUrl, secret, allowLocal)
                        : new BridgeHubClient.QuotaSnapshot(false, "", "");
                if (!isAdded()) return;
                requireActivity().runOnUiThread(() -> {
                    if (!isAdded()) return;
                    if (!agy.success) {
                        SketchwareUtil.toastError(agy.error);
                        return;
                    }
                    if (!agy.signedIn) {
                        SketchwareUtil.toastError("No signed-in Antigravity account found yet on Bridge.");
                        return;
                    }
                    saveAntigravityBridgeAccount(agy, quota);
                });
            });
            return;
        }

        if (family == ProviderType.ANTHROPIC_CLAUDE && activeClaudeLoginId != null) {
            String id = activeClaudeLoginId;
            executor.execute(() -> {
                BridgeHubClient.ClaudeLoginState st = bridgeClient.pollClaudeLogin(bridgeUrl, secret, id, allowLocal);
                if (!isAdded()) return;
                requireActivity().runOnUiThread(() -> {
                    if (!isAdded()) return;
                    if ("success".equalsIgnoreCase(st.state)) {
                        saveBridgeConnectedProvider("Claude Code (Bridge)", "Claude Bridge",
                                "CLI OAuth", "", "Claude Subscription");
                    } else {
                        SketchwareUtil.toast("Claude login status: " + st.state
                                + (st.error.isEmpty() ? "" : (" — " + st.error)));
                    }
                });
            });
        }
    }

    private void promptBridgeCallbackForward() {
        EditText et = new EditText(requireContext());
        et.setHint("http://localhost:.../callback?...");
        et.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Forward Loopback Callback to Bridge")
                .setView(et)
                .setNegativeButton(R.string.common_word_cancel, null)
                .setPositiveButton(R.string.ai_chat_apply, (d, w) -> {
                    String url = et.getText() != null ? et.getText().toString().trim() : "";
                    String bridgeUrl = providerManager.getRepository().getSettings().getBridgeBaseUrl();
                    String secret = findBridgeSecret();
                    executor.execute(() -> {
                        BridgeHubClient.ActionResult res = "opencode".equalsIgnoreCase(presetHint)
                                ? bridgeClient.forwardOpenCodeCallback(bridgeUrl, secret, url, isLoopback(bridgeUrl))
                                : bridgeClient.forwardAntigravityCallback(bridgeUrl, secret, url, isLoopback(bridgeUrl));
                        if (!isAdded()) return;
                        requireActivity().runOnUiThread(() -> {
                            if (res.success) {
                                SketchwareUtil.toast("Callback forwarded! Checking account...");
                                checkBridgeSignedInAccount();
                            } else {
                                SketchwareUtil.toastError(res.message);
                            }
                        });
                    });
                })
                .show();
    }

    private void promptClaudeManualCode(@NonNull String loginId) {
        EditText et = new EditText(requireContext());
        et.setHint("Paste authorization code from Claude");
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Complete Claude Code Login")
                .setMessage("If browser redirect doesn't return automatically, paste the code shown by Claude:")
                .setView(et)
                .setNegativeButton(R.string.common_word_cancel, null)
                .setPositiveButton("Submit Code", (d, w) -> {
                    String code = et.getText() != null ? et.getText().toString().trim() : "";
                    String bridgeUrl = providerManager.getRepository().getSettings().getBridgeBaseUrl();
                    executor.execute(() -> {
                        BridgeHubClient.ClaudeLoginState res = bridgeClient.submitClaudeLoginCode(
                                bridgeUrl, findBridgeSecret(), loginId, code, isLoopback(bridgeUrl));
                        if (!isAdded()) return;
                        requireActivity().runOnUiThread(() -> {
                            if (res.success) {
                                SketchwareUtil.toast("Code accepted! Verifying account...");
                                checkBridgeSignedInAccount();
                            } else {
                                SketchwareUtil.toastError(res.error);
                            }
                        });
                    });
                })
                .show();
    }

    private void launchBrowserOAuth() {
        String clientId = textOf(binding.dlInputClientId);
        if (family == ProviderType.GITHUB_COPILOT) {
            if (clientId.isEmpty()) {
                binding.dlClientIdLayout.setError("GitHub OAuth App Client ID required");
                return;
            }
            binding.dlClientIdLayout.setError(null);
            AiProviderConfig draft = providerManager.getRegistry().getAdapter(ProviderType.GITHUB_COPILOT).getMetadata()
                    .createDefaultConfig("GitHub Account")
                    .toBuilder()
                    .authMethod(ProviderAuthMethod.GITHUB_DEVICE_FLOW)
                    .authType(AuthType.BEARER_TOKEN)
                    .oauthClientId(clientId)
                    .oauthScopes(OAuthManager.GITHUB_DEFAULT_SCOPES)
                    .oauthTokenUrl(OAuthManager.GITHUB_ACCESS_TOKEN_URL)
                    .build();
            SketchwareUtil.toast("Requesting GitHub device verification code...");
            executor.execute(() -> {
                OAuthManager.DeviceCodeResult code = providerManager.getOAuthManager().requestGitHubDeviceCode(
                        OAuthManager.GITHUB_DEVICE_CODE_URL, clientId, OAuthManager.GITHUB_DEFAULT_SCOPES, false);
                if (!isAdded()) return;
                requireActivity().runOnUiThread(() -> {
                    if (!isAdded()) return;
                    if (!code.isSuccess()) {
                        SketchwareUtil.toastError(code.getErrorMessage());
                        return;
                    }
                    new MaterialAlertDialogBuilder(requireContext())
                            .setTitle(R.string.ai_accounts_device_title)
                            .setMessage(getString(R.string.ai_accounts_device_instructions) + "\n\n" + code.getUserCode())
                            .setNegativeButton(R.string.common_word_cancel, null)
                            .setPositiveButton(R.string.ai_accounts_device_copy_open, (d, w) -> {
                                ClipboardManager cm = (ClipboardManager)
                                        requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
                                if (cm != null) {
                                    cm.setPrimaryClip(ClipData.newPlainText("GitHub Code", code.getUserCode()));
                                }
                                String target = !code.getVerificationUriComplete().isEmpty()
                                        ? code.getVerificationUriComplete() : code.getVerificationUri();
                                openExternalBrowser(target);
                                executor.execute(() -> {
                                    AuthenticationManager.AuthFlowOutcome out =
                                            providerManager.getAuthenticationManager().completeGitHubDeviceFlow(
                                                    draft, code, OAuthManager.GITHUB_ACCESS_TOKEN_URL,
                                                    OAuthManager.GITHUB_USER_URL, () -> !isAdded());
                                    if (!isAdded()) return;
                                    requireActivity().runOnUiThread(() -> {
                                        if (out.isSuccess()) {
                                            notifySavedAndClose(out.getMessage());
                                        } else {
                                            SketchwareUtil.toastError(out.getMessage());
                                        }
                                    });
                                });
                            })
                            .show();
                });
            });
            return;
        }

        if (clientId.isEmpty()) {
            binding.dlClientIdLayout.setError("Enter your OAuth Client ID once (or use Bridge / Direct Key)");
            return;
        }
        binding.dlClientIdLayout.setError(null);
        if (family == ProviderType.GOOGLE_GEMINI || family == ProviderType.GOOGLE_ANTIGRAVITY) {
            AiStudioSettings updated = providerManager.getRepository().getSettings()
                    .toBuilder().savedGoogleClientId(clientId).build();
            providerManager.getRepository().saveSettings(updated);
        }

        AiProviderConfig draft = providerManager.getRegistry().getAdapter(family).getMetadata()
                .createDefaultConfig(family.getDisplayName())
                .toBuilder()
                .authMethod(ProviderAuthMethod.OAUTH2_PKCE)
                .authType(AuthType.BEARER_TOKEN)
                .authHeaderName("Authorization")
                .oauthClientId(clientId)
                .oauthScopes(family == ProviderType.GITLAB
                        ? OAuthManager.GITLAB_DEFAULT_SCOPES
                        : OAuthManager.GOOGLE_DEFAULT_SCOPES)
                .oauthAuthorizeUrl(family == ProviderType.GITLAB
                        ? OAuthManager.gitlabAuthorizeUrl(family.getDefaultBaseUrl())
                        : OAuthManager.GOOGLE_AUTH_URL)
                .oauthTokenUrl(family == ProviderType.GITLAB
                        ? OAuthManager.gitlabTokenUrl(family.getDefaultBaseUrl())
                        : OAuthManager.GOOGLE_TOKEN_URL)
                .build();

        try {
            String url = providerManager.getAuthenticationManager()
                    .buildPkceAuthorizationUrl(requireContext(), draft);
            openExternalBrowser(url);
            SketchwareUtil.toast(getString(R.string.ai_accounts_pkce_waiting));
        } catch (IllegalArgumentException e) {
            binding.dlClientIdLayout.setError(e.getMessage());
        }
    }

    private void promptPkcePasteCallback() {
        OAuthCallbackDispatcher.PendingTransaction tx =
                OAuthCallbackDispatcher.getPendingTransaction(requireContext());
        if (tx == null) {
            SketchwareUtil.toastError("Tap Continue with Browser OAuth first.");
            return;
        }
        EditText et = new EditText(requireContext());
        et.setHint(getString(R.string.ai_accounts_paste_callback_hint));
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_accounts_paste_callback_title)
                .setView(et)
                .setNegativeButton(R.string.common_word_cancel, null)
                .setPositiveButton(R.string.ai_chat_apply, (d, w) -> {
                    String url = et.getText() != null ? et.getText().toString().trim() : "";
                    OAuthCallbackDispatcher.clearPendingTransaction(requireContext());
                    executor.execute(() -> {
                        AuthenticationManager.AuthFlowOutcome out =
                                providerManager.getAuthenticationManager().completePkceCallback(
                                        tx.draftConfig, url, tx.state, tx.codeVerifier, null);
                        if (!isAdded()) return;
                        requireActivity().runOnUiThread(() -> {
                            if (out.isSuccess()) {
                                notifySavedAndClose(out.getMessage());
                            } else {
                                SketchwareUtil.toastError(out.getMessage());
                            }
                        });
                    });
                })
                .show();
    }

    private void verifyAndConnectDirectKey() {
        String key = textOf(binding.dlInputKey);
        String model = textOf(binding.dlInputModel);

        AiProviderConfig.Builder b;
        if (selectedCatalogPreset != null) {
            b = new AiProviderConfig.Builder()
                    .name(selectedCatalogPreset.providerName)
                    .providerType(selectedCatalogPreset.providerType)
                    .baseUrl(selectedCatalogPreset.baseUrl)
                    .chatCompletionsPath(selectedCatalogPreset.chatPath)
                    .modelsPath(selectedCatalogPreset.modelsPath)
                    .authType(selectedCatalogPreset.authType)
                    .authHeaderName(selectedCatalogPreset.authType.getDefaultHeaderName())
                    .authMethod(selectedCatalogPreset.authMethod)
                    .allowLocalCleartext(selectedCatalogPreset.allowLocalCleartext)
                    .reasoningEffort(selectedCatalogPreset.defaultEffort);
        } else {
            b = providerManager.getRegistry().getAdapter(family).getMetadata()
                    .createDefaultConfig(family.getDisplayName())
                    .toBuilder()
                    .authMethod(family == ProviderType.GOOGLE_GEMINI || family == ProviderType.ANTHROPIC_CLAUDE
                            || family == ProviderType.GOOGLE_ANTIGRAVITY
                            ? ProviderAuthMethod.API_KEY
                            : (family == ProviderType.GITHUB_COPILOT || family == ProviderType.GITLAB
                                    ? ProviderAuthMethod.BEARER_TOKEN : ProviderAuthMethod.API_KEY));
        }

        if (!model.isEmpty()) b.modelId(model);
        AiProviderConfig draft = b.build();

        if (draft.getAuthType().requiresSecret() && key.isEmpty()) {
            binding.dlKeyLayout.setError("Enter API key or token");
            return;
        }
        binding.dlKeyLayout.setError(null);
        binding.btnDlVerifyConnect.setEnabled(false);
        binding.btnDlVerifyConnect.setText(R.string.ai_providers_testing);

        executor.execute(() -> {
            ProviderConnectionTester.ConnectionResult probe =
                    providerManager.getRegistry().getAdapter(draft).testConnection(
                            draft, key, Collections.emptyMap(), new okhttp3.OkHttpClient());
            if (!isAdded() || binding == null) return;
            requireActivity().runOnUiThread(() -> {
                if (!isAdded() || binding == null) return;
                binding.btnDlVerifyConnect.setEnabled(true);
                binding.btnDlVerifyConnect.setText(R.string.ai_direct_login_connect_btn);
                if (!probe.isSuccess()) {
                    SketchwareUtil.toastError("Verification failed: " + probe.getMessage());
                    return;
                }
                AiProviderConfig saved = providerManager.getAuthenticationManager()
                        .connectApiKeyAccount(draft, key, false, null, "");
                providerManager.setActiveProvider(saved.getId());
                if (!probe.getDiscoveredModels().isEmpty()) {
                    List<ProviderModelInfo> infos = new ArrayList<>();
                    for (String mid : probe.getDiscoveredModels()) {
                        infos.add(new ProviderModelInfo(
                                mid, mid, saved.getProviderType(), true, true, false, 128_000, "Verified"));
                    }
                    providerManager.getModelRegistry().cacheDiscoveredModels(saved.getId(), infos);
                }
                notifySavedAndClose("Connected " + saved.getName() + " (" + probe.getLatencyMs() + " ms)");
            });
        });
    }

    private void saveAntigravityBridgeAccount(BridgeHubClient.AntigravityAccountsState agy,
                                              BridgeHubClient.QuotaSnapshot quota) {
        String bridgeUrl = providerManager.getRepository().getSettings().getBridgeBaseUrl();
        AiProviderConfig cfg = providerManager.getRegistry().getAdapter(ProviderType.ANTIGEM_BRIDGE).getMetadata()
                .createDefaultConfig("Antigravity (Bridge)")
                .toBuilder()
                .baseUrl(bridgeUrl)
                .accountLabel(agy.activeEmail)
                .allowLocalCleartext(isLoopback(bridgeUrl))
                .build();
        AiProviderConfig saved = providerManager.getRepository().saveProvider(cfg, findBridgeSecret(), false, null);
        AccountSession session = new AccountSession.Builder()
                .providerId(saved.getId())
                .accountIdentifier(agy.activeEmail)
                .accountDisplayName(!agy.activeName.isEmpty() ? agy.activeName : agy.activeEmail)
                .authMethod(ProviderAuthMethod.BEARER_TOKEN)
                .status(ProviderConnectionStatus.CONNECTED)
                .statusMessage("Active via AntiGem Bridge")
                .planLabel(quota.planLabel)
                .quotaSummary(quota.summary)
                .agentVersion("AGY Hub")
                .lastVerifiedAtMs(System.currentTimeMillis())
                .build();
        providerManager.getAuthenticationManager().saveSession(session);
        providerManager.setActiveProvider(saved.getId());
        notifySavedAndClose("Signed in to Antigravity: " + agy.activeEmail);
    }

    private void saveBridgeConnectedProvider(String name, String label, String version,
                                             String email, String plan) {
        String bridgeUrl = providerManager.getRepository().getSettings().getBridgeBaseUrl();
        AiProviderConfig cfg = providerManager.getRegistry().getAdapter(ProviderType.ANTIGEM_BRIDGE).getMetadata()
                .createDefaultConfig(name)
                .toBuilder()
                .baseUrl(bridgeUrl)
                .accountLabel(email.isEmpty() ? label : email)
                .allowLocalCleartext(isLoopback(bridgeUrl))
                .build();
        AiProviderConfig saved = providerManager.getRepository().saveProvider(cfg, findBridgeSecret(), false, null);
        AccountSession session = new AccountSession.Builder()
                .providerId(saved.getId())
                .accountIdentifier(email.isEmpty() ? label : email)
                .accountDisplayName(name)
                .authMethod(ProviderAuthMethod.BEARER_TOKEN)
                .status(ProviderConnectionStatus.CONNECTED)
                .statusMessage("Verified via AntiGem Bridge")
                .planLabel(plan)
                .agentVersion(version)
                .lastVerifiedAtMs(System.currentTimeMillis())
                .build();
        providerManager.getAuthenticationManager().saveSession(session);
        providerManager.setActiveProvider(saved.getId());
        notifySavedAndClose("Connected " + name);
    }

    private void notifySavedAndClose(String msg) {
        SketchwareUtil.toast(msg);
        getParentFragmentManager().setFragmentResult(RESULT_KEY, new Bundle());
        dismiss();
    }

    private void openExternalBrowser(String url) {
        if (!OAuthManager.launchCustomTabOrBrowser(requireContext(), url)) {
            SketchwareUtil.toastError(getString(R.string.ai_accounts_pkce_launch_failed));
        }
    }

    @Nullable
    private String findBridgeSecret() {
        for (AiProviderConfig p : providerManager.getRepository().listProviders()) {
            if (p.getProviderType() == ProviderType.ANTIGEM_BRIDGE) {
                return providerManager.getCredentialStore().getApiKey(p.getId());
            }
        }
        return null;
    }

    private static boolean isLoopback(String url) {
        String l = url != null ? url.toLowerCase(Locale.ROOT) : "";
        return l.startsWith("http://127.0.0.1") || l.startsWith("http://localhost");
    }

    private static String textOf(android.widget.TextView tv) {
        return tv.getText() != null ? tv.getText().toString().trim() : "";
    }
}
