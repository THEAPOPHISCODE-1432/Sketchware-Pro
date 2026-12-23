package pro.sketchware.ai.agents;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import pro.sketchware.ai.runtime.RuntimeTargetMode;

/**
 * Persisted configuration for an individual AI Agent card (enablement, runtime target, directory & approvals).
 */
public final class AgentConfigState {

    public static final String POLICY_ASK_BEFORE_CHANGES = "ASK_BEFORE_CHANGES";
    public static final String POLICY_READ_ONLY = "READ_ONLY";

    private final AgentKind kind;
    private final boolean enabled;
    private final RuntimeTargetMode runtimeTarget;
    private final String workingDirectory;
    private final String permissionPolicy;
    private final String linkedProviderId;
    private final long updatedAtMs;

    private AgentConfigState(Builder b) {
        this.kind = b.kind;
        this.enabled = b.enabled;
        this.runtimeTarget = b.runtimeTarget;
        this.workingDirectory = b.workingDirectory;
        this.permissionPolicy = b.permissionPolicy;
        this.linkedProviderId = b.linkedProviderId;
        this.updatedAtMs = b.updatedAtMs;
    }

    @NonNull
    public AgentKind getKind() {
        return kind != null ? kind : AgentKind.ANTIGRAVITY;
    }

    public boolean isEnabled() {
        return enabled;
    }

    @NonNull
    public RuntimeTargetMode getRuntimeTarget() {
        return runtimeTarget != null ? runtimeTarget : RuntimeTargetMode.ANDROID_NATIVE_API;
    }

    @NonNull
    public String getWorkingDirectory() {
        return workingDirectory != null ? workingDirectory : "";
    }

    @NonNull
    public String getPermissionPolicy() {
        return permissionPolicy != null && !permissionPolicy.isEmpty()
                ? permissionPolicy : POLICY_ASK_BEFORE_CHANGES;
    }

    @NonNull
    public String getLinkedProviderId() {
        return linkedProviderId != null ? linkedProviderId : "";
    }

    public long getUpdatedAtMs() {
        return updatedAtMs;
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static AgentConfigState defaultFor(@NonNull AgentKind kind) {
        RuntimeTargetMode defaultTarget = RuntimeTargetMode.ANDROID_NATIVE_API;
        boolean defaultEnabled = kind == AgentKind.ANTIGRAVITY || kind == AgentKind.CLAUDE_CODE || kind == AgentKind.CODEX;
        return new Builder(kind)
                .enabled(defaultEnabled)
                .runtimeTarget(defaultTarget)
                .permissionPolicy(POLICY_ASK_BEFORE_CHANGES)
                .build();
    }

    public static final class Builder {
        private final AgentKind kind;
        private boolean enabled = true;
        private RuntimeTargetMode runtimeTarget = RuntimeTargetMode.ANDROID_NATIVE_API;
        private String workingDirectory = "";
        private String permissionPolicy = POLICY_ASK_BEFORE_CHANGES;
        private String linkedProviderId = "";
        private long updatedAtMs = System.currentTimeMillis();

        public Builder(@NonNull AgentKind kind) {
            this.kind = kind;
        }

        private Builder(@NonNull AgentConfigState src) {
            this.kind = src.getKind();
            this.enabled = src.isEnabled();
            this.runtimeTarget = src.getRuntimeTarget();
            this.workingDirectory = src.getWorkingDirectory();
            this.permissionPolicy = src.getPermissionPolicy();
            this.linkedProviderId = src.getLinkedProviderId();
            this.updatedAtMs = src.getUpdatedAtMs();
        }

        public Builder enabled(boolean enabled) {
            this.enabled = enabled;
            return this;
        }

        public Builder runtimeTarget(@Nullable RuntimeTargetMode runtimeTarget) {
            this.runtimeTarget = runtimeTarget != null ? runtimeTarget : RuntimeTargetMode.ANDROID_NATIVE_API;
            return this;
        }

        public Builder workingDirectory(@Nullable String workingDirectory) {
            this.workingDirectory = workingDirectory != null ? workingDirectory.trim() : "";
            return this;
        }

        public Builder permissionPolicy(@Nullable String permissionPolicy) {
            this.permissionPolicy = permissionPolicy != null && !permissionPolicy.trim().isEmpty()
                    ? permissionPolicy.trim() : POLICY_ASK_BEFORE_CHANGES;
            return this;
        }

        public Builder linkedProviderId(@Nullable String linkedProviderId) {
            this.linkedProviderId = linkedProviderId != null ? linkedProviderId.trim() : "";
            return this;
        }

        public Builder updatedAtMs(long updatedAtMs) {
            this.updatedAtMs = updatedAtMs;
            return this;
        }

        public AgentConfigState build() {
            return new AgentConfigState(this);
        }
    }
}
