package pro.sketchware.ai.debug;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import pro.sketchware.ai.model.DiagnosticCategory;
import pro.sketchware.ai.model.DiagnosticFinding;
import pro.sketchware.ai.model.FileChangeProposal;
import pro.sketchware.ai.model.ProjectSymbolInfo;
import pro.sketchware.ai.project.AiFileEditParser;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;

/**
 * Resolves unresolved Java symbols against standard Android/AndroidX/Material/Java APIs
 * plus local project classes, generating safe import patches grouped per file.
 */
public final class ImportFixPlanner {

    private static final Map<String, String> STANDARD_IMPORTS = new HashMap<>();

    static {
        // Core Android framework
        put("Activity", "android.app.Activity");
        put("AlertDialog", "android.app.AlertDialog");
        put("NotificationChannel", "android.app.NotificationChannel");
        put("NotificationManager", "android.app.NotificationManager");
        put("PendingIntent", "android.app.PendingIntent");
        put("Service", "android.app.Service");
        put("Context", "android.content.Context");
        put("DialogInterface", "android.content.DialogInterface");
        put("Intent", "android.content.Intent");
        put("SharedPreferences", "android.content.SharedPreferences");
        put("ClipData", "android.content.ClipData");
        put("ClipboardManager", "android.content.ClipboardManager");
        put("PackageManager", "android.content.pm.PackageManager");
        put("Bitmap", "android.graphics.Bitmap");
        put("BitmapFactory", "android.graphics.BitmapFactory");
        put("Color", "android.graphics.Color");
        put("Uri", "android.net.Uri");
        put("Build", "android.os.Build");
        put("Bundle", "android.os.Bundle");
        put("Environment", "android.os.Environment");
        put("Handler", "android.os.Handler");
        put("Looper", "android.os.Looper");
        put("Log", "android.util.Log");
        put("LayoutInflater", "android.view.LayoutInflater");
        put("Menu", "android.view.Menu");
        put("MenuItem", "android.view.MenuItem");
        put("View", "android.view.View");
        put("ViewGroup", "android.view.ViewGroup");
        put("Window", "android.view.Window");
        put("Button", "android.widget.Button");
        put("CheckBox", "android.widget.CheckBox");
        put("EditText", "android.widget.EditText");
        put("ImageView", "android.widget.ImageView");
        put("LinearLayout", "android.widget.LinearLayout");
        put("ProgressBar", "android.widget.ProgressBar");
        put("ScrollView", "android.widget.ScrollView");
        put("Switch", "android.widget.Switch");
        put("TextView", "android.widget.TextView");
        put("Toast", "android.widget.Toast");
        put("Manifest", "android.Manifest");

        // AndroidX & Material Design 3
        put("NonNull", "androidx.annotation.NonNull");
        put("Nullable", "androidx.annotation.Nullable");
        put("AppCompatActivity", "androidx.appcompat.app.AppCompatActivity");
        put("Toolbar", "androidx.appcompat.widget.Toolbar");
        put("ActivityCompat", "androidx.core.app.ActivityCompat");
        put("NotificationCompat", "androidx.core.app.NotificationCompat");
        put("NotificationManagerCompat", "androidx.core.app.NotificationManagerCompat");
        put("ContextCompat", "androidx.core.content.ContextCompat");
        put("FileProvider", "androidx.core.content.FileProvider");
        put("DrawerLayout", "androidx.drawerlayout.widget.DrawerLayout");
        put("Fragment", "androidx.fragment.app.Fragment");
        put("FragmentTransaction", "androidx.fragment.app.FragmentTransaction");
        put("GridLayoutManager", "androidx.recyclerview.widget.GridLayoutManager");
        put("LinearLayoutManager", "androidx.recyclerview.widget.LinearLayoutManager");
        put("RecyclerView", "androidx.recyclerview.widget.RecyclerView");
        put("DividerItemDecoration", "androidx.recyclerview.widget.DividerItemDecoration");
        put("ViewPager2", "androidx.viewpager2.widget.ViewPager2");
        put("BottomNavigationView", "com.google.android.material.bottomnavigation.BottomNavigationView");
        put("MaterialButton", "com.google.android.material.button.MaterialButton");
        put("MaterialCardView", "com.google.android.material.card.MaterialCardView");
        put("Chip", "com.google.android.material.chip.Chip");
        put("MaterialAlertDialogBuilder", "com.google.android.material.dialog.MaterialAlertDialogBuilder");
        put("FloatingActionButton", "com.google.android.material.floatingactionbutton.FloatingActionButton");
        put("Snackbar", "com.google.android.material.snackbar.Snackbar");
        put("TabLayout", "com.google.android.material.tabs.TabLayout");
        put("TextInputEditText", "com.google.android.material.textfield.TextInputEditText");
        put("TextInputLayout", "com.google.android.material.textfield.TextInputLayout");
        put("MaterialToolbar", "com.google.android.material.appbar.MaterialToolbar");

        // Java collections & concurrency
        put("File", "java.io.File");
        put("IOException", "java.io.IOException");
        put("ArrayList", "java.util.ArrayList");
        put("Collections", "java.util.Collections");
        put("HashMap", "java.util.HashMap");
        put("List", "java.util.List");
        put("Map", "java.util.Map");
        put("Set", "java.util.Set");
        put("ExecutorService", "java.util.concurrent.ExecutorService");
        put("Executors", "java.util.concurrent.Executors");

        // Networking & JSON
        put("Gson", "com.google.gson.Gson");
        put("JsonObject", "com.google.gson.JsonObject");
        put("JsonParser", "com.google.gson.JsonParser");
        put("OkHttpClient", "okhttp3.OkHttpClient");
        put("Request", "okhttp3.Request");
        put("Response", "okhttp3.Response");
        put("Call", "okhttp3.Call");
        put("Callback", "okhttp3.Callback");
    }

