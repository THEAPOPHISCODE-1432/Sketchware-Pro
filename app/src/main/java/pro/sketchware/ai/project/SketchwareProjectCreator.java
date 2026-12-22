package pro.sketchware.ai.project;

import android.content.Context;
import android.os.Environment;

import androidx.annotation.NonNull;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.regex.Pattern;

import a.a.a.DeviceUtils;
import a.a.a.lC;
import a.a.a.oB;
import a.a.a.wq;
import mod.hey.studios.project.ProjectSettings;

/**
 * Allocates and initializes complete Sketchware Pro projects (metadata, DB prefs, project_config,
 * workspace resource trees, and isolated test workspaces) compatible with ProjectBuilder.
 */
public final class SketchwareProjectCreator {

    public interface Backend {
        @NonNull
        String allocateNextProjectId();

        @NonNull
        String allocateNextWorkspaceName();

        @NonNull
        ProjectWorkspace initializeProject(@NonNull String scId, @NonNull NewProjectSpec spec) throws IOException;
    }

    public static final class NewProjectSpec {
        public final String appName;
        public final String packageName;
        public final String workspaceName;
        public final int versionCode;
        public final String versionName;
        public final int minSdk;
        public final int targetSdk;
        public final boolean viewBindingEnabled;
        public final boolean bridgelessThemesEnabled;
        public final int colorPrimary;
        public final int colorPrimaryDark;
        public final int colorAccent;

        private NewProjectSpec(Builder b) {
            this.appName = b.appName;
            this.packageName = b.packageName;
            this.workspaceName = b.workspaceName;
            this.versionCode = b.versionCode;
            this.versionName = b.versionName;
            this.minSdk = b.minSdk;
            this.targetSdk = b.targetSdk;
            this.viewBindingEnabled = b.viewBindingEnabled;
            this.bridgelessThemesEnabled = b.bridgelessThemesEnabled;
            this.colorPrimary = b.colorPrimary;
            this.colorPrimaryDark = b.colorPrimaryDark;
            this.colorAccent = b.colorAccent;
        }

        public static final class Builder {
            private String appName = "My AI App";
            private String packageName = "com.example.aiapp";
            private String workspaceName = "";
            private int versionCode = 1;
            private String versionName = "1.0";
            private int minSdk = 26;
            private int targetSdk = 34;
            private boolean viewBindingEnabled = true;
            private boolean bridgelessThemesEnabled = true;
            private int colorPrimary = 0xFF3F51B5;
            private int colorPrimaryDark = 0xFF303F9F;
            private int colorAccent = 0xFF6750A4;

            public Builder appName(String appName) {
                this.appName = appName != null ? appName.trim() : "";
                return this;
            }

            public Builder packageName(String packageName) {
                this.packageName = packageName != null ? packageName.trim() : "";
                return this;
            }

            public Builder workspaceName(String workspaceName) {
                this.workspaceName = workspaceName != null ? workspaceName.trim() : "";
                return this;
            }

            public Builder versionCode(int versionCode) {
                this.versionCode = versionCode;
                return this;
            }

            public Builder versionName(String versionName) {
                this.versionName = versionName != null && !versionName.trim().isEmpty()
                        ? versionName.trim() : "1.0";
                return this;
            }

            public Builder minSdk(int minSdk) {
                this.minSdk = minSdk;
                return this;
            }

            public Builder targetSdk(int targetSdk) {
                this.targetSdk = targetSdk;
                return this;
            }

            public Builder viewBindingEnabled(boolean viewBindingEnabled) {
                this.viewBindingEnabled = viewBindingEnabled;
                return this;
            }

            public Builder bridgelessThemesEnabled(boolean bridgelessThemesEnabled) {
                this.bridgelessThemesEnabled = bridgelessThemesEnabled;
                return this;
            }

            public Builder colors(int colorPrimary, int colorPrimaryDark, int colorAccent) {
                this.colorPrimary = colorPrimary;
                this.colorPrimaryDark = colorPrimaryDark;
                this.colorAccent = colorAccent;
                return this;
            }

            public NewProjectSpec build() {
                return new NewProjectSpec(this);
            }
        }
    }

    public static final class DefaultSketchwareBackend implements Backend {
        private final Context appContext;

        public DefaultSketchwareBackend(@NonNull Context context) {
            this.appContext = context.getApplicationContext();
        }

        @Override
        @NonNull
        public String allocateNextProjectId() {
            return lC.b();
        }

        @Override
        @NonNull
        public String allocateNextWorkspaceName() {
            return lC.c();
        }

