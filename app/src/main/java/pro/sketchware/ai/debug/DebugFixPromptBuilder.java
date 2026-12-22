package pro.sketchware.ai.debug;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import pro.sketchware.ai.model.DiagnosticReport;
import pro.sketchware.ai.model.ProjectContextSnapshot;
import pro.sketchware.ai.project.AiFileEditParser;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;

/**
 * Constructs focused debugging and auto-fix prompts carrying structured diagnostic findings,
 * raw error/stack excerpts, and only referenced non-secret project source files.
 */
public final class DebugFixPromptBuilder {

    private static final int MAX_LOG_CHARS = 8_000;
    private static final int MAX_FILES_INCLUDED = 4;
    private static final int MAX_FILE_CHARS = 10_000;

    private DebugFixPromptBuilder() {
    }

    @NonNull
    public static String buildPrompt(@NonNull DiagnosticReport report,
                                     @Nullable String rawLogText,
                                     @Nullable ProjectWorkspace workspace,
                                     @Nullable ProjectContextScanner scanner,
                                     @Nullable ProjectContextSnapshot snapshot,
                                     @Nullable String userTaskNote) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are debugging an Android project in Sketchware Pro.\n")
                .append("Analyze the exact compiler/runtime errors below, explain the root cause concisely, ")
                .append("and propose verified fixes.\n")
                .append(AiFileEditParser.buildEditPlanInstruction("files/java/")).append("\n\n");

        if (snapshot != null) {
            sb.append(snapshot.toPromptSummary()).append("\n\n");
        }

        if (report.hasFindings()) {
            sb.append("Automated Diagnostic Breakdown:\n")
                    .append(report.formatHumanSummary()).append("\n\n");
        }

        if (rawLogText != null && !rawLogText.trim().isEmpty()) {
            String trimmedLog = rawLogText.length() > MAX_LOG_CHARS
                    ? rawLogText.substring(rawLogText.length() - MAX_LOG_CHARS)
                    : rawLogText;
            sb.append("Raw Compiler Log / Runtime Stack Trace:\n```\n")
                    .append(trimmedLog)
                    .append("\n```\n\n");
        }

        if (workspace != null && scanner != null && !report.getReferencedFiles().isEmpty()) {
            int included = 0;
            for (String rel : report.getReferencedFiles()) {
                if (included >= MAX_FILES_INCLUDED) break;
                if (rel.startsWith("/") || "AndroidManifest.xml".equals(rel)) continue;
                try {
                    String src = scanner.readFile(workspace, rel);
                    if (src.length() > MAX_FILE_CHARS) {
                        src = src.substring(0, MAX_FILE_CHARS) + "\n// [truncated]";
                    }
                    sb.append("Referenced Project File (").append(rel).append("):\n```\n")
                            .append(src).append("\n```\n\n");
                    included++;
                } catch (Exception ignored) {
                }
            }
        }

        if (userTaskNote != null && !userTaskNote.trim().isEmpty()) {
            sb.append("Additional Developer Instructions:\n").append(userTaskNote.trim()).append('\n');
        }
        return sb.toString();
    }
}
