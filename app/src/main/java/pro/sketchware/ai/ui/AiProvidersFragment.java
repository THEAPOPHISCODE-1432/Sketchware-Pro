package pro.sketchware.ai.ui;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import pro.sketchware.R;
import pro.sketchware.ai.accounts.BridgeHubClient;
import pro.sketchware.ai.auth.AuthenticationManager;
import pro.sketchware.ai.auth.OAuthCallbackDispatcher;
import pro.sketchware.ai.model.AccountSession;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.ProviderAuthMethod;
import pro.sketchware.ai.model.ProviderConnectionStatus;
import pro.sketchware.ai.model.ProviderModelInfo;
import pro.sketchware.ai.model.ProviderType;
import pro.sketchware.ai.providers.AIProviderManager;
import pro.sketchware.ai.providers.ProviderConnectionTester;
import pro.sketchware.ai.providers.ProviderMetadata;
import pro.sketchware.ai.providers.SessionUsageTracker;
import pro.sketchware.databinding.FragmentAiProvidersBinding;
import pro.sketchware.databinding.ItemAiProviderBinding;
import pro.sketchware.databinding.ItemAvailableProviderBinding;
import pro.sketchware.utility.SketchwareUtil;

/**
 * Multi-AI Accounts Manager & Direct Login Hub (Module 1, Zero MCP clutter).
 * Displays active profile hero card, theme switcher (Clean Light White / Dark Neon),
 * AntiGem Bridge status bar, 1-tap direct login shortcuts (Antigravity, Claude, Codex,
 * Gemini, OpenCode, DeepSeek, GitHub, GitLab), and connected account cards.
 */
public class AiProvidersFragment extends Fragment implements OAuthCallbackDispatcher.CallbackListener {

    private FragmentAiProvidersBinding binding;
    private AIProviderManager providerManager;
    private BridgeHubClient bridgeClient;
    private ConnectedAccountAdapter connectedAdapter;
    private AvailableProviderAdapter availableAdapter;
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
        providerManager = new AIProviderManager(requireContext());
        bridgeClient = new BridgeHubClient();

        connectedAdapter = new ConnectedAccountAdapter();
        binding.providersRecycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.providersRecycler.setAdapter(connectedAdapter);

        availableAdapter = new AvailableProviderAdapter();
        binding.availableProvidersRecycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.availableProvidersRecycler.setAdapter(availableAdapter);
        availableAdapter.submit(providerManager.listAvailableProviders());

        setupQuickLoginStrip();
        setupThemeAndBridgeControls();

        binding.addProviderFab.setOnClickListener(
                v -> openDirectLogin(ProviderType.GOOGLE_ANTIGRAVITY, null));

        getChildFragmentManager().setFragmentResultListener(
                ProviderEditorBottomSheet.RESULT_KEY,
                getViewLifecycleOwner(),
                (requestKey, bundle) -> refreshList()
        );
        getChildFragmentManager().setFragmentResultListener(
                DirectLoginBottomSheet.RESULT_KEY,
                getViewLifecycleOwner(),
                (requestKey, bundle) -> refreshList()
        );

