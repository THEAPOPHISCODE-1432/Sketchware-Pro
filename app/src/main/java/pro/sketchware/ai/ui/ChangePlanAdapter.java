package pro.sketchware.ai.ui;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import pro.sketchware.R;
import pro.sketchware.ai.model.FileChangeProposal;
import pro.sketchware.databinding.ItemChangeProposalBinding;
import pro.sketchware.utility.ThemeUtils;

/**
 * Shared RecyclerView adapter rendering colorized unified diffs and per-file
 * Pending/Approve/Reject controls across Project Editor, App Builder, UI Designer, and Code Assistant.
 */
public final class ChangePlanAdapter extends RecyclerView.Adapter<ChangePlanAdapter.ViewHolder> {

    public interface OnApprovalChangeListener {
        void onApprovalChanged(@NonNull String proposalId,
                               @NonNull FileChangeProposal.ApprovalState newState);
    }

    private final List<FileChangeProposal> items = new ArrayList<>();
    private final OnApprovalChangeListener listener;
    private boolean lockedApplied = false;

    public ChangePlanAdapter(@NonNull OnApprovalChangeListener listener) {
        this.listener = listener;
    }

    public void submit(@NonNull List<FileChangeProposal> proposals, boolean applied) {
        this.items.clear();
        this.items.addAll(proposals);
        this.lockedApplied = applied;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemChangeProposalBinding b = ItemChangeProposalBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(b);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        FileChangeProposal p = items.get(position);
        holder.binding.proposalActionChip.setText(p.getAction().name());
        holder.binding.proposalStats.setText("+" + p.getAddedLines() + "  -" + p.getRemovedLines());
        holder.binding.proposalPath.setText(p.getDisplayPath());

        if (!p.getReason().isEmpty()) {
            holder.binding.proposalReason.setVisibility(View.VISIBLE);
            holder.binding.proposalReason.setText(p.getReason());
        } else {
            holder.binding.proposalReason.setVisibility(View.GONE);
        }

        holder.binding.proposalDiffText.setText(formatColoredDiff(holder.itemView, p.getUnifiedDiff()));

        holder.binding.proposalApprovalGroup.clearOnButtonCheckedListeners();
        int checkedBtn = switch (p.getApprovalState()) {
            case APPROVED -> holder.binding.btnProposalApprove.getId();
            case REJECTED -> holder.binding.btnProposalReject.getId();
            case PENDING -> holder.binding.btnProposalPending.getId();
        };
        holder.binding.proposalApprovalGroup.check(checkedBtn);

        boolean buttonsEnabled = !lockedApplied;
        holder.binding.btnProposalPending.setEnabled(buttonsEnabled);
        holder.binding.btnProposalApprove.setEnabled(buttonsEnabled);
        holder.binding.btnProposalReject.setEnabled(buttonsEnabled);

        holder.binding.proposalApprovalGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked || lockedApplied) return;
            FileChangeProposal.ApprovalState next;
            if (checkedId == holder.binding.btnProposalApprove.getId()) {
                next = FileChangeProposal.ApprovalState.APPROVED;
            } else if (checkedId == holder.binding.btnProposalReject.getId()) {
                next = FileChangeProposal.ApprovalState.REJECTED;
            } else {
                next = FileChangeProposal.ApprovalState.PENDING;
            }
            if (next != p.getApprovalState()) {
                listener.onApprovalChanged(p.getId(), next);
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    @NonNull
    public static CharSequence formatColoredDiff(@NonNull View view, @NonNull String diff) {
        SpannableStringBuilder ssb = new SpannableStringBuilder(diff);
        int addBg = ThemeUtils.getColor(view, R.attr.colorCoolGreenContainer);
        int addFg = ThemeUtils.getColor(view, R.attr.colorOnCoolGreenContainer);
        int delBg = ThemeUtils.getColor(view, R.attr.colorErrorContainer);
        int delFg = ThemeUtils.getColor(view, R.attr.colorOnErrorContainer);
        int metaFg = ThemeUtils.getColor(view, R.attr.colorPrimary);

        int idx = 0;
        int len = diff.length();
        while (idx < len) {
            int lineEnd = diff.indexOf('\n', idx);
            if (lineEnd < 0) lineEnd = len;
            if (idx < lineEnd) {
                String line = diff.substring(idx, lineEnd);
                if (line.startsWith("@@") || line.startsWith("--- ") || line.startsWith("+++ ")) {
                    ssb.setSpan(new ForegroundColorSpan(metaFg), idx, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if (line.startsWith("+")) {
                    ssb.setSpan(new BackgroundColorSpan(addBg), idx, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new ForegroundColorSpan(addFg), idx, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if (line.startsWith("-")) {
                    ssb.setSpan(new BackgroundColorSpan(delBg), idx, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ssb.setSpan(new ForegroundColorSpan(delFg), idx, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            idx = lineEnd + 1;
        }
        return ssb;
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final ItemChangeProposalBinding binding;

        ViewHolder(ItemChangeProposalBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
