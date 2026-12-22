package pro.sketchware.ai.ui;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import pro.sketchware.R;
import pro.sketchware.ai.context.ProjectMemoryStore;
import pro.sketchware.ai.model.ChangePlan;
import pro.sketchware.ai.model.FileChangeProposal;
import pro.sketchware.ai.project.ChangePlanEngine;
import pro.sketchware.ai.project.ProjectBackupManager;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;
import pro.sketchware.databinding.DialogChangePlanReviewBinding;
import pro.sketchware.utility.SketchwareUtil;

/**
 * Shared diff-review and approval bottom sheet reused by App Builder, UI Designer, and Code Assistant.
 */
public class ChangePlanReviewBottomSheet extends BottomSheetDialogFragment {

    public interface Host {
        @Nullable
        ChangePlan getReviewChangePlan();

        void onReviewPlanUpdated(@NonNull ChangePlan updatedPlan);

        @NonNull
        ProjectWorkspace resolveOrPrepareWorkspace() throws Exception;

        boolean isAutoBackupEnabled();

        void onReviewPlanApplied(@NonNull ChangePlanEngine.ApplyResult result,
                                 @NonNull ProjectWorkspace workspace);
    }

    private DialogChangePlanReviewBinding binding;
    private ChangePlanAdapter adapter;
    private final ChangePlanEngine engine =
            new ChangePlanEngine(new ProjectContextScanner(), new ProjectBackupManager());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean applying = false;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = DialogChangePlanReviewBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Host host = resolveHost();
        if (host == null || host.getReviewChangePlan() == null) {
            dismissAllowingStateLoss();
            return;
        }

        adapter = new ChangePlanAdapter((proposalId, newState) -> {
            ChangePlan current = host.getReviewChangePlan();
            if (current == null || applying) return;
            ChangePlan updated = engine.setProposalApproval(current, proposalId, newState);
            host.onReviewPlanUpdated(updated);
            renderPlan(updated);
        });
        binding.sheetProposalsRecycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.sheetProposalsRecycler.setAdapter(adapter);

        binding.btnCloseSheet.setOnClickListener(v -> dismissAllowingStateLoss());
        binding.btnSheetApproveAll.setOnClickListener(v -> {
            ChangePlan current = host.getReviewChangePlan();
            if (current == null || applying) return;
            ChangePlan updated = engine.setAllApproval(current, FileChangeProposal.ApprovalState.APPROVED);
            host.onReviewPlanUpdated(updated);
            renderPlan(updated);
        });
        binding.btnSheetRejectAll.setOnClickListener(v -> {
            ChangePlan current = host.getReviewChangePlan();
            if (current == null || applying) return;
            ChangePlan updated = engine.setAllApproval(current, FileChangeProposal.ApprovalState.REJECTED);
            host.onReviewPlanUpdated(updated);
            renderPlan(updated);
        });
        binding.btnSheetApply.setOnClickListener(v -> confirmAndApply(host));

        renderPlan(host.getReviewChangePlan());
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    @Nullable
    private Host resolveHost() {
        if (getParentFragment() instanceof Host parentHost) {
            return parentHost;
        }
        if (getActivity() instanceof Host activityHost) {
            return activityHost;
        }
        return null;
    }

    private void renderPlan(@NonNull ChangePlan plan) {
        if (binding == null) return;
        binding.sheetPlanTitle.setText(plan.getTitle());
        if (!plan.getSummary().isEmpty()) {
            binding.sheetPlanSummary.setVisibility(View.VISIBLE);
            binding.sheetPlanSummary.setText(plan.getSummary());
        } else {
            binding.sheetPlanSummary.setVisibility(View.GONE);
        }
        int pending = plan.countByState(FileChangeProposal.ApprovalState.PENDING);
        int approved = plan.countByState(FileChangeProposal.ApprovalState.APPROVED);
        int rejected = plan.countByState(FileChangeProposal.ApprovalState.REJECTED);
        binding.sheetPlanCounts.setText(getString(
                R.string.ai_editor_plan_counts, pending, approved, rejected));

        boolean editable = !plan.isApplied() && !applying;
        binding.btnSheetApproveAll.setEnabled(editable);
        binding.btnSheetRejectAll.setEnabled(editable);
        binding.btnSheetApply.setEnabled(editable && approved > 0);
        binding.sheetApplyProgress.setVisibility(applying ? View.VISIBLE : View.GONE);
        adapter.submit(plan.getProposals(), plan.isApplied() || applying);
    }

    private void confirmAndApply(@NonNull Host host) {
        ChangePlan plan = host.getReviewChangePlan();
        if (plan == null || plan.isApplied() || applying) return;
        int approvedCount = plan.countByState(FileChangeProposal.ApprovalState.APPROVED);
        if (approvedCount <= 0) return;

        boolean autoBackup = host.isAutoBackupEnabled();
        String backupNote = autoBackup ? getString(R.string.ai_editor_confirm_apply_backup_note) : "";
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ai_editor_confirm_apply_title)
                .setMessage(getString(R.string.ai_editor_confirm_apply_msg, approvedCount, backupNote))
                .setNegativeButton(R.string.ai_chat_cancel, null)
                .setPositiveButton(R.string.ai_editor_apply_approved, (d, w) -> executeApply(host, plan, autoBackup))
                .show();
    }

    private void executeApply(@NonNull Host host, @NonNull ChangePlan plan, boolean autoBackup) {
        applying = true;
        renderPlan(plan);
        final Context appContext = requireContext().getApplicationContext();

        executor.execute(() -> {
            try {
                ProjectWorkspace workspace = host.resolveOrPrepareWorkspace();
                ProjectMemoryStore memoryStore = new ProjectMemoryStore(appContext);
                ChangePlan targetPlan = plan.toBuilder().projectId(workspace.getProjectId()).build();
                ChangePlanEngine.ApplyResult result =
                        engine.applyApprovedPlan(workspace, targetPlan, autoBackup, memoryStore);
                ProjectContextScanner scanner = new ProjectContextScanner();
                memoryStore.syncFromSnapshot(
                        scanner.scanWorkspace(workspace, new ProjectContextScanner.DefaultSketchwareMetadataAdapter()));

                mainHandler.post(() -> {
                    applying = false;
                    host.onReviewPlanUpdated(result.updatedPlan);
                    host.onReviewPlanApplied(result, workspace);
                    if (isAdded()) {
                        dismissAllowingStateLoss();
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    applying = false;
                    if (binding != null && isAdded()) {
                        renderPlan(plan);
                        SketchwareUtil.toastError(e.getMessage() != null ? e.getMessage() : "Apply failed");
                    }
                });
            }
        });
    }
}
