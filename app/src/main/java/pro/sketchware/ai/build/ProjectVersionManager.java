package pro.sketchware.ai.build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.HashMap;

import a.a.a.MapUtils;
import a.a.a.lC;

/**
 * Reads and updates Sketchware project {@code sc_ver_code} and {@code sc_ver_name}.
 */
public final class ProjectVersionManager {

    public static final class VersionInfo {
        public final int versionCode;
        public final String versionName;

        public VersionInfo(int versionCode, @NonNull String versionName) {
            this.versionCode = versionCode;
            this.versionName = versionName;
        }
    }

    public interface MetadataBackend {
        @Nullable
        HashMap<String, Object> readProjectMetadata(@NonNull String scId);

        void writeProjectMetadata(@NonNull String scId, @NonNull HashMap<String, Object> metadata);
    }

    public static final class SketchwareMetadataBackend implements MetadataBackend {
        @Override
        @Nullable
        public HashMap<String, Object> readProjectMetadata(@NonNull String scId) {
            return lC.b(scId);
        }

        @Override
        public void writeProjectMetadata(@NonNull String scId, @NonNull HashMap<String, Object> metadata) {
            lC.a(scId, metadata);
        }
    }

    private final MetadataBackend backend;

    public ProjectVersionManager() {
        this(new SketchwareMetadataBackend());
    }

    public ProjectVersionManager(@NonNull MetadataBackend backend) {
        this.backend = backend;
    }

    @NonNull
    public VersionInfo readVersion(@NonNull String scId) {
        HashMap<String, Object> meta = backend.readProjectMetadata(scId.trim());
        if (meta == null) {
            return new VersionInfo(1, "1.0");
        }
        int code = 1;
        try {
            code = Integer.parseInt(MapUtils.c(meta, "sc_ver_code").trim());
            if (code < 1) code = 1;
        } catch (NumberFormatException ignored) {
        }
        String name = MapUtils.c(meta, "sc_ver_name").trim();
        if (name.isEmpty()) {
            name = "1.0";
        }
        return new VersionInfo(code, name);
    }

    @NonNull
    public VersionInfo updateVersion(@NonNull String scId, int newCode, @NonNull String newName) {
        if (newCode < 1) {
            throw new IllegalArgumentException("Version code must be >= 1");
        }
        String cleanName = newName.trim();
        if (cleanName.isEmpty()) {
            throw new IllegalArgumentException("Version name must not be empty");
        }
        String cleanId = scId.trim();
        HashMap<String, Object> meta = backend.readProjectMetadata(cleanId);
        if (meta == null) {
            throw new IllegalStateException("Project metadata not found for #" + cleanId);
        }
        HashMap<String, Object> updated = new HashMap<>(meta);
        updated.put("sc_ver_code", String.valueOf(newCode));
        updated.put("sc_ver_name", cleanName);
        backend.writeProjectMetadata(cleanId, updated);
        return new VersionInfo(newCode, cleanName);
    }
}
