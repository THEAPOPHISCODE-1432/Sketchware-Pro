package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

/**
 * Normalized response returned by executing a remote MCP tool via {@code tools/call}.
 */
public final class McpToolExecutionResult {

    private final boolean transportSuccess;
    private final boolean toolReportedError;
    private final String textOutput;
    private final String rawJson;
    private final long latencyMs;

    public McpToolExecutionResult(boolean transportSuccess,
                                  boolean toolReportedError,
                                  @NonNull String textOutput,
                                  @NonNull String rawJson,
                                  long latencyMs) {
        this.transportSuccess = transportSuccess;
        this.toolReportedError = toolReportedError;
        this.textOutput = textOutput;
        this.rawJson = rawJson;
        this.latencyMs = latencyMs;
    }

    public boolean isTransportSuccess() {
        return transportSuccess;
    }

    public boolean isToolReportedError() {
        return toolReportedError;
    }

    public boolean isOverallSuccess() {
        return transportSuccess && !toolReportedError;
    }

    @NonNull
    public String getTextOutput() {
        return textOutput;
    }

    @NonNull
    public String getRawJson() {
        return rawJson;
    }

    public long getLatencyMs() {
        return latencyMs;
    }
}
