package pro.sketchware.ai.project;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.besome.sketch.beans.ProjectFileBean;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import a.a.a.MapUtils;
import a.a.a.hC;
import a.a.a.jC;
import a.a.a.lC;
import mod.hey.studios.project.ProjectSettings;
import mod.jbk.diagnostic.CompileErrorSaver;
import pro.sketchware.ai.context.JavaXmlSymbolInspector;
import pro.sketchware.ai.model.CodeSearchMatch;
import pro.sketchware.ai.model.ProjectContextSnapshot;
import pro.sketchware.ai.model.ProjectFileCategory;
import pro.sketchware.ai.model.ProjectFileEntry;
import pro.sketchware.ai.model.ProjectSymbolInfo;
import pro.sketchware.ai.security.ProjectPathValidator;

/**
 * Inspects a Sketchware Pro project workspace (or isolated test workspace) safely:
 * lists editable source/resource files, reads non-secret content, searches source code,
 * and extracts structural Java/XML symbols.
 */
public final class ProjectContextScanner {

    public interface MetadataAdapter {
        @Nullable
        MetadataInfo readMetadata(@NonNull String projectId);
    }

    public static final class MetadataInfo {
        public final String appName;
        public final String workspaceName;
        public final String packageName;
        public final String versionName;
        public final String versionCode;
        public final String minSdk;
        public final String targetSdk;
        public final boolean viewBindingEnabled;
        public final boolean bridgelessThemesEnabled;
        public final List<String> activities;
        public final List<String> layouts;
        public final boolean hasCompileError;

        public MetadataInfo(String appName,
                            String workspaceName,
                            String packageName,
                            String versionName,
                            String versionCode,
                            String minSdk,
                            String targetSdk,
                            boolean viewBindingEnabled,
                            boolean bridgelessThemesEnabled,
                            List<String> activities,
                            List<String> layouts,
                            boolean hasCompileError) {
            this.appName = appName != null ? appName : "";
            this.workspaceName = workspaceName != null ? workspaceName : "";
            this.packageName = packageName != null ? packageName : "";
            this.versionName = versionName != null ? versionName : "";
            this.versionCode = versionCode != null ? versionCode : "";
            this.minSdk = minSdk != null ? minSdk : "21";
            this.targetSdk = targetSdk != null ? targetSdk : "28";
            this.viewBindingEnabled = viewBindingEnabled;
            this.bridgelessThemesEnabled = bridgelessThemesEnabled;
            this.activities = activities != null ? new ArrayList<>(activities) : Collections.emptyList();
            this.layouts = layouts != null ? new ArrayList<>(layouts) : Collections.emptyList();
            this.hasCompileError = hasCompileError;
        }
    }

    public static final class DefaultSketchwareMetadataAdapter implements MetadataAdapter {
        @Override
        @Nullable
        public MetadataInfo readMetadata(@NonNull String projectId) {
            HashMap<String, Object> metadata = lC.b(projectId);
            if (metadata == null) {
                return null;
            }
            String wsName = MapUtils.c(metadata, "my_ws_name");
            String appName = MapUtils.c(metadata, "my_app_name");
            String pkgName = MapUtils.c(metadata, "my_sc_pkg_name");
            String verName = MapUtils.c(metadata, "sc_ver_name");
            String verCode = MapUtils.c(metadata, "sc_ver_code");

            ProjectSettings settings = new ProjectSettings(projectId);
            String minSdk = settings.getValue(ProjectSettings.SETTING_MINIMUM_SDK_VERSION, "21");
            String targetSdk = settings.getValue(ProjectSettings.SETTING_TARGET_SDK_VERSION, "28");
            boolean viewBinding = ProjectSettings.SETTING_GENERIC_VALUE_TRUE.equals(
                    settings.getValue(ProjectSettings.SETTING_ENABLE_VIEWBINDING,
                            ProjectSettings.SETTING_GENERIC_VALUE_FALSE));
            boolean bridgeless = ProjectSettings.SETTING_GENERIC_VALUE_TRUE.equals(
                    settings.getValue(ProjectSettings.SETTING_ENABLE_BRIDGELESS_THEMES,
                            ProjectSettings.SETTING_GENERIC_VALUE_FALSE));

            Set<String> activities = new LinkedHashSet<>();
            Set<String> layouts = new LinkedHashSet<>();
            try {
                hC fileManager = jC.b(projectId, false);
                if (fileManager != null) {
                    for (ProjectFileBean bean : fileManager.b()) {
                        activities.add(bean.getActivityName());
                        layouts.add(bean.getXmlName());
                    }
                    for (ProjectFileBean custom : fileManager.c()) {
                        layouts.add(custom.fileName + ".xml");
                    }
                }
            } catch (Throwable ignored) {
            }

            boolean hasCompileError = false;
            try {
                hasCompileError = new CompileErrorSaver(projectId).logFileExists();
            } catch (Throwable ignored) {
            }

            return new MetadataInfo(
                    appName, wsName, pkgName, verName, verCode,
                    minSdk, targetSdk, viewBinding, bridgeless,
                    new ArrayList<>(activities), new ArrayList<>(layouts),
                    hasCompileError
            );
        }
    }