        refreshList();
        checkBridgeStatusAsync(false);
    }

    @Override
    public void onResume() {
        super.onResume();
        OAuthCallbackDispatcher.setListener(this);
        consumePendingOAuthCallback();
        refreshList();
    }

    @Override
    public void onPause() {
        super.onPause();
        OAuthCallbackDispatcher.setListener(null);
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

    @Override
    public void onOAuthCallbackReceived(@NonNull String callbackUri) {
        safeRunUi(this::consumePendingOAuthCallback);
    }

    private void setupQuickLoginStrip() {
        binding.btnQuickAntigravity.setOnClickListener(
                v -> openDirectLogin(ProviderType.GOOGLE_ANTIGRAVITY, null));
        binding.btnQuickClaude.setOnClickListener(
                v -> openDirectLogin(ProviderType.ANTHROPIC_CLAUDE, null));
        binding.btnQuickCodex.setOnClickListener(
                v -> openDirectLogin(ProviderType.OPENAI, null));
        binding.btnQuickGemini.setOnClickListener(
                v -> openDirectLogin(ProviderType.GOOGLE_GEMINI, null));
        binding.btnQuickOpencode.setOnClickListener(
                v -> openDirectLogin(ProviderType.CUSTOM_COMPATIBLE, "opencode"));
        binding.btnQuickDeepseek.setOnClickListener(
                v -> openDirectLogin(ProviderType.CUSTOM_COMPATIBLE, "deepseek"));
        binding.btnQuickGithub.setOnClickListener(
                v -> openDirectLogin(ProviderType.GITHUB_COPILOT, null));
        binding.btnQuickGitlab.setOnClickListener(
                v -> openDirectLogin(ProviderType.GITLAB, null));
    }

    private void setupThemeAndBridgeControls() {
        AiStudioSettings settings = providerManager.getRepository().getSettings();
        binding.btnToggleTheme.setText(settings.isLightTheme()
                ? R.string.ai_theme_dark : R.string.ai_theme_light);
        binding.btnToggleTheme.setOnClickListener(v -> {
            boolean nextLight = !providerManager.getRepository().getSettings().isLightTheme();
            if (getActivity() instanceof AiStudioActivity studio) {
                studio.applyThemeAndRecreate(nextLight);
            }
        });
        binding.btnCheckBridge.setOnClickListener(v -> checkBridgeStatusAsync(true));
        binding.btnBridgeSettings.setOnClickListener(v -> showBridgeSettingsDialog());
    }

    private void checkBridgeStatusAsync(boolean showToast) {
        if (binding == null) return;
        String bridgeUrl = providerManager.getRepository().getSettings().getBridgeBaseUrl();
        binding.bridgeStatusText.setText("Auto-scanning AntiGem Bridge (" + bridgeUrl + ")…");
        executor.execute(() -> {
            String token = findBridgeToken();
            BridgeHubClient.AutoScanResult scan = bridgeClient.probeBridgeAutoScan(bridgeUrl, token);
            BridgeHubClient.BridgeStatus bs = scan.status;
            if (bs.reachable && !scan.baseUrl.equalsIgnoreCase(bridgeUrl)) {
                providerManager.getRepository().saveSettings(
                        providerManager.getRepository().getSettings().toBuilder()
                                .bridgeBaseUrl(scan.baseUrl)
                                .build());
            }
            safeRunUi(() -> {
                if (bs.reachable && bs.authRequired) {
                    binding.bridgeStatusText.setText("Reachable (HTTP 401) at " + scan.baseUrl
                            + " — tap Token / URL to paste AntiGem token");
                    if (showToast) {
                        SketchwareUtil.toastError("Bridge found at " + scan.baseUrl + " — token required");
                    }
                } else if (bs.reachable) {
                    String ver = bs.version.isEmpty() ? "" : (" v" + bs.version);
                    binding.bridgeStatusText.setText("Online" + ver + " at " + scan.baseUrl
                            + (bs.hubActive ? " • AGY Hub Ready" : ""));
                    if (showToast) SketchwareUtil.toast("AntiGem Bridge Online" + ver);
                } else {
                    binding.bridgeStatusText.setText("Bridge Offline (In-App API Keys & OAuth work directly)");
                    if (showToast) SketchwareUtil.toastError("No local Bridge detected (ports 1238/1236/1240/1234)");
                }
            });
        });
    }

    private void showBridgeSettingsDialog() {
        if (!isAdded()) return;
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout container = new LinearLayout(requireContext());
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, 0);

        EditText urlInput = new EditText(requireContext());
        urlInput.setHint("Bridge URL (e.g. http://127.0.0.1:1238)");
        urlInput.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setText(providerManager.getRepository().getSettings().getBridgeBaseUrl());

        EditText tokenInput = new EditText(requireContext());
        String existingMasked = findBridgeToken() != null ? "Saved (paste new 12-char token to replace)" : "12-char AntiGem CSRF token (optional)";
        tokenInput.setHint(existingMasked);
        tokenInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        container.addView(urlInput);
        container.addView(tokenInput);

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("AntiGem Bridge Settings")
                .setMessage("Enter the URL (1238/1236/1240) and 12-char CSRF token from AntiGem Settings -> Server -> Connections if running AntiGem locally:")
                .setView(container)
                .setNeutralButton("Auto-Scan", (d, w) -> checkBridgeStatusAsync(true))
                .setNegativeButton(R.string.common_word_cancel, null)
                .setPositiveButton(R.string.ai_providers_save, (d, w) -> {
                    String nextUrl = urlInput.getText() != null ? urlInput.getText().toString().trim() : "";
                    String nextToken = tokenInput.getText() != null ? tokenInput.getText().toString().trim() : "";
                    try {
                        if (!nextUrl.isEmpty()) {
                            String lower = nextUrl.toLowerCase(Locale.ROOT);
                            boolean allowLocal = lower.startsWith("http://127.0.0.1") || lower.startsWith("http://localhost");
                            String valid = pro.sketchware.ai.security.EndpointValidator.validateBaseUrl(nextUrl, allowLocal);
                            providerManager.getRepository().saveSettings(
                                    providerManager.getRepository().getSettings().toBuilder()
                                            .bridgeBaseUrl(valid)
                                            .build());
                        }
                        if (!nextToken.isEmpty()) {
                            providerManager.getCredentialStore().saveBridgeToken(nextToken);
                        }
                        checkBridgeStatusAsync(true);
                    } catch (IllegalArgumentException e) {
                        SketchwareUtil.toastError(e.getMessage());
                    }
                })
                .show();
    }

    @Nullable
    private String findBridgeToken() {
        String hostToken = providerManager.getCredentialStore().getBridgeToken();
        if (hostToken != null && !hostToken.trim().isEmpty()) {
            return hostToken.trim();
        }
        for (AiProviderConfig p : providerManager.getRepository().listProviders()) {
            if (p.getProviderType() == ProviderType.ANTIGEM_BRIDGE) {
                return providerManager.getCredentialStore().getApiKey(p.getId());
            }
        }
        return null;
    }

    private void safeRunUi(@NonNull Runnable action) {
        Activity act = getActivity();
        if (act == null || act.isFinishing() || act.isDestroyed()) return;
        act.runOnUiThread(() -> {
            if (!isAdded() || binding == null) return;
            action.run();
        });
    }

    private void consumePendingOAuthCallback() {
        if (!isAdded()) return;
        String callbackUri = OAuthCallbackDispatcher.consumePendingCallback(requireContext());
        if (callbackUri == null || callbackUri.isEmpty()) return;

        OAuthCallbackDispatcher.PendingTransaction tx =
                OAuthCallbackDispatcher.getPendingTransaction(requireContext());
        OAuthCallbackDispatcher.clearPendingTransaction(requireContext());
        if (tx == null) {
            SketchwareUtil.toastError("OAuth callback received without an active login session.");
            return;
        }

        SketchwareUtil.toast("Completing OAuth 2.0 PKCE token exchange...");
        executor.execute(() -> {
            AuthenticationManager.AuthFlowOutcome outcome =
                    providerManager.getAuthenticationManager().completePkceCallback(
                            tx.draftConfig, callbackUri, tx.state, tx.codeVerifier, null);
            safeRunUi(() -> {
                if (outcome.isSuccess()) {
                    SketchwareUtil.toast(outcome.getMessage());
                    refreshList();
                } else {
                    SketchwareUtil.toastError(outcome.getMessage());
                }
            });
        });
    }

    private void refreshList() {
        if (binding == null) return;
        List<AIProviderManager.ManagedAccountItem> accounts = providerManager.listManagedAccounts();
        binding.emptyCard.setVisibility(accounts.isEmpty() ? View.VISIBLE : View.GONE);
        connectedAdapter.submit(accounts);

        int connectedCount = 0;
        int attentionCount = 0;
        AIProviderManager.ManagedAccountItem activeItem = null;
        for (AIProviderManager.ManagedAccountItem item : accounts) {
            ProviderConnectionStatus status = item.getSession().getStatus();
            if (status == ProviderConnectionStatus.ACTIVE || status == ProviderConnectionStatus.CONNECTED) {
                connectedCount++;
            } else if (status == ProviderConnectionStatus.EXPIRED
                    || status == ProviderConnectionStatus.ERROR
                    || status == ProviderConnectionStatus.AUTH_REQUIRED) {
                attentionCount++;
            }
            if (item.isActive()) {
                activeItem = item;
            }
        }
        String activeName = activeItem != null
                ? activeItem.getConfig().getName()
                : getString(R.string.ai_accounts_summary_none_active);
        binding.accountsSummaryBar.setText(getString(
                R.string.ai_accounts_status_summary, connectedCount, attentionCount, activeName));

        renderHeroProfile(activeItem, accounts);
    }

    private void renderHeroProfile(@Nullable AIProviderManager.ManagedAccountItem activeItem,
                                   @NonNull List<AIProviderManager.ManagedAccountItem> allAccounts) {
        if (activeItem == null) {
            binding.heroAvatarLetter.setText("A");
            binding.heroDisplayName.setText(R.string.ai_accounts_summary_none_active);
            binding.heroAccountEmail.setText("Tap Antigravity, Claude, Codex, Gemini or any provider below");
            binding.heroPlanPill.setText("Not Signed In");
            binding.heroStatusLine.setText("Ready for Direct Login");
            binding.heroQuotaLine.setText(R.string.ai_accounts_quota_none);
            binding.btnHeroSignOut.setEnabled(false);
            binding.btnHeroSwitch.setEnabled(!allAccounts.isEmpty());
            binding.btnHeroSwitch.setOnClickListener(v -> showSwitchAccountDialog(allAccounts));
            return;
        }

        AiProviderConfig cfg = activeItem.getConfig();
        AccountSession session = activeItem.getSession();
        String display = !session.getAccountDisplayName().isEmpty()
                ? session.getAccountDisplayName() : cfg.getName();
        String emailOrId = !session.getAccountIdentifier().isEmpty()
                ? session.getAccountIdentifier()
                : (!cfg.getAccountLabel().isEmpty() ? cfg.getAccountLabel() : cfg.getProviderType().getDisplayName());

        binding.heroAvatarLetter.setText(display.isEmpty() ? "A" : display.substring(0, 1).toUpperCase(Locale.ROOT));
        binding.heroDisplayName.setText(display);
        binding.heroAccountEmail.setText(emailOrId);

        String planText = !session.getPlanLabel().isEmpty()
                ? session.getPlanLabel()
                : (cfg.getProviderType().getShortTag() + " • " + cfg.getAuthMethod().getDisplayName());
        binding.heroPlanPill.setText(planText);

        String verSuffix = !session.getAgentVersion().isEmpty() ? (" · " + session.getAgentVersion()) : "";
        binding.heroStatusLine.setText("Status: " + session.getStatus().getLabel()
                + " · " + cfg.getModelId() + verSuffix);

        String usage = SessionUsageTracker.getInstance().formatCompactSummary(cfg.getId());
        if (!session.getQuotaSummary().isEmpty()) {
            binding.heroQuotaLine.setText(session.getQuotaSummary());
        } else if (!usage.isEmpty()) {
            binding.heroQuotaLine.setText("Session telemetry: " + usage);
        } else {
            binding.heroQuotaLine.setText(R.string.ai_accounts_quota_none);
        }

        binding.btnHeroSwitch.setEnabled(allAccounts.size() > 1);
        binding.btnHeroSwitch.setOnClickListener(v -> showSwitchAccountDialog(allAccounts));
        binding.btnHeroSignOut.setEnabled(true);
        binding.btnHeroSignOut.setOnClickListener(v -> confirmDisconnect(activeItem));
    }

    private void showSwitchAccountDialog(@NonNull List<AIProviderManager.ManagedAccountItem> accounts) {
        if (accounts.isEmpty()) return;
        String[] labels = new String[accounts.size()];
        int checked = -1;
        for (int i = 0; i < accounts.size(); i++) {
            AIProviderManager.ManagedAccountItem it = accounts.get(i);
            String id = !it.getSession().getAccountIdentifier().isEmpty()
                    ? it.getSession().getAccountIdentifier() : it.getConfig().getModelId();
            labels[i] = it.getConfig().getName() + " (" + id + ")";
            if (it.isActive()) checked = i;
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_accounts_switch_account)
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    AIProviderManager.ManagedAccountItem picked = accounts.get(which);
                    providerManager.setActiveProvider(picked.getConfig().getId());
                    SketchwareUtil.toast(getString(R.string.ai_providers_activated, picked.getConfig().getName()));
                    refreshList();
                    d.dismiss();
                })
                .setNegativeButton(R.string.common_word_cancel, null)
                .show();
    }

    private void openDirectLogin(@NonNull ProviderType type, @Nullable String presetHint) {
        if (!isAdded() || getChildFragmentManager().isStateSaved()) return;
        DirectLoginBottomSheet.newInstance(type, presetHint)
                .show(getChildFragmentManager(), "direct_login");
    }

    private void openEditor(@Nullable String providerId, @Nullable ProviderType presetType) {
        if (!isAdded() || getChildFragmentManager().isStateSaved()) return;
        ProviderEditorBottomSheet.newInstance(providerId, presetType)
                .show(getChildFragmentManager(), "provider_editor");
    }

    private void confirmDisconnect(@NonNull AIProviderManager.ManagedAccountItem item) {
        AiProviderConfig provider = item.getConfig();
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_accounts_disconnect_title)
                .setMessage(getString(R.string.ai_accounts_disconnect_msg, provider.getName()))
                .setNeutralButton(R.string.ai_accounts_disconnect_keep, (d, w) -> {
                    providerManager.disconnectAccount(provider.getId(), false);
                    testResults.remove(provider.getId());
                    SketchwareUtil.toast(getString(R.string.ai_accounts_disconnected));
                    refreshList();
                })
                .setNegativeButton(R.string.common_word_cancel, null)
                .setPositiveButton(R.string.ai_accounts_disconnect_delete, (d, w) -> {
                    providerManager.disconnectAccount(provider.getId(), true);
                    testResults.remove(provider.getId());
                    SketchwareUtil.toast(getString(R.string.ai_providers_deleted));
                    refreshList();
                })
                .show();
    }

    private void runConnectionDiagnostics(@NonNull AiProviderConfig provider) {
        SketchwareUtil.toast(getString(R.string.ai_providers_testing));
        executor.execute(() -> {
            ProviderConnectionTester.ConnectionResult result =
                    providerManager.testProviderConnection(provider);
            safeRunUi(() -> {
                testResults.put(provider.getId(), result);
                refreshList();
                showDiagnosticsDialog(provider, result);
            });
        });
    }

    private void showDiagnosticsDialog(@NonNull AiProviderConfig config,
                                       @NonNull ProviderConnectionTester.ConnectionResult result) {
        AccountSession session = providerManager.getAuthenticationManager().getSession(config.getId());
        StringBuilder details = new StringBuilder();
        details.append("Provider: ").append(config.getProviderType().getDisplayName()).append('\n');
        details.append("Auth Flow: ").append(config.getAuthMethod().getDisplayName()).append('\n');
        if (!session.getAccountIdentifier().isEmpty()) {
            details.append("Account: ").append(session.getAccountIdentifier()).append('\n');
        }
        details.append("Endpoint: ").append(config.getBaseUrl()).append('\n');
        details.append("Status: ").append(result.isSuccess() ? "Healthy" : "Failed")
                .append(" (HTTP ").append(result.getHttpCode()).append(", ")
                .append(result.getLatencyMs()).append(" ms)\n");
        if (session.getTokenExpiresAtMs() > 0L) {
            details.append("Token Expires: ")
                    .append(DateFormat.getDateTimeInstance().format(new Date(session.getTokenExpiresAtMs())))
                    .append('\n');
        }
        details.append("\nDiagnostic Message:\n").append(result.getMessage()).append('\n');
        if (!result.getDiscoveredModels().isEmpty()) {
            details.append("\nDiscovered Models (").append(result.getDiscoveredModels().size()).append("):\n");
            int limit = Math.min(12, result.getDiscoveredModels().size());
            for (int i = 0; i < limit; i++) {
                details.append("• ").append(result.getDiscoveredModels().get(i)).append('\n');
            }
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_accounts_diagnostics)
                .setMessage(details.toString())
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void refreshAuthentication(@NonNull AiProviderConfig provider) {
        if (!provider.getAuthMethod().isOAuthBased()) {
            SketchwareUtil.toast(getString(R.string.ai_accounts_refresh_unsupported));
            openEditor(provider.getId(), null);
            return;
        }
        if (!providerManager.getCredentialStore().hasOAuthRefreshToken(provider.getId())) {
            SketchwareUtil.toast("Opening sign-in options to renew session...");
            openDirectLogin(provider.getProviderType(), null);
            return;
        }
        SketchwareUtil.toast("Refreshing OAuth 2.0 session...");
        executor.execute(() -> {
            AuthenticationManager.AuthFlowOutcome res = providerManager.refreshAuthentication(provider);
            safeRunUi(() -> {
                if (res.isSuccess()) {
                    SketchwareUtil.toast(getString(R.string.ai_accounts_refreshed));
                } else {
                    SketchwareUtil.toastError(res.getMessage());
                }
                refreshList();
            });
        });
    }

    private void showModelPicker(@NonNull AIProviderManager.ManagedAccountItem item) {
        AiProviderConfig cfg = item.getConfig();
        List<ProviderModelInfo> models = item.getAvailableModels();
        if (models.isEmpty()) {
            openEditor(cfg.getId(), null);
            return;
        }
        String[] labels = new String[models.size()];
        int checked = -1;
        for (int i = 0; i < models.size(); i++) {
            ProviderModelInfo m = models.get(i);
            String title = m.getDisplayName().equals(m.getId())
                    ? m.getId()
                    : (m.getDisplayName() + " (" + m.getId() + ")");
            labels[i] = title + "\n" + m.formatCapabilitySummary();
            if (m.getId().equals(cfg.getModelId())) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_providers_pick_model)
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    String pickedId = models.get(which).getId();
                    AiProviderConfig updated = cfg.toBuilder().modelId(pickedId).build();
                    providerManager.getRepository().saveProvider(updated, null, false, null);
                    SketchwareUtil.toast("Model set to " + pickedId);
                    refreshList();
                    d.dismiss();
                })
                .setNeutralButton(R.string.ai_providers_fetch_models, (d, w) -> {
                    SketchwareUtil.toast("Fetching live server models...");
                    executor.execute(() -> {
                        List<ProviderModelInfo> fetched = providerManager.fetchAndCacheModels(cfg);
                        safeRunUi(() -> {
                            if (fetched.isEmpty()) {
                                SketchwareUtil.toastError(getString(R.string.ai_providers_no_models_found));
                            } else {
                                SketchwareUtil.toast("Discovered " + fetched.size() + " model(s)");
                                refreshList();
                            }
                        });
                    });
                })
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .show();
    }

    private class ConnectedAccountAdapter extends RecyclerView.Adapter<ConnectedAccountAdapter.ViewHolder> {
        private final List<AIProviderManager.ManagedAccountItem> items = new ArrayList<>();

        void submit(List<AIProviderManager.ManagedAccountItem> list) {
            items.clear();
            items.addAll(list);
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
            AIProviderManager.ManagedAccountItem item = items.get(position);
            AiProviderConfig cfg = item.getConfig();
            AccountSession session = item.getSession();
            ProviderConnectionStatus status = session.getStatus();

            holder.binding.providerLogo.setImageResource(item.getMetadata().getIconResId());
            holder.binding.providerName.setText(cfg.getName());
            String identifier = !session.getAccountIdentifier().isEmpty()
                    ? session.getAccountIdentifier()
                    : (!cfg.getAccountLabel().isEmpty() ? cfg.getAccountLabel() : cfg.getProviderType().getDisplayName());
            holder.binding.providerAccountIdentifier.setText(identifier);

            int primaryColor = MaterialColors.getColor(holder.itemView, androidx.appcompat.R.attr.colorPrimary, Color.BLUE);
            int secondaryColor = MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorSecondary, Color.GREEN);
            int errorColor = MaterialColors.getColor(holder.itemView, androidx.appcompat.R.attr.colorError, Color.RED);
            int outlineColor = MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOutline, Color.GRAY);
            int neutralTextColor = MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.DKGRAY);

            int strokeColor;
            int badgeTextColor;
            switch (status) {
                case ACTIVE -> {
                    strokeColor = primaryColor;
                    badgeTextColor = primaryColor;
                }
                case CONNECTED -> {
                    strokeColor = secondaryColor;
                    badgeTextColor = secondaryColor;
                }
                case EXPIRED, ERROR, AUTH_REQUIRED -> {
                    strokeColor = errorColor;
                    badgeTextColor = errorColor;
                }
                default -> {
                    strokeColor = outlineColor;
                    badgeTextColor = neutralTextColor;
                }
            }
            holder.binding.cardRoot.setStrokeColor(strokeColor);
            holder.binding.providerStatusBadge.setTextColor(badgeTextColor);
            holder.binding.providerStatusBadge.setText(status.getLabel());

            holder.binding.providerPresetChip.setText(cfg.getProviderType().getShortTag());
            holder.binding.providerAuthChip.setText(cfg.getAuthMethod().getDisplayName());
            holder.binding.providerUrl.setText(cfg.getBaseUrl());

            String masked = item.getMaskedCredential();
            if (cfg.getAuthMethod() == ProviderAuthMethod.NONE) {
                holder.binding.providerSecretStatus.setText(R.string.ai_providers_auth_none_label);
                holder.binding.providerSecretStatus.setTextColor(neutralTextColor);
            } else if (!masked.isEmpty()) {
                String expiryNote = session.getTokenExpiresAtMs() > 0L
                        ? " • exp " + DateFormat.getTimeInstance(DateFormat.SHORT)
                                .format(new Date(session.getTokenExpiresAtMs()))
                        : "";
                holder.binding.providerSecretStatus.setText(
                        getString(R.string.ai_providers_key_saved, masked) + expiryNote);
                holder.binding.providerSecretStatus.setTextColor(
                        status == ProviderConnectionStatus.EXPIRED ? errorColor : secondaryColor);
            } else {
                holder.binding.providerSecretStatus.setText(R.string.ai_providers_key_missing);
                holder.binding.providerSecretStatus.setTextColor(errorColor);
            }

            String capText = "";
            for (ProviderModelInfo m : item.getAvailableModels()) {
                if (m.getId().equals(cfg.getModelId())) {
                    capText = m.formatCapabilitySummary();
                    break;
                }
            }
            String usageText = SessionUsageTracker.getInstance().formatCompactSummary(cfg.getId());
            StringBuilder capUsage = new StringBuilder();
            if (!capText.isEmpty()) capUsage.append(capText);
            if (!usageText.isEmpty()) {
                if (capUsage.length() > 0) capUsage.append(" • ");
                capUsage.append(usageText);
            }
            if (capUsage.length() > 0) {
                holder.binding.providerCapabilitiesUsage.setVisibility(View.VISIBLE);
                holder.binding.providerCapabilitiesUsage.setText(capUsage.toString());
            } else {
                holder.binding.providerCapabilitiesUsage.setVisibility(View.GONE);
            }

            ProviderConnectionTester.ConnectionResult result = testResults.get(cfg.getId());
            if (result != null) {
                holder.binding.providerTestStatus.setVisibility(View.VISIBLE);
                holder.binding.providerTestStatus.setText(
                        result.getMessage() + " (" + result.getLatencyMs() + " ms)");
                holder.binding.providerTestStatus.setTextColor(
                        result.isSuccess() ? secondaryColor : errorColor);
            } else if (!session.getStatusMessage().isEmpty()
                    && (status == ProviderConnectionStatus.ERROR || status == ProviderConnectionStatus.EXPIRED)) {
                holder.binding.providerTestStatus.setVisibility(View.VISIBLE);
                holder.binding.providerTestStatus.setText(session.getStatusMessage());
                holder.binding.providerTestStatus.setTextColor(errorColor);
            } else {
                holder.binding.providerTestStatus.setVisibility(View.GONE);
            }

            String modelText = cfg.getModelId().isEmpty() ? "-" : cfg.getModelId();
            holder.binding.btnSelectModel.setText(getString(R.string.ai_accounts_model_btn, modelText));
            holder.binding.btnSelectModel.setOnClickListener(v -> showModelPicker(item));

            holder.binding.btnSetActive.setEnabled(!item.isActive());
            holder.binding.btnSetActive.setText(
                    item.isActive() ? R.string.ai_providers_active_badge : R.string.ai_providers_set_active);
            holder.binding.btnSetActive.setOnClickListener(v -> {
                providerManager.setActiveProvider(cfg.getId());
                SketchwareUtil.toast(getString(R.string.ai_providers_activated, cfg.getName()));
                refreshList();
            });

            holder.binding.btnTest.setOnClickListener(v -> runConnectionDiagnostics(cfg));
            holder.binding.btnRefreshAuth.setVisibility(
                    cfg.getAuthMethod().isOAuthBased() ? View.VISIBLE : View.GONE);
            holder.binding.btnRefreshAuth.setOnClickListener(v -> refreshAuthentication(cfg));
            holder.binding.btnEdit.setOnClickListener(v -> openEditor(cfg.getId(), null));
            holder.binding.btnDisconnect.setOnClickListener(v -> confirmDisconnect(item));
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

    private class AvailableProviderAdapter extends RecyclerView.Adapter<AvailableProviderAdapter.ViewHolder> {
        private final List<ProviderMetadata> list = new ArrayList<>();

        void submit(List<ProviderMetadata> items) {
            list.clear();
            list.addAll(items);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemAvailableProviderBinding b = ItemAvailableProviderBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new ViewHolder(b);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            ProviderMetadata meta = list.get(position);
            holder.binding.availLogo.setImageResource(meta.getIconResId());
            holder.binding.availTitle.setText(meta.getTitle());
            holder.binding.availTagline.setText(meta.getTagline());
            holder.binding.availAuthMethods.setText(meta.getAuthSummary());
            holder.binding.availComplianceNote.setText(meta.getComplianceNote());
            holder.binding.btnConnectProvider.setOnClickListener(
                    v -> openDirectLogin(meta.getProviderType(), null));
        }

        @Override
        public int getItemCount() {
            return list.size();
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            final ItemAvailableProviderBinding binding;

            ViewHolder(ItemAvailableProviderBinding binding) {
                super(binding.getRoot());
                this.binding = binding;
            }
        }
    }
}
