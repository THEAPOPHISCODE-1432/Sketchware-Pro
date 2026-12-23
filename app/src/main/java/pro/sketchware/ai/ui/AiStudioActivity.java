package pro.sketchware.ai.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.besome.sketch.lib.base.BaseAppCompatActivity;
import com.google.android.material.tabs.TabLayout;

import pro.sketchware.R;
import pro.sketchware.ai.model.AiGenerationMode;
import pro.sketchware.ai.model.AiStudioSection;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.providers.AIProviderManager;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.databinding.ActivityAiStudioBinding;
import pro.sketchware.utility.UI;

/**
 * Main Material 3 host activity for Sketchware Pro AI Studio.
 */
public class AiStudioActivity extends BaseAppCompatActivity {

    public static final String EXTRA_SC_ID = "sc_id";
    public static final String EXTRA_SECTION = "initial_section";
    public static final String EXTRA_INITIAL_MODE = "initial_mode";
    private static final String STATE_SECTION = "state_section";
    private static final String STATE_PROJECT_ID = "state_project_id";

    private ActivityAiStudioBinding binding;
    @Nullable
    private String projectId;
    @Nullable
    private AiGenerationMode pendingCodeMode;
    @Nullable
    private String pendingDebugLog;
    private AiStudioSection currentSection = AiStudioSection.AI_PROVIDERS;
    private boolean updatingTabs;

    public static Intent createIntent(@NonNull Context context,
                                      @Nullable String scId,
                                      @Nullable AiStudioSection section) {
        return createIntent(context, scId, section, null);
    }

    public static Intent createIntent(@NonNull Context context,
                                      @Nullable String scId,
                                      @Nullable AiStudioSection section,
                                      @Nullable AiGenerationMode initialMode) {
        Intent intent = new Intent(context, AiStudioActivity.class);
        if (scId != null && !scId.trim().isEmpty()) {
            intent.putExtra(EXTRA_SC_ID, scId.trim());
        }
        if (section != null) {
            intent.putExtra(EXTRA_SECTION, section.getKey());
        }
        if (initialMode != null) {
            intent.putExtra(EXTRA_INITIAL_MODE, initialMode.name());
        }
        return intent;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        AiStudioSettings initialSettings = new AiProviderRepository(this).getSettings();
        setTheme(initialSettings.isLightTheme()
                ? R.style.Theme_SketchwarePro_AiStudio_Light
                : R.style.Theme_SketchwarePro_AiStudio);
        super.onCreate(savedInstanceState);
        enableEdgeToEdgeNoContrast();
        binding = ActivityAiStudioBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        UI.addSystemWindowInsetToPadding(binding.aiToolbar, true, true, true, false);
        UI.addSystemWindowInsetToPadding(binding.aiTabs, true, false, true, false);
        UI.addSystemWindowInsetToPadding(binding.aiContentContainer, true, false, true, true, true);

        if (savedInstanceState != null) {
            projectId = savedInstanceState.getString(STATE_PROJECT_ID, getIntent().getStringExtra(EXTRA_SC_ID));
            currentSection = AiStudioSection.fromKey(savedInstanceState.getString(STATE_SECTION));
        } else {
            projectId = getIntent().getStringExtra(EXTRA_SC_ID);
            String extraSection = getIntent().getStringExtra(EXTRA_SECTION);
            boolean hasAnyAccount = !new AIProviderManager(this).listManagedAccounts().isEmpty();
            currentSection = extraSection != null
                    ? AiStudioSection.fromKey(extraSection)
                    : (hasAnyAccount ? AiStudioSection.AI_CHAT : AiStudioSection.AI_PROVIDERS);
            String extraMode = getIntent().getStringExtra(EXTRA_INITIAL_MODE);
            if (extraMode != null) {
                try {
                    pendingCodeMode = AiGenerationMode.valueOf(extraMode);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }

        binding.aiToolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        updateToolbarSubtitle();

        setupTabs();
        if (savedInstanceState == null
                || getSupportFragmentManager().findFragmentById(binding.aiContentContainer.getId()) == null) {
            selectSection(currentSection, false);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent == null) return;
        String extraScId = intent.getStringExtra(EXTRA_SC_ID);
        if (extraScId != null && !extraScId.trim().isEmpty()) {
            setActiveProjectId(extraScId);
        }
        String extraSection = intent.getStringExtra(EXTRA_SECTION);
        if (extraSection != null && binding != null) {
            selectSection(AiStudioSection.fromKey(extraSection), true);
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_SECTION, currentSection.getKey());
        if (projectId != null) {
            outState.putString(STATE_PROJECT_ID, projectId);
        }
    }

    public void setActiveProjectId(@Nullable String newProjectId) {
        this.projectId = newProjectId != null && !newProjectId.trim().isEmpty()
                ? newProjectId.trim() : null;
        updateToolbarSubtitle();
    }

    public void navigateToSection(@NonNull AiStudioSection section) {
        selectSection(section, true);
    }

    public void applyThemeAndRecreate(boolean lightTheme) {
        AiProviderRepository repo = new AiProviderRepository(this);
        AiStudioSettings updated = repo.getSettings().toBuilder()
                .themeMode(lightTheme ? AiStudioSettings.THEME_LIGHT_WHITE : AiStudioSettings.THEME_DARK_NEON)
                .build();
        repo.saveSettings(updated);
        recreate();
    }

    public void switchProjectAndNavigate(@NonNull String newProjectId,
                                         @NonNull AiStudioSection section) {
        this.projectId = newProjectId.trim();
        updateToolbarSubtitle();
        selectSection(section, true);
    }

    public void openDebuggerForProject(@NonNull String newProjectId,
                                       @Nullable String prefilledDebugLog) {
        this.projectId = newProjectId.trim();
        this.pendingCodeMode = AiGenerationMode.FIX_ERRORS;
        this.pendingDebugLog = prefilledDebugLog;
        updateToolbarSubtitle();
        selectSection(AiStudioSection.CODE_ASSISTANT, true);
    }

    private void updateToolbarSubtitle() {
        if (projectId != null && !projectId.trim().isEmpty()) {
            binding.aiToolbar.setSubtitle(getString(R.string.ai_studio_project_workspace, projectId));
        } else {
            binding.aiToolbar.setSubtitle(R.string.ai_studio_global_workspace);
        }
    }

    private void setupTabs() {
        updatingTabs = true;
        for (AiStudioSection section : AiStudioSection.visibleTabs()) {
            TabLayout.Tab tab = binding.aiTabs.newTab()
                    .setText(section.getTitleRes())
                    .setIcon(section.getIconRes())
                    .setTag(section);
            binding.aiTabs.addTab(tab, section == currentSection);
        }
        updatingTabs = false;

        binding.aiTabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                if (updatingTabs) return;
                Object tag = tab.getTag();
                if (tag instanceof AiStudioSection section) {
                    selectSection(section, false);
                }
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });
    }