    private static final Type STRING_LIST_TYPE = new TypeToken<List<String>>() {
    }.getType();
    private static final Type STRING_MAP_TYPE = new TypeToken<Map<String, String>>() {
    }.getType();

    private final Gson gson = new Gson();

    @NonNull
    public ProjectContextSnapshot scanWorkspace(@NonNull ProjectWorkspace workspace,
                                                @Nullable MetadataAdapter metadataAdapter) {
        MetadataInfo meta = metadataAdapter != null ? metadataAdapter.readMetadata(workspace.getProjectId()) : null;

        List<ProjectFileEntry> entries = new ArrayList<>();
        List<String> excludedSensitive = new ArrayList<>();
        File dataDir = workspace.getDataDir();
        if (dataDir.isDirectory()) {
            collectEntries(dataDir, dataDir, workspace.getBackupDir(), entries, excludedSensitive);
        }
        entries.sort(Comparator.comparing(ProjectFileEntry::getRelativePath));
        Collections.sort(excludedSensitive);

        Map<String, String> projectConfig = readStringMapFile(dataDir, "project_config");
        List<String> permissions = readStringListFile(dataDir, "permission");
        List<String> imports = readStringListFile(dataDir, "import");
        List<String> manifestJava = readStringListFile(dataDir, "java");
        List<String> libraries = readLocalLibraries(dataDir);

        Set<String> activities = new LinkedHashSet<>();
        Set<String> layouts = new LinkedHashSet<>();
        if (meta != null) {
            activities.addAll(meta.activities);
            layouts.addAll(meta.layouts);
        }
        for (String extraAct : manifestJava) {
            if (!extraAct.trim().isEmpty()) {
                activities.add(extraAct.trim());
            }
        }
        for (ProjectFileEntry entry : entries) {
            if (entry.getCategory() == ProjectFileCategory.JAVA) {
                String name = entry.getFileName();
                int dot = name.lastIndexOf('.');
                activities.add(dot > 0 ? name.substring(0, dot) : name);
            } else if (entry.getCategory() == ProjectFileCategory.LAYOUT_XML) {
                layouts.add(entry.getFileName());
            }
        }

        String minSdk = meta != null ? meta.minSdk : projectConfig.getOrDefault("min_sdk", "21");
        String targetSdk = meta != null ? meta.targetSdk : projectConfig.getOrDefault("target_sdk", "28");
        boolean viewBinding = meta != null
                ? meta.viewBindingEnabled
                : "true".equalsIgnoreCase(projectConfig.get("enable_viewbinding"));
        boolean bridgeless = meta != null
                ? meta.bridgelessThemesEnabled
                : "true".equalsIgnoreCase(projectConfig.get("enable_bridgeless_themes"));

        return new ProjectContextSnapshot.Builder()
                .projectId(workspace.getProjectId())
                .appName(meta != null ? meta.appName : projectConfig.getOrDefault("app_name", ""))
                .workspaceName(meta != null ? meta.workspaceName : "")
                .packageName(meta != null ? meta.packageName : projectConfig.getOrDefault("package_name", ""))
                .versionName(meta != null ? meta.versionName : "")
                .versionCode(meta != null ? meta.versionCode : "")
                .minSdk(minSdk)
                .targetSdk(targetSdk)
                .viewBindingEnabled(viewBinding)
                .bridgelessThemesEnabled(bridgeless)
                .activities(new ArrayList<>(activities))
                .layouts(new ArrayList<>(layouts))
                .libraries(libraries)
                .permissions(permissions)
                .imports(imports)
                .files(entries)
                .excludedSensitivePaths(excludedSensitive)
                .hasCompileError(meta != null && meta.hasCompileError)
                .build();
    }

