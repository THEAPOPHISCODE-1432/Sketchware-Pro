package pro.sketchware.ai.build;

import android.content.Context;

import androidx.annotation.NonNull;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

import pro.sketchware.ai.model.BuildRecord;

/**
 * Persists recent compilation history per Sketchware project ID.
 */
public final class BuildHistoryRepository {

    public static final int MAX_RECORDS_PER_PROJECT = 25;
    private static final Type LIST_TYPE = new TypeToken<List<BuildRecord>>() {
    }.getType();

    public interface HistoryStorage {
        String read(@NonNull String projectId);

        void write(@NonNull String projectId, @NonNull String content);

        void delete(@NonNull String projectId);
    }

    public static final class FileHistoryStorage implements HistoryStorage {
        private static final Pattern SAFE_KEY = Pattern.compile("^[A-Za-z0-9_\\-]+$");
        private final File baseDir;

        public FileHistoryStorage(@NonNull Context context) {
            this(new File(context.getApplicationContext().getFilesDir(), "ai_studio/build_history"));
        }

        public FileHistoryStorage(@NonNull File baseDir) {
            this.baseDir = baseDir;
        }

        @Override
        public String read(@NonNull String projectId) {
            File target = resolveFile(projectId);
            if (!target.isFile()) return null;
            try {
                return Files.readString(target.toPath(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                return null;
            }
        }

        @Override
        public void write(@NonNull String projectId, @NonNull String content) {
            File target = resolveFile(projectId);
            if (!baseDir.exists() && !baseDir.mkdirs()) {
                throw new IllegalStateException("Cannot create build history directory");
            }
            try {
                Files.writeString(target.toPath(), content, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException("Failed to persist build history", e);
            }
        }

        @Override
        public void delete(@NonNull String projectId) {
            File target = resolveFile(projectId);
            if (target.exists()) {
                target.delete();
            }
        }

        private File resolveFile(String key) {
            if (!SAFE_KEY.matcher(key).matches()) {
                throw new IllegalArgumentException("Invalid project id: " + key);
            }
            return new File(baseDir, key + ".json");
        }
    }

    private final HistoryStorage storage;
    private final Gson gson = new Gson();
    private final Object lock = new Object();

    public BuildHistoryRepository(@NonNull Context context) {
        this(new FileHistoryStorage(context));
    }

    public BuildHistoryRepository(@NonNull HistoryStorage storage) {
        this.storage = storage;
    }

    @NonNull
    public List<BuildRecord> listBuilds(@NonNull String projectId) {
        String key = projectId.trim();
        if (key.isEmpty()) return Collections.emptyList();
        synchronized (lock) {
            String raw = storage.read(key);
            if (raw == null || raw.trim().isEmpty()) {
                return Collections.emptyList();
            }
            try {
                List<BuildRecord> parsed = gson.fromJson(raw, LIST_TYPE);
                return parsed != null ? new ArrayList<>(parsed) : Collections.emptyList();
            } catch (RuntimeException e) {
                return Collections.emptyList();
            }
        }
    }

    public void appendBuild(@NonNull BuildRecord record) {
        String key = record.getProjectId().trim();
        synchronized (lock) {
            List<BuildRecord> list = new ArrayList<>(listBuilds(key));
            list.add(0, record);
            while (list.size() > MAX_RECORDS_PER_PROJECT) {
                list.remove(list.size() - 1);
            }
            storage.write(key, gson.toJson(list));
        }
    }

    public void clearHistory(@NonNull String projectId) {
        synchronized (lock) {
            storage.delete(projectId.trim());
        }
    }
}
