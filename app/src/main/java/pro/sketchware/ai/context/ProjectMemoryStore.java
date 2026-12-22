package pro.sketchware.ai.context;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import pro.sketchware.ai.model.ProjectContextSnapshot;
import pro.sketchware.ai.model.ProjectMemory;

/**
 * Stores per-project architecture, structure, custom instructions, and approved change logs.
 */
public final class ProjectMemoryStore {

    public static final int MAX_MODIFICATION_HISTORY = 30;

    public interface MemoryStorage {
        @Nullable
        String read(@NonNull String key);

        void write(@NonNull String key, @NonNull String content);

        void delete(@NonNull String key);
    }

    public static final class FileMemoryStorage implements MemoryStorage {
        private static final Pattern SAFE_KEY = Pattern.compile("^[A-Za-z0-9_\\-]+$");
        private final File baseDir;

        public FileMemoryStorage(@NonNull Context context) {
            this(new File(context.getApplicationContext().getFilesDir(), "ai_studio/project_memory"));
        }

        public FileMemoryStorage(@NonNull File baseDir) {
            this.baseDir = baseDir;
        }

        @Override
        @Nullable
        public String read(@NonNull String key) {
            File target = resolveFile(key);
            if (!target.isFile()) return null;
            try {
                return Files.readString(target.toPath(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                return null;
            }
        }

        @Override
        public void write(@NonNull String key, @NonNull String content) {
            File target = resolveFile(key);
            if (!baseDir.exists() && !baseDir.mkdirs()) {
                throw new IllegalStateException("Unable to create project memory directory");
            }
            try {
                Files.writeString(target.toPath(), content, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException("Failed to write project memory", e);
            }
        }

        @Override
        public void delete(@NonNull String key) {
            File target = resolveFile(key);
            if (target.exists()) {
                target.delete();
            }
        }

        private File resolveFile(String key) {
            if (!SAFE_KEY.matcher(key).matches()) {
                throw new IllegalArgumentException("Invalid project memory key: " + key);
            }
            return new File(baseDir, key + ".json");
        }
    }

    private final MemoryStorage storage;
    private final Gson gson = new Gson();
    private final Object lock = new Object();

    public ProjectMemoryStore(@NonNull Context context) {
        this(new FileMemoryStorage(context));
    }

    public ProjectMemoryStore(@NonNull MemoryStorage storage) {
        this.storage = storage;
    }

    @NonNull
    public ProjectMemory getMemory(@NonNull String projectId) {
        String cleanId = projectId.trim();
        synchronized (lock) {
            String raw = storage.read(cleanId);
            if (raw == null || raw.trim().isEmpty()) {
                return new ProjectMemory.Builder(cleanId).build();
            }
            try {
                ProjectMemory parsed = gson.fromJson(raw, ProjectMemory.class);
                return parsed != null ? parsed : new ProjectMemory.Builder(cleanId).build();
            } catch (RuntimeException e) {
                return new ProjectMemory.Builder(cleanId).build();
            }
        }
    }

    public ProjectMemory saveMemory(@NonNull ProjectMemory memory) {
        ProjectMemory updated = memory.toBuilder()
                .updatedAtMs(System.currentTimeMillis())
                .build();
        synchronized (lock) {
            storage.write(updated.getProjectId(), gson.toJson(updated));
            return updated;
        }
    }

    @NonNull
    public ProjectMemory syncFromSnapshot(@NonNull ProjectContextSnapshot snapshot) {
        synchronized (lock) {
            ProjectMemory existing = getMemory(snapshot.getProjectId());

            Set<String> activities = new LinkedHashSet<>(snapshot.getActivities());
            Set<String> layouts = new LinkedHashSet<>(snapshot.getLayouts());
            Set<String> components = new LinkedHashSet<>(snapshot.getPermissions());
            Set<String> deps = new LinkedHashSet<>(snapshot.getLibraries());

            String arch = existing.getArchitectureSummary();
            if (arch.isEmpty()) {
                String label = !snapshot.getAppName().isEmpty()
                        ? snapshot.getAppName()
                        : ("Project #" + snapshot.getProjectId());
                arch = label + " (" + snapshot.getPackageName() + ") · minSdk "
                        + snapshot.getMinSdk() + ", targetSdk " + snapshot.getTargetSdk()
                        + (snapshot.isViewBindingEnabled() ? ", ViewBinding" : "")
                        + " · " + activities.size() + " activities, "
                        + layouts.size() + " layouts";
            }

            ProjectMemory merged = existing.toBuilder()
                    .architectureSummary(arch)
                    .packageName(!snapshot.getPackageName().isEmpty()
                            ? snapshot.getPackageName() : existing.getPackageName())
                    .activities(new ArrayList<>(activities))
                    .layouts(new ArrayList<>(layouts))
                    .components(new ArrayList<>(components))
                    .dependencies(new ArrayList<>(deps))
                    .build();
            return saveMemory(merged);
        }
    }

    @NonNull
    public ProjectMemory updateCustomInstructions(@NonNull String projectId, @NonNull String instructions) {
        synchronized (lock) {
            ProjectMemory existing = getMemory(projectId);
            return saveMemory(existing.toBuilder().customInstructions(instructions).build());
        }
    }

    @NonNull
    public ProjectMemory updateArchitectureSummary(@NonNull String projectId, @NonNull String summary) {
        synchronized (lock) {
            ProjectMemory existing = getMemory(projectId);
            return saveMemory(existing.toBuilder().architectureSummary(summary).build());
        }
    }

    @NonNull
    public ProjectMemory recordApprovedModification(@NonNull String projectId,
                                                    @NonNull ProjectMemory.ApprovedModificationRecord record) {
        synchronized (lock) {
            ProjectMemory existing = getMemory(projectId);
            List<ProjectMemory.ApprovedModificationRecord> next =
                    new ArrayList<>(existing.getApprovedModifications());
            next.add(record);
            while (next.size() > MAX_MODIFICATION_HISTORY) {
                next.remove(0);
            }
            return saveMemory(existing.toBuilder().approvedModifications(next).build());
        }
    }

    public void clearMemory(@NonNull String projectId) {
        synchronized (lock) {
            storage.delete(projectId.trim());
        }
    }
}