    @NonNull
    public String readFile(@NonNull ProjectWorkspace workspace, @NonNull String rawRelativePath)
            throws IOException {
        String normalized = ProjectPathValidator.normalizeRelativePath(rawRelativePath);
        if (ProjectPathValidator.isSensitivePath(normalized)) {
            throw new SecurityException("Reading sensitive credential/secret file is blocked: " + normalized);
        }
        if (ProjectPathValidator.isProtectedInternalFile(normalized)) {
            throw new SecurityException("Reading protected internal binary file is blocked: " + normalized);
        }
        File target = ProjectPathValidator.resolveSafeFile(workspace.getDataDir(), normalized);
        if (!target.isFile()) {
            throw new IOException("Project file not found: " + normalized);
        }
        if (target.length() > ProjectPathValidator.MAX_TEXT_FILE_BYTES) {
            throw new IOException("File exceeds 512 KB text limit: " + normalized);
        }
        byte[] bytes = Files.readAllBytes(target.toPath());
        return ProjectPathValidator.decodeUtf8Safely(bytes, normalized);
    }

    @NonNull
    public List<CodeSearchMatch> searchSourceCode(@NonNull ProjectWorkspace workspace,
                                                  @NonNull String query,
                                                  boolean caseSensitive,
                                                  int maxResults) {
        String cleanQuery = query.trim();
        if (cleanQuery.isEmpty() || maxResults <= 0) {
            return Collections.emptyList();
        }
        ProjectContextSnapshot snapshot = scanWorkspace(workspace, null);
        String needle = caseSensitive ? cleanQuery : cleanQuery.toLowerCase(Locale.ROOT);
        List<CodeSearchMatch> matches = new ArrayList<>();

        for (ProjectFileEntry entry : snapshot.getFiles()) {
            if (!entry.isReadable()) {
                continue;
            }
            String content;
            try {
                content = readFile(workspace, entry.getRelativePath());
            } catch (Exception e) {
                continue;
            }
            String[] lines = content.replace("\r\n", "\n").split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i];
                String hay = caseSensitive ? line : line.toLowerCase(Locale.ROOT);
                if (hay.contains(needle)) {
                    String preview = line.trim();
                    if (preview.length() > 220) {
                        preview = preview.substring(0, 220) + "...";
                    }
                    matches.add(new CodeSearchMatch(entry.getRelativePath(), i + 1, preview));
                    if (matches.size() >= maxResults) {
                        return matches;
                    }
                }
            }
        }
        return matches;
    }

    @NonNull
    public List<ProjectSymbolInfo> extractSymbols(@NonNull ProjectWorkspace workspace,
                                                  @Nullable ProjectFileCategory categoryFilter) {
        ProjectContextSnapshot snapshot = scanWorkspace(workspace, null);
        List<ProjectSymbolInfo> symbols = new ArrayList<>();
        for (ProjectFileEntry entry : snapshot.getFiles()) {
            if (!entry.isReadable()) {
                continue;
            }
            if (categoryFilter != null && entry.getCategory() != categoryFilter) {
                continue;
            }
            String lower = entry.getRelativePath().toLowerCase(Locale.ROOT);
            if (!lower.endsWith(".java") && !lower.endsWith(".kt") && !lower.endsWith(".xml")) {
                continue;
            }
            try {
                String content = readFile(workspace, entry.getRelativePath());
                symbols.add(JavaXmlSymbolInspector.inspectFile(entry.getRelativePath(), content));
            } catch (Exception ignored) {
            }
        }
        return symbols;
    }

    private void collectEntries(File rootDataDir,
                                File currentDir,
                                File skipBackupDir,
                                List<ProjectFileEntry> outEntries,
                                List<String> outExcludedSensitive) {
        File[] children = currentDir.listFiles();
        if (children == null) {
            return;
        }
        String skipCanonical;
        try {
            skipCanonical = skipBackupDir.getCanonicalPath();
        } catch (IOException e) {
            skipCanonical = skipBackupDir.getAbsolutePath();
        }

        for (File child : children) {
            String name = child.getName();
            if (".nomedia".equals(name)) {
                continue;
            }
            try {
                if (child.getCanonicalPath().equals(skipCanonical)) {
                    continue;
                }
            } catch (IOException ignored) {
            }

            if (child.isDirectory()) {
                collectEntries(rootDataDir, child, skipBackupDir, outEntries, outExcludedSensitive);
            } else if (child.isFile()) {
                String rel = rootDataDir.toURI().relativize(child.toURI()).getPath();
                if (ProjectPathValidator.isSensitivePath(rel)) {
                    outExcludedSensitive.add(rel);
                    continue;
                }
                if (ProjectPathValidator.isProtectedInternalFile(rel)) {
                    continue;
                }
                boolean readable = ProjectPathValidator.isReadableTextPath(rel)
                        && child.length() <= ProjectPathValidator.MAX_TEXT_FILE_BYTES;
                boolean editable = ProjectPathValidator.isEditablePath(rel)
                        && child.length() <= ProjectPathValidator.MAX_TEXT_FILE_BYTES;
                outEntries.add(new ProjectFileEntry(
                        rel,
                        ProjectFileCategory.fromRelativePath(rel),
                        child.length(),
                        child.lastModified(),
                        readable,
                        editable,
                        false
                ));
            }
        }
    }

    private Map<String, String> readStringMapFile(File dataDir, String fileName) {
        File target = new File(dataDir, fileName);
        if (!target.isFile()) {
            return Collections.emptyMap();
        }
        try {
            String raw = Files.readString(target.toPath(), StandardCharsets.UTF_8).trim();
            if (raw.isEmpty()) return Collections.emptyMap();
            Map<String, String> map = gson.fromJson(raw, STRING_MAP_TYPE);
            return map != null ? map : Collections.emptyMap();
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    private List<String> readStringListFile(File dataDir, String fileName) {
        File target = new File(dataDir, fileName);
        if (!target.isFile()) {
            return Collections.emptyList();
        }
        try {
            String raw = Files.readString(target.toPath(), StandardCharsets.UTF_8).trim();
            if (raw.isEmpty()) return Collections.emptyList();
            List<String> list = gson.fromJson(raw, STRING_LIST_TYPE);
            return list != null ? list : Collections.emptyList();
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private List<String> readLocalLibraries(File dataDir) {
        File target = new File(dataDir, "local_library");
        if (!target.isFile()) {
            return Collections.emptyList();
        }
        try {
            String raw = Files.readString(target.toPath(), StandardCharsets.UTF_8).trim();
            if (raw.isEmpty()) return Collections.emptyList();
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonArray()) return Collections.emptyList();
            JsonArray arr = parsed.getAsJsonArray();
            List<String> libs = new ArrayList<>();
            for (JsonElement el : arr) {
                if (el.isJsonObject()) {
                    JsonObject obj = el.getAsJsonObject();
                    if (obj.has("name") && obj.get("name").isJsonPrimitive()) {
                        String name = obj.get("name").getAsString().trim();
                        if (!name.isEmpty()) {
                            libs.add(name);
                        }
                    }
                }
            }
            return libs;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }
}
