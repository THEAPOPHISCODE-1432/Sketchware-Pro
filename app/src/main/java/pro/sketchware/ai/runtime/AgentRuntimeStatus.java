package pro.sketchware.ai.runtime;

import androidx.annotation.NonNull;

import java.util.Collections;
import java.util.List;

import pro.sketchware.ai.agents.AgentKind;

/**
 * Immutable live runtime inspection snapshot for a single coding agent.
 */
public final class AgentRuntimeStatus {

    public final AgentKind kind;
    public final RuntimeTargetMode targetMode;
    public final boolean installed;
    public final boolean authenticated;
    public final boolean running;
    public final String version;
    public final String summary;
    public final List<String> logs;

    public AgentRuntimeStatus(@NonNull AgentKind kind,
                              @NonNull RuntimeTargetMode targetMode,
                              boolean installed,
                              boolean authenticated,
                              boolean running,
                              @NonNull String version,
                              @NonNull String summary,
                              @NonNull List<String> logs) {
        this.kind = kind;
        this.targetMode = targetMode;
        this.installed = installed;
        this.authenticated = authenticated;
        this.running = running;
        this.version = version;
        this.summary = summary;
        this.logs = Collections.unmodifiableList(logs);
    }
}