    private static final Pattern PACKAGE_LINE_PATTERN =
            Pattern.compile("(?m)^(\\s*package\\s+[A-Za-z0-9_.]+\\s*;\\s*)");
    private static final Pattern IMPORT_LINE_PATTERN =
            Pattern.compile("(?m)^(\\s*import\\s+(?:static\\s+)?[A-Za-z0-9_.*]+\\s*;\\s*)$");

    private ImportFixPlanner() {
    }

    private static void put(String simpleName, String fqn) {
        STANDARD_IMPORTS.put(simpleName, fqn);
    }

    @NonNull
    public static Map<String, Set<String>> indexWorkspaceClasses(@NonNull ProjectContextScanner scanner,
                                                                 @NonNull ProjectWorkspace workspace) {
        Map<String, Set<String>> index = new HashMap<>();
        List<ProjectSymbolInfo> symbols = scanner.extractSymbols(workspace, null);
        for (ProjectSymbolInfo sym : symbols) {
            String rel = sym.getRelativePath();
            if (!rel.endsWith(".java") || sym.getPackageOrRootTag().isEmpty()) continue;
            for (String cls : sym.getClassNames()) {
                index.computeIfAbsent(cls, k -> new LinkedHashSet<>())
                        .add(sym.getPackageOrRootTag() + "." + cls);
            }
        }
        return index;
    }

    @Nullable
    public static String resolveCandidateImport(@NonNull String symbol,
                                                @NonNull Map<String, Set<String>> workspaceClassIndex) {
        String clean = symbol.trim();
        if (clean.isEmpty() || clean.contains(".")) {
            return null;
        }
        Set<String> projectMatches = workspaceClassIndex.get(clean);
        if (projectMatches != null && projectMatches.size() == 1) {
            return projectMatches.iterator().next();
        }
        return STANDARD_IMPORTS.get(clean);
    }

