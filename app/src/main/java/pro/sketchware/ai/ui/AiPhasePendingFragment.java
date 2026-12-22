package pro.sketchware.ai.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import pro.sketchware.R;
import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSection;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.databinding.FragmentAiRoadmapSectionBinding;

/**
 * Honest status view for AI Studio sections scheduled in Phases 3–8 without fake controls.
 */
public class AiPhasePendingFragment extends Fragment {

    private static final String ARG_SECTION_KEY = "section_key";
    private FragmentAiRoadmapSectionBinding binding;

    public static AiPhasePendingFragment newInstance(@NonNull AiStudioSection section) {
        AiPhasePendingFragment fragment = new AiPhasePendingFragment();
        Bundle args = new Bundle();
        args.putString(ARG_SECTION_KEY, section.getKey());
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentAiRoadmapSectionBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        String key = getArguments() != null ? getArguments().getString(ARG_SECTION_KEY) : null;
        AiStudioSection section = AiStudioSection.fromKey(key);

        binding.sectionIcon.setImageResource(section.getIconRes());
        binding.sectionTitle.setText(section.getTitleRes());
        binding.sectionDescription.setText(section.getDescriptionRes());
        binding.phaseBadge.setText(getString(R.string.ai_studio_phase_badge, section.getTargetPhase()));

        updateProviderSummary();
        binding.btnGoProviders.setOnClickListener(v -> {
            if (getActivity() instanceof AiStudioActivity studio) {
                studio.navigateToSection(AiStudioSection.AI_PROVIDERS);
            }
        });
        binding.btnGoSettings.setOnClickListener(v -> {
            if (getActivity() instanceof AiStudioActivity studio) {
                studio.navigateToSection(AiStudioSection.SETTINGS);
            }
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        if (binding != null) {
            updateProviderSummary();
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    private void updateProviderSummary() {
        AiProviderRepository repository = new AiProviderRepository(requireContext());
        AiProviderConfig active = repository.getActiveProvider();
        if (active != null) {
            String model = active.getModelId().isEmpty() ? "-" : active.getModelId();
            binding.providerStatusText.setText(getString(
                    R.string.ai_studio_active_provider_status, active.getName(), model));
        } else {
            binding.providerStatusText.setText(R.string.ai_studio_no_provider_status);
        }
    }
}