    private void selectSection(@NonNull AiStudioSection section, boolean syncTab) {
        currentSection = section;
        if (syncTab) {
            updatingTabs = true;
            for (int i = 0; i < binding.aiTabs.getTabCount(); i++) {
                TabLayout.Tab tab = binding.aiTabs.getTabAt(i);
                if (tab != null && section.equals(tab.getTag()) && !tab.isSelected()) {
                    tab.select();
                    break;
                }
            }
            updatingTabs = false;
        }

        Fragment fragment = createFragmentForSection(section);
        getSupportFragmentManager()
                .beginTransaction()
                .replace(binding.aiContentContainer.getId(), fragment, section.getKey())
                .commit();
    }

    private Fragment createFragmentForSection(@NonNull AiStudioSection section) {
        return switch (section) {
            case AI_PROVIDERS -> new AiProvidersFragment();
            case AGENTS -> AiAgentsFragment.newInstance();
            case AI_CHAT -> AiChatFragment.newInstance(projectId);
            case APP_BUILDER -> AiAppBuilderFragment.newInstance(projectId);
            case UI_DESIGNER -> AiUiDesignerFragment.newInstance(projectId);
            case PROJECT_EDITOR -> AiProjectEditorFragment.newInstance(projectId);
            case CODE_ASSISTANT -> {
                AiGenerationMode mode = pendingCodeMode;
                String dbgLog = pendingDebugLog;
                pendingCodeMode = null;
                pendingDebugLog = null;
                yield AiCodeAssistantFragment.newInstance(projectId, mode, dbgLog);
            }
            case BUILD_MANAGER -> AiBuildManagerFragment.newInstance(projectId);
            case MCP_SERVERS -> new AiMcpServersFragment();
            case SETTINGS -> new AiSettingsFragment();
        };
    }
}
