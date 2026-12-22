package pro.sketchware.ai.project;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Generates compact unified line-by-line diffs with +/- line counts for review UIs.
 */
public final class UnifiedDiffBuilder {

    public static final class DiffResult {
        public final String unifiedDiff;
        public final int addedLines;
        public final int removedLines;

        public DiffResult(@NonNull String unifiedDiff, int addedLines, int removedLines) {
            this.unifiedDiff = unifiedDiff;
            this.addedLines = addedLines;
            this.removedLines = removedLines;
        }
    }

    private enum OpType {
        CONTEXT,
        REMOVE,
        ADD
    }

    private static final class EditOp {
        final OpType type;
        final int oldLine; // 1-based line number if CONTEXT or REMOVE
        final int newLine; // 1-based line number if CONTEXT or ADD
        final String text;

        EditOp(OpType type, int oldLine, int newLine, String text) {
            this.type = type;
            this.oldLine = oldLine;
            this.newLine = newLine;
            this.text = text;
        }
    }

    private static final int CONTEXT_LINES = 3;
    private static final int MAX_LCS_CELLS = 1_500_000;

    private UnifiedDiffBuilder() {
    }

    @NonNull
    public static DiffResult buildDiff(@NonNull String oldPath,
                                       @NonNull String newPath,
                                       @NonNull String oldText,
                                       @NonNull String newText) {
        if (oldText.equals(newText) && oldPath.equals(newPath)) {
            return new DiffResult("--- a/" + oldPath + "\n+++ b/" + newPath + "\n(No content changes)", 0, 0);
        }

        List<String> oldLines = splitLines(oldText);
        List<String> newLines = splitLines(newText);

        List<EditOp> ops = ((long) oldLines.size() * newLines.size() <= MAX_LCS_CELLS)
                ? computeLcsOps(oldLines, newLines)
                : computePrefixSuffixFallbackOps(oldLines, newLines);

        int added = 0;
        int removed = 0;
        for (EditOp op : ops) {
            if (op.type == OpType.ADD) added++;
            else if (op.type == OpType.REMOVE) removed++;
        }

        StringBuilder out = new StringBuilder();
        out.append("--- a/").append(oldPath).append('\n');
        out.append("+++ b/").append(newPath).append('\n');

        int idx = 0;
        while (idx < ops.size()) {
            if (ops.get(idx).type == OpType.CONTEXT) {
                idx++;
                continue;
            }
            int hunkStart = Math.max(0, idx - CONTEXT_LINES);
            int lastChange = idx;
            int probe = idx;
            while (probe < ops.size()) {
                if (ops.get(probe).type != OpType.CONTEXT) {
                    lastChange = probe;
                    probe++;
                } else {
                    int contextRun = probe - lastChange;
                    if (contextRun > CONTEXT_LINES * 2) {
                        break;
                    }
                    probe++;
                }
            }
            int hunkEnd = Math.min(ops.size() - 1, lastChange + CONTEXT_LINES);
            appendHunk(out, ops, hunkStart, hunkEnd);
            idx = hunkEnd + 1;
        }

        return new DiffResult(out.toString().trim(), added, removed);
    }

    private static void appendHunk(StringBuilder out, List<EditOp> ops, int start, int end) {
        int oldStart = Integer.MAX_VALUE;
        int newStart = Integer.MAX_VALUE;
        int oldCount = 0;
        int newCount = 0;

        for (int i = start; i <= end; i++) {
            EditOp op = ops.get(i);
            if (op.type == OpType.CONTEXT || op.type == OpType.REMOVE) {
                oldStart = Math.min(oldStart, op.oldLine);
                oldCount++;
            }
            if (op.type == OpType.CONTEXT || op.type == OpType.ADD) {
                newStart = Math.min(newStart, op.newLine);
                newCount++;
            }
        }
        if (oldStart == Integer.MAX_VALUE) oldStart = 0;
        if (newStart == Integer.MAX_VALUE) newStart = 0;

        out.append("@@ -").append(oldStart).append(',').append(oldCount)
                .append(" +").append(newStart).append(',').append(newCount).append(" @@\n");

        for (int i = start; i <= end; i++) {
            EditOp op = ops.get(i);
            char prefix = switch (op.type) {
                case CONTEXT -> ' ';
                case REMOVE -> '-';
                case ADD -> '+';
            };
            out.append(prefix).append(op.text).append('\n');
        }
    }

    private static List<EditOp> computeLcsOps(List<String> a, List<String> b) {
        int m = a.size();
        int n = b.size();
        int[][] dp = new int[m + 1][n + 1];
        for (int i = m - 1; i >= 0; i--) {
            for (int j = n - 1; j >= 0; j--) {
                if (a.get(i).equals(b.get(j))) {
                    dp[i][j] = dp[i + 1][j + 1] + 1;
                } else {
                    dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1]);
                }
            }
        }

        List<EditOp> ops = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < m && j < n) {
            if (a.get(i).equals(b.get(j))) {
                ops.add(new EditOp(OpType.CONTEXT, i + 1, j + 1, a.get(i)));
                i++;
                j++;
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                ops.add(new EditOp(OpType.REMOVE, i + 1, j + 1, a.get(i)));
                i++;
            } else {
                ops.add(new EditOp(OpType.ADD, i + 1, j + 1, b.get(j)));
                j++;
            }
        }
        while (i < m) {
            ops.add(new EditOp(OpType.REMOVE, i + 1, j + 1, a.get(i)));
            i++;
        }
        while (j < n) {
            ops.add(new EditOp(OpType.ADD, i + 1, j + 1, b.get(j)));
            j++;
        }
        return ops;
    }

    private static List<EditOp> computePrefixSuffixFallbackOps(List<String> a, List<String> b) {
        int prefix = 0;
        int minLen = Math.min(a.size(), b.size());
        while (prefix < minLen && a.get(prefix).equals(b.get(prefix))) {
            prefix++;
        }
        int suffix = 0;
        while (suffix < (minLen - prefix)
                && a.get(a.size() - 1 - suffix).equals(b.get(b.size() - 1 - suffix))) {
            suffix++;
        }
        List<EditOp> ops = new ArrayList<>();
        for (int i = 0; i < prefix; i++) {
            ops.add(new EditOp(OpType.CONTEXT, i + 1, i + 1, a.get(i)));
        }
        for (int i = prefix; i < a.size() - suffix; i++) {
            ops.add(new EditOp(OpType.REMOVE, i + 1, prefix + 1, a.get(i)));
        }
        for (int j = prefix; j < b.size() - suffix; j++) {
            ops.add(new EditOp(OpType.ADD, a.size() - suffix + 1, j + 1, b.get(j)));
        }
        for (int k = 0; k < suffix; k++) {
            int oi = a.size() - suffix + k;
            int ni = b.size() - suffix + k;
            ops.add(new EditOp(OpType.CONTEXT, oi + 1, ni + 1, a.get(oi)));
        }
        return ops;
    }

    private static List<String> splitLines(@NonNull String text) {
        if (text.isEmpty()) {
            return List.of();
        }
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] raw = normalized.split("\n", -1);
        List<String> list = new ArrayList<>(raw.length);
        for (int i = 0; i < raw.length; i++) {
            if (i == raw.length - 1 && raw[i].isEmpty()) {
                continue;
            }
            list.add(raw[i]);
        }
        return list;
    }
}