    @NonNull
    public static List<AiFileEditParser.AiEditSpec> buildImportFixSpecs(
            @NonNull List<DiagnosticFinding> findings,
            @NonNull ProjectContextScanner scanner,
            @Nullable ProjectWorkspace workspace,
            @NonNull Map<String, Set<String>> workspaceClassIndex) {
        if (workspace == null) {
            return Collections.emptyList();
        }
        Map<String, Set<String>> importsPerFile = new LinkedHashMap<>();
        for (DiagnosticFinding finding : findings) {
            if (finding.getCategory() != DiagnosticCategory.MISSING_IMPORT
                    || finding.getFilePath() == null
                    || !finding.getFilePath().endsWith(".java")) {
                continue;
            }
            String candidateFqn = resolveCandidateImport(finding.getSymbolOrResource(), workspaceClassIndex);
            if (candidateFqn == null) {
                continue;
            }
            importsPerFile.computeIfAbsent(finding.getFilePath(), k -> new LinkedHashSet<>())
                    .add(candidateFqn);
        }

        List<AiFileEditParser.AiEditSpec> specs = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : importsPerFile.entrySet()) {
            String relPath = entry.getKey();
            try {
                String original = scanner.readFile(workspace, relPath);
                String updated = original;
                List<String> added = new ArrayList<>();
                for (String fqn : entry.getValue()) {
                    String candidate = insertImportSafely(updated, fqn);
                    if (candidate != null && !candidate.equals(updated)) {
                        updated = candidate;
                        added.add(fqn);
                    }
                }
                if (!added.isEmpty() && !updated.equals(original)) {
                    specs.add(new AiFileEditParser.AiEditSpec(
                            FileChangeProposal.Action.MODIFY,
                            relPath,
                            "",
                            "Add missing import(s): " + String.join(", ", added),
                            updated
                    ));
                }
            } catch (Exception ignored) {
            }
        }
        return specs;
    }

    /**
     * Inserts {@code import <importFqn>;} into Java source if not already imported or in the same package.
     *
     * @return Updated Java source, or {@code null} if insertion is unnecessary.
     */
    @Nullable
    public static String insertImportSafely(@NonNull String javaSource, @NonNull String importFqn) {
        if (importFqn.isEmpty() || !importFqn.contains(".")) {
            return null;
        }
        String pkgName = importFqn.substring(0, importFqn.lastIndexOf('.'));
        if (javaSource.contains("import " + importFqn + ";")
                || javaSource.contains("import " + pkgName + ".*;")) {
            return null;
        }

        Matcher pkgMatcher = PACKAGE_LINE_PATTERN.matcher(javaSource);
        if (pkgMatcher.find()) {
            String decl = pkgMatcher.group(1);
            if (decl != null && decl.contains("package " + pkgName + ";")) {
                return null;
            }
        }

        String importStatement = "import " + importFqn + ";";
        Matcher importMatcher = IMPORT_LINE_PATTERN.matcher(javaSource);
        int lastImportEnd = -1;
        while (importMatcher.find()) {
            lastImportEnd = importMatcher.end();
        }
        if (lastImportEnd >= 0) {
            String before = javaSource.substring(0, lastImportEnd);
            String after = javaSource.substring(lastImportEnd);
            if (!before.endsWith("\n")) {
                importStatement = "\n" + importStatement;
            }
            if (!after.startsWith("\n")) {
                importStatement = importStatement + "\n";
            }
            return before + importStatement + after;
        }

        if (pkgMatcher.find(0)) {
            int pkgEnd = pkgMatcher.end();
            String before = javaSource.substring(0, pkgEnd);
            String after = javaSource.substring(pkgEnd);
            String prefix = before.endsWith("\n\n") ? "" : (before.endsWith("\n") ? "\n" : "\n\n");
            String suffix = after.startsWith("\n") ? "" : "\n\n";
            return before + prefix + importStatement + suffix + after;
        }

        return importStatement + "\n\n" + javaSource;
    }
}