        @Override
        @NonNull
        public ProjectWorkspace initializeProject(@NonNull String scId, @NonNull NewProjectSpec spec)
                throws IOException {
            String wsName = spec.workspaceName.isEmpty() ? allocateNextWorkspaceName() : spec.workspaceName;
            HashMap<String, Object> data = new HashMap<>();
            data.put("sc_id", scId);
            data.put("my_sc_pkg_name", spec.packageName);
            data.put("my_ws_name", wsName);
            data.put("my_app_name", spec.appName);
            data.put("my_sc_reg_dt", new SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(new Date()));
            data.put("custom_icon", false);
            data.put("isIconAdaptive", false);
            data.put("sc_ver_code", String.valueOf(spec.versionCode));
            data.put("sc_ver_name", spec.versionName);
            data.put("sketchware_ver", DeviceUtils.d(appContext));
            data.put("color_accent", spec.colorAccent);
            data.put("color_primary", spec.colorPrimary);
            data.put("color_primary_dark", spec.colorPrimaryDark);
            data.put("color_control_highlight", 0x336750A4);
            data.put("color_control_normal", spec.colorPrimary);

            lC.a(scId, data);
            wq.a(appContext, scId);
            new oB().b(wq.b(scId));

            String[] resKinds = {"icons", "images", "sounds", "fonts"};
            for (String kind : resKinds) {
                File dir = new File(Environment.getExternalStorageDirectory(),
                        ".sketchware/resources/" + kind + "/" + scId);
                if (!dir.exists()) {
                    dir.mkdirs();
                }
            }

            ProjectSettings settings = new ProjectSettings(scId);
            settings.setValue(ProjectSettings.SETTING_NEW_XML_COMMAND, ProjectSettings.SETTING_GENERIC_VALUE_TRUE);
            settings.setValue(ProjectSettings.SETTING_ENABLE_VIEWBINDING,
                    spec.viewBindingEnabled
                            ? ProjectSettings.SETTING_GENERIC_VALUE_TRUE
                            : ProjectSettings.SETTING_GENERIC_VALUE_FALSE);
            settings.setValue(ProjectSettings.SETTING_ENABLE_BRIDGELESS_THEMES,
                    spec.bridgelessThemesEnabled
                            ? ProjectSettings.SETTING_GENERIC_VALUE_TRUE
                            : ProjectSettings.SETTING_GENERIC_VALUE_FALSE);
            settings.setValue(ProjectSettings.SETTING_MINIMUM_SDK_VERSION, String.valueOf(spec.minSdk));
            settings.setValue(ProjectSettings.SETTING_TARGET_SDK_VERSION, String.valueOf(spec.targetSdk));

            ProjectWorkspace workspace = ProjectWorkspace.forSketchwareProject(scId);
            seedBaseDirectoriesAndResources(workspace.getDataDir(), spec);
            return workspace;
        }
    }

    private static final Pattern PACKAGE_REGEX =
            Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$");

    private final Backend backend;

    public SketchwareProjectCreator(@NonNull Context context) {
        this(new DefaultSketchwareBackend(context));
    }

    public SketchwareProjectCreator(@NonNull Backend backend) {
        this.backend = backend;
    }

    @NonNull
    public ProjectWorkspace createNewProject(@NonNull NewProjectSpec spec) throws IOException {
        validateSpec(spec);
        String scId = backend.allocateNextProjectId();
        return backend.initializeProject(scId, spec);
    }

    public static void validateSpec(@NonNull NewProjectSpec spec) {
        if (spec.appName.trim().isEmpty()) {
            throw new IllegalArgumentException("App name is required");
        }
        if (!PACKAGE_REGEX.matcher(spec.packageName).matches()) {
            throw new IllegalArgumentException(
                    "Invalid package name (expected e.g. com.example.myapp): " + spec.packageName);
        }
        if (spec.versionCode < 1) {
            throw new IllegalArgumentException("Version code must be >= 1");
        }
        if (spec.minSdk < 21 || spec.minSdk > 37) {
            throw new IllegalArgumentException("minSdk must be between 21 and 37");
        }
        if (spec.targetSdk < spec.minSdk || spec.targetSdk > 37) {
            throw new IllegalArgumentException("targetSdk must be >= minSdk and <= 37");
        }
    }

    public static void seedBaseDirectoriesAndResources(@NonNull File dataDir, @NonNull NewProjectSpec spec)
            throws IOException {
        String[] subDirs = {
                "files/java",
                "files/resource/layout",
                "files/resource/values",
                "files/resource/drawable",
                "files/assets",
                "Injection/androidmanifest"
        };
        for (String sub : subDirs) {
            File dir = new File(dataDir, sub);
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IOException("Unable to create workspace folder: " + dir.getAbsolutePath());
            }
        }

        File stringsXml = new File(dataDir, "files/resource/values/strings.xml");
        if (!stringsXml.exists()) {
            String escapedName = spec.appName.replace("&", "&amp;")
                    .replace("<", "&lt;")
                    .replace(">", "&gt;");
            String xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
                    + "<resources>\n"
                    + "    <string name=\"app_name\">" + escapedName + "</string>\n"
                    + "</resources>\n";
            Files.writeString(stringsXml.toPath(), xml, StandardCharsets.UTF_8);
        }

        File colorsXml = new File(dataDir, "files/resource/values/colors.xml");
        if (!colorsXml.exists()) {
            String xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
                    + "<resources>\n"
                    + String.format(Locale.US, "    <color name=\"colorPrimary\">#%06X</color>\n",
                    0xFFFFFF & spec.colorPrimary)
                    + String.format(Locale.US, "    <color name=\"colorPrimaryDark\">#%06X</color>\n",
                    0xFFFFFF & spec.colorPrimaryDark)
                    + String.format(Locale.US, "    <color name=\"colorAccent\">#%06X</color>\n",
                    0xFFFFFF & spec.colorAccent)
                    + "</resources>\n";
            Files.writeString(colorsXml.toPath(), xml, StandardCharsets.UTF_8);
        }
    }
}
