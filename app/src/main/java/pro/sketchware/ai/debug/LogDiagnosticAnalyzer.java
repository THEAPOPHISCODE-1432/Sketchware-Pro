package pro.sketchware.ai.debug;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import pro.sketchware.ai.build.PreBuildValidator;
import pro.sketchware.ai.model.DiagnosticCategory;
import pro.sketchware.ai.model.DiagnosticFinding;
import pro.sketchware.ai.model.DiagnosticReport;
import pro.sketchware.ai.model.DiagnosticSeverity;
import pro.sketchware.ai.model.PreBuildReport;
import pro.sketchware.ai.model.ProjectContextSnapshot;
import pro.sketchware.ai.model.ProjectFileEntry;
import pro.sketchware.ai.project.AiFileEditParser;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;

/**
 * Analyzes ECJ/javac compiler logs, AAPT2 resource errors, D8/R8 dependency issues,
 * AndroidManifest problems, runtime stack traces, and static {@link PreBuildValidator} checks.
 */
public final class LogDiagnosticAnalyzer {

    // Eclipse JDT compiler header: "1. ERROR in /.../MainActivity.java (at line 24)"
    private static final Pattern ECJ_HEADER_PATTERN = Pattern.compile(
            "^\\d+\\.\\s+(ERROR|WARNING)\\s+in\\s+(.+?)\\s+\\(at line (\\d+)\\)");
    // Standard javac / file:line error: "/.../Foo.java:24: error: cannot find symbol"
    private static final Pattern FILE_LINE_ERR_PATTERN = Pattern.compile(
            "^(.+?\\.(?:java|kt|xml)):(\\d+):(?:\\d+:)?\\s*(error|warning):\\s*(.+)$");
    // Unresolved type/symbol in ECJ: "RecyclerView cannot be resolved to a type"
    private static final Pattern ECJ_CANNOT_RESOLVE_TYPE = Pattern.compile(
            "\\b([A-Za-z_][A-Za-z0-9_]*)\\s+cannot be resolved to a type\\b");
    private static final Pattern ECJ_IMPORT_CANNOT_RESOLVE = Pattern.compile(
            "The import\\s+([A-Za-z0-9_.]+)\\s+cannot be resolved");
    private static final Pattern ECJ_R_CANNOT_RESOLVE = Pattern.compile(
            "(R\\.[a-z]+\\.[A-Za-z0-9_]+)\\s+cannot be resolved");
    private static final Pattern JAVAC_SYMBOL_LINE = Pattern.compile(
            "^\\s*symbol:\\s+(?:class|interface|variable|method)\\s+([A-Za-z0-9_<>]+)");
    private static final Pattern JAVAC_PACKAGE_MISSING = Pattern.compile(
            "package\\s+([A-Za-z0-9_.]+)\\s+does not exist");
    private static final Pattern AAPT_RESOURCE_NOT_FOUND = Pattern.compile(
            "resource\\s+([A-Za-z0-9_.:/]+)\\s+(?:\\([^)]*\\)\\s+)?not found");
    private static final Pattern AAPT_FILE_NOT_FOUND = Pattern.compile(
            "Android resource linking failed|failed linking (?:references|file resources)");
    private static final Pattern DUPLICATE_CLASS_PATTERN = Pattern.compile(
            "(?:Duplicate class|Program type already present:?)\\s+([A-Za-z0-9_.$/]+)");
    private static final Pattern MIN_SDK_LIB_PATTERN = Pattern.compile(
            "uses-sdk:minSdkVersion\\s+(\\d+)\\s+cannot be smaller than version\\s+(\\d+)");

    private final ProjectContextScanner scanner;
    private final PreBuildValidator preBuildValidator;

    public LogDiagnosticAnalyzer() {
        this(new ProjectContextScanner(), new PreBuildValidator());
    }

    public LogDiagnosticAnalyzer(@NonNull ProjectContextScanner scanner,
                                 @NonNull PreBuildValidator preBuildValidator) {
        this.scanner = scanner;
        this.preBuildValidator = preBuildValidator;
    }

    @NonNull
    public DiagnosticReport analyze(@NonNull String sourceLabel,
                                    @Nullable String rawLogText,
                                    @Nullable ProjectWorkspace workspace,
                                    @Nullable ProjectContextScanner.MetadataAdapter metadataAdapter) {
        String safeLog = rawLogText != null ? rawLogText : "";
        ProjectContextSnapshot snapshot = workspace != null
                ? scanner.scanWorkspace(workspace, metadataAdapter)
                : null;
        Map<String, Set<String>> workspaceClasses = workspace != null
                ? ImportFixPlanner.indexWorkspaceClasses(scanner, workspace)
                : Map.of();

        PreBuildReport preBuildReport = workspace != null
                ? preBuildValidator.validate(workspace, metadataAdapter)
                : null;

        WorkspacePathResolver pathResolver = new WorkspacePathResolver(snapshot, workspaceClasses);
        List<DiagnosticFinding> findings = new ArrayList<>();

        if (!safeLog.trim().isEmpty()) {
            analyzeCompilerLog(safeLog, pathResolver, workspaceClasses, findings);
            findings.addAll(RuntimeCrashExplainer.analyzeStackTraces(safeLog, pathResolver));
        }

        if (workspace != null && snapshot != null) {
            checkStaticManifestAndResourceConsistency(workspace, snapshot, findings);
        }

        if (preBuildReport != null) {
            appendPreBuildFindings(preBuildReport, findings);
        }

        List<DiagnosticFinding> deduplicated = deduplicate(findings);
        Set<String> referencedFiles = collectReferencedFiles(deduplicated);
        List<AiFileEditParser.AiEditSpec> quickFixes = ImportFixPlanner.buildImportFixSpecs(
                deduplicated, scanner, workspace, workspaceClasses);

        return new DiagnosticReport(
                sourceLabel,
                deduplicated,
                new ArrayList<>(referencedFiles),
                quickFixes,
                preBuildReport
        );
    }

    private void analyzeCompilerLog(String rawLog,
                                    WorkspacePathResolver pathResolver,
                                    Map<String, Set<String>> workspaceClasses,
                                    List<DiagnosticFinding> out) {
        String[] lines = rawLog.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;

            // 1. ECJ block: "1. ERROR in /.../MainActivity.java (at line 24)"
            Matcher ecjM = ECJ_HEADER_PATTERN.matcher(trimmed);
            if (ecjM.find()) {
                DiagnosticSeverity sev = "WARNING".equalsIgnoreCase(ecjM.group(1))
                        ? DiagnosticSeverity.WARNING : DiagnosticSeverity.ERROR;
                String mappedPath = pathResolver.resolveCompilerPath(ecjM.group(2));
                int lineNo = parseLineNumber(ecjM.group(3));
                String detailBlock = collectNextLines(lines, i + 1, 5);
                out.add(classifyJavaError(sev, mappedPath, lineNo, detailBlock, trimmed + "\n" + detailBlock, workspaceClasses));
                continue;
            }

            // 2. javac / AAPT2 "path:line: error: msg"
            Matcher fileErrM = FILE_LINE_ERR_PATTERN.matcher(trimmed);
            if (fileErrM.find()) {
                String rawFile = fileErrM.group(1);
                int lineNo = parseLineNumber(fileErrM.group(2));
                DiagnosticSeverity sev = "warning".equalsIgnoreCase(fileErrM.group(3))
                        ? DiagnosticSeverity.WARNING : DiagnosticSeverity.ERROR;
                String message = fileErrM.group(4);
                String mappedPath = pathResolver.resolveCompilerPath(rawFile);

                if (rawFile.endsWith(".xml")) {
                    out.add(classifyXmlOrAaptError(sev, mappedPath, lineNo, message, trimmed));
                } else {
                    String extra = collectNextLines(lines, i + 1, 3);
                    out.add(classifyJavaError(sev, mappedPath, lineNo, message + "\n" + extra,
                            trimmed + (extra.isEmpty() ? "" : "\n" + extra), workspaceClasses));
                }
                continue;
            }

            // 3. Standalone AAPT2 / resource linking errors
            Matcher resNotFound = AAPT_RESOURCE_NOT_FOUND.matcher(trimmed);
            if (resNotFound.find()) {
                String resToken = resNotFound.group(1);
                out.add(new DiagnosticFinding.Builder(DiagnosticCategory.MISSING_RESOURCE,
                        "Missing Android resource: " + resToken)
                        .explanation("AAPT2 could not find `" + resToken + "` in compiled layouts, strings, colors, drawables, or styles.")
                        .symbolOrResource(resToken)
                        .suggestedFix("Create `" + resToken + "` under `files/resource/` (or values XML) or remove the broken reference.")
                        .rawExcerpt(trimmed)
                        .build());
                continue;
            }

            if (AAPT_FILE_NOT_FOUND.matcher(trimmed).find()) {
                out.add(new DiagnosticFinding.Builder(DiagnosticCategory.MISSING_RESOURCE,
                        "AAPT2 resource linking failed")
                        .explanation("AAPT2 encountered missing resources, invalid XML attributes, or manifest reference mismatches while linking.")
                        .suggestedFix("Inspect individual `error: resource ... not found` or XML lines immediately above this failure.")
                        .rawExcerpt(trimmed)
                        .build());
                continue;
            }

            // 4. D8 / R8 / DEX / SDK dependency incompatibilities
            Matcher dupClass = DUPLICATE_CLASS_PATTERN.matcher(trimmed);
            if (dupClass.find()) {
                String dup = dupClass.group(1);
                out.add(new DiagnosticFinding.Builder(DiagnosticCategory.DEPENDENCY_CONFLICT,
                        "Duplicate class conflict: " + dup)
                        .explanation("Two built-in or local libraries define the same class `" + dup + "`, preventing D8/R8 DEX packaging.")
                        .symbolOrResource(dup)
                        .suggestedFix("Remove the duplicate local library JAR/AAR or disable the conflicting built-in library.")
                        .rawExcerpt(trimmed)
                        .build());
                continue;
            }

            Matcher minSdkM = MIN_SDK_LIB_PATTERN.matcher(trimmed);
            if (minSdkM.find()) {
                out.add(new DiagnosticFinding.Builder(DiagnosticCategory.DEPENDENCY_CONFLICT,
                        "Library requires minSdk " + minSdkM.group(2) + " (project is " + minSdkM.group(1) + ")")
                        .explanation("A configured library requires Android API " + minSdkM.group(2) + ", which exceeds project minSdk " + minSdkM.group(1) + ".")
                        .suggestedFix("Raise project minSdkVersion to " + minSdkM.group(2) + " or replace the incompatible library.")
                        .rawExcerpt(trimmed)
                        .build());
                continue;
            }

            if (trimmed.contains("Static interface methods are only supported starting with Android N")
                    || trimmed.contains("Invoke-customs are only supported starting with Android O")
                    || trimmed.contains("Default interface methods are only supported starting with Android N")) {
                out.add(new DiagnosticFinding.Builder(DiagnosticCategory.DEPENDENCY_CONFLICT,
                        "Java 8 bytecode feature blocked by minSdk / desugaring settings")
                        .explanation("D8 encountered Java 8 language features without sufficient minSdk or Java target compatibility.")
                        .suggestedFix("Enable Java 8 / D8 desugaring or raise minSdkVersion to 24+ (or 26+ for invoke-customs).")
                        .rawExcerpt(trimmed)
                        .build());
                continue;
            }

            if (trimmed.contains("Cannot fit requested classes in a single dex file")
                    || trimmed.contains("DexIndexOverflowException")) {
                out.add(new DiagnosticFinding.Builder(DiagnosticCategory.DEPENDENCY_CONFLICT,
                        "DEX 64K method limit exceeded")
                        .explanation("Total referenced methods across project and libraries exceed 65,536 for single-DEX.")
                        .suggestedFix("Enable MultiDex or lower unused dependencies; if minSdk < 21 ensure androidx.multidex is included.")
                        .rawExcerpt(trimmed)
                        .build());
                continue;
            }

            if (trimmed.contains("Missing file/directory:") || trimmed.contains("aapt2")) {
                if (trimmed.contains("ERROR: Missing file/directory:") || trimmed.contains("Couldn't extract AAPT2")) {
                    out.add(new DiagnosticFinding.Builder(DiagnosticCategory.BUILD_TOOLCHAIN,
                            "Build toolchain missing input or binary")
                            .explanation(trimmed)
                            .suggestedFix("Verify project resources/libraries exist on storage or run Clean Rebuild.")
                            .rawExcerpt(trimmed)
                            .build());
                }
            }
        }
    }

    private DiagnosticFinding classifyJavaError(DiagnosticSeverity severity,
                                                @Nullable String mappedPath,
                                                int lineNo,
                                                String blockText,
                                                String rawExcerpt,
                                                Map<String, Set<String>> workspaceClasses) {
        Matcher rRef = ECJ_R_CANNOT_RESOLVE.matcher(blockText);
        if (rRef.find()) {
            String sym = rRef.group(1);
            return new DiagnosticFinding.Builder(DiagnosticCategory.MISSING_RESOURCE,
                    "Missing resource reference: " + sym)
                    .severity(severity)
                    .filePath(mappedPath)
                    .lineNumber(lineNo)
                    .symbolOrResource(sym)
                    .explanation("`" + sym + "` is referenced in Java code but was not generated into `R.java` (either absent in XML or invalid package R import).")
                    .suggestedFix("Verify the XML ID/string/drawable exists with exact spelling and that no wrong `import android.R;` shadows your app's `R` class.")
                    .rawExcerpt(rawExcerpt)
                    .build();
        }

        Matcher ecjType = ECJ_CANNOT_RESOLVE_TYPE.matcher(blockText);
        if (ecjType.find()) {
            String sym = ecjType.group(1);
            String candidate = ImportFixPlanner.resolveCandidateImport(sym, workspaceClasses);
            String fix = candidate != null
                    ? "Add `import " + candidate + ";` (deterministic quick-fix available)."
                    : "Add the missing `import` statement or dependency providing `" + sym + "`.";
            return new DiagnosticFinding.Builder(DiagnosticCategory.MISSING_IMPORT,
                    "Missing import or unresolved type: " + sym)
                    .severity(severity)
                    .filePath(mappedPath)
                    .lineNumber(lineNo)
                    .symbolOrResource(sym)
                    .explanation("Compiler cannot resolve type `" + sym + "` in " + (mappedPath != null ? mappedPath : "Java source") + ".")
                    .suggestedFix(fix)
                    .rawExcerpt(rawExcerpt)
                    .build();
        }

        Matcher ecjImp = ECJ_IMPORT_CANNOT_RESOLVE.matcher(blockText);
        if (ecjImp.find()) {
            String imp = ecjImp.group(1);
            return new DiagnosticFinding.Builder(DiagnosticCategory.DEPENDENCY_CONFLICT,
                    "Unresolvable import: " + imp)
                    .severity(severity)
                    .filePath(mappedPath)
                    .lineNumber(lineNo)
                    .symbolOrResource(imp)
                    .explanation("Imported class/package `" + imp + "` is not available on Sketchware's enabled built-in or local library classpath.")
                    .suggestedFix("Enable the required library in Sketchware Local/Built-in Libraries or replace `" + imp + "` with an available class.")
                    .rawExcerpt(rawExcerpt)
                    .build();
        }

        if (blockText.contains("cannot find symbol")) {
            Matcher symLine = JAVAC_SYMBOL_LINE.matcher(blockText);
            String sym = symLine.find() ? symLine.group(1) : "symbol";
            String candidate = ImportFixPlanner.resolveCandidateImport(sym, workspaceClasses);
            boolean importable = blockText.contains("symbol: class") || blockText.contains("symbol: interface") || candidate != null;
            return new DiagnosticFinding.Builder(
                    importable ? DiagnosticCategory.MISSING_IMPORT : DiagnosticCategory.SYNTAX_ERROR,
                    (importable ? "Missing import / symbol: " : "Cannot find symbol: ") + sym)
                    .severity(severity)
                    .filePath(mappedPath)
                    .lineNumber(lineNo)
                    .symbolOrResource(sym)
                    .explanation("Compiler could not resolve `" + sym + "`.")
                    .suggestedFix(candidate != null
                            ? "Add `import " + candidate + ";`."
                            : "Verify spelling, variable scope, imports, and method signature for `" + sym + "`.")
                    .rawExcerpt(rawExcerpt)
                    .build();
        }

        Matcher pkgMissing = JAVAC_PACKAGE_MISSING.matcher(blockText);
        if (pkgMissing.find()) {
            String pkg = pkgMissing.group(1);
            return new DiagnosticFinding.Builder(DiagnosticCategory.DEPENDENCY_CONFLICT,
                    "Missing package / library: " + pkg)
                    .severity(severity)
                    .filePath(mappedPath)
                    .lineNumber(lineNo)
                    .symbolOrResource(pkg)
                    .explanation("Java package `" + pkg + "` does not exist on the project compile classpath.")
                    .suggestedFix("Enable the corresponding library or update the code to an included API.")
                    .rawExcerpt(rawExcerpt)
                    .build();
        }

        String summary = firstMeaningfulDetailLine(blockText);
        boolean syntax = summary.contains("Syntax error") || summary.contains("expected")
                || summary.contains("unclosed") || summary.contains("reached end of file");
        return new DiagnosticFinding.Builder(
                syntax ? DiagnosticCategory.SYNTAX_ERROR : DiagnosticCategory.SYNTAX_ERROR,
                summary.isEmpty() ? "Java compilation error" : summary)
                .severity(severity)
                .filePath(mappedPath)
                .lineNumber(lineNo)
                .explanation(summary)
                .suggestedFix("Inspect line " + (lineNo > 0 ? lineNo : "indicated") + " for syntax errors, missing semicolons/braces, or type mismatches.")
                .rawExcerpt(rawExcerpt)
                .build();
    }

    private DiagnosticFinding classifyXmlOrAaptError(DiagnosticSeverity severity,
                                                     @Nullable String mappedPath,
                                                     int lineNo,
                                                     String message,
                                                     String rawExcerpt) {
        boolean isManifest = mappedPath != null && mappedPath.endsWith("AndroidManifest.xml");
        DiagnosticCategory cat = isManifest ? DiagnosticCategory.MANIFEST_CONFIG
                : (message.contains("resource") || message.contains("attribute")
                ? DiagnosticCategory.MISSING_RESOURCE : DiagnosticCategory.SYNTAX_ERROR);
        return new DiagnosticFinding.Builder(cat,
                (isManifest ? "Manifest error: " : "XML/Resource error: ") + trimMsg(message))
                .severity(severity)
                .filePath(mappedPath)
                .lineNumber(lineNo)
                .explanation(message)
                .suggestedFix(isManifest
                        ? "Verify Activity/Service names, Android attributes, and namespace declarations in manifest/injection config."
                        : "Check XML tag closing, namespace declarations (`xmlns:android`, `xmlns:app`), and referenced `@string`/`@drawable`/`@color` names.")
                .rawExcerpt(rawExcerpt)
                .build();
    }

    private void checkStaticManifestAndResourceConsistency(
            ProjectWorkspace workspace,
            ProjectContextSnapshot snapshot,
            List<DiagnosticFinding> out) {
        List<String> activities = snapshot.getActivities();
        List<String> permissions = snapshot.getPermissions();
        Pattern activityIntentPattern = Pattern.compile(
                "new\\s+Intent\\s*\\([^,]+,\\s*([A-Za-z_][A-Za-z0-9_]*)\\.class\\s*\\)");
        Pattern permConstPattern = Pattern.compile(
                "Manifest\\.permission\\.([A-Z0-9_]+)");

        for (ProjectFileEntry entry : snapshot.getFiles()) {
            String rel = entry.getRelativePath();
            if (!entry.isReadable() || !rel.startsWith("files/java/") || !rel.endsWith(".java")) {
                continue;
            }
            try {
                String src = scanner.readFile(workspace, rel);
                if (src.contains("import android.R;")) {
                    out.add(new DiagnosticFinding.Builder(DiagnosticCategory.MISSING_RESOURCE,
                            "android.R shadows project R class in " + rel)
                            .severity(DiagnosticSeverity.ERROR)
                            .filePath(rel)
                            .explanation("`import android.R;` overrides your app's generated `R` class, causing `cannot be resolved` errors for layouts, strings, and IDs.")
                            .suggestedFix("Remove `import android.R;` from " + rel + ".")
                            .rawExcerpt("import android.R;")
                            .build());
                }

                if (!activities.isEmpty()) {
                    Matcher actM = activityIntentPattern.matcher(src);
                    while (actM.find()) {
                        String targetCls = actM.group(1);
                        if (!"DebugActivity".equals(targetCls) && !containsSimpleActivity(activities, targetCls)) {
                            out.add(new DiagnosticFinding.Builder(DiagnosticCategory.MANIFEST_CONFIG,
                                    "Activity `" + targetCls + "` missing from project activity registry")
                                    .severity(DiagnosticSeverity.WARNING)
                                    .filePath(rel)
                                    .symbolOrResource(targetCls)
                                    .explanation("Java code starts `" + targetCls + "`, which is not registered in Sketchware's activities list and may throw ActivityNotFoundException.")
                                    .suggestedFix("Register `" + targetCls + "` in the project's Activities / AndroidManifest config.")
                                    .rawExcerpt(actM.group(0))
                                    .build());
                        }
                    }
                }

                Matcher permM = permConstPattern.matcher(src);
                while (permM.find()) {
                    String fullPerm = "android.permission." + permM.group(1);
                    if (!permissions.contains(fullPerm)) {
                        out.add(new DiagnosticFinding.Builder(DiagnosticCategory.MANIFEST_CONFIG,
                                "Manifest permission missing: " + fullPerm)
                                .severity(DiagnosticSeverity.WARNING)
                                .filePath(rel)
                                .symbolOrResource(fullPerm)
                                .explanation("Code checks or requests `" + fullPerm + "`, which is not declared in the project `permission` list.")
                                .suggestedFix("Add `" + fullPerm + "` to the project `permission` JSON configuration.")
                                .rawExcerpt(permM.group(0))
                                .build());
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static boolean containsSimpleActivity(List<String> registered, String targetSimpleName) {
        for (String item : registered) {
            if (targetSimpleName.equals(item)
                    || (item.endsWith("." + targetSimpleName))
                    || (item + "Activity").equals(targetSimpleName)) {
                return true;
            }
        }
        return false;
    }

    private void appendPreBuildFindings(PreBuildReport preBuild, List<DiagnosticFinding> out) {
        for (String err : preBuild.getErrors()) {
            DiagnosticCategory cat = classifyStaticMessage(err);
            out.add(new DiagnosticFinding.Builder(cat, trimMsg(err))
                    .severity(DiagnosticSeverity.ERROR)
                    .filePath(extractRelativePathFromText(err))
                    .explanation(err)
                    .suggestedFix(suggestStaticFix(cat, err))
                    .rawExcerpt(err)
                    .build());
        }
        for (String warn : preBuild.getWarnings()) {
            out.add(new DiagnosticFinding.Builder(classifyStaticMessage(warn), trimMsg(warn))
                    .severity(DiagnosticSeverity.WARNING)
                    .filePath(extractRelativePathFromText(warn))
                    .explanation(warn)
                    .suggestedFix(suggestStaticFix(DiagnosticCategory.MANIFEST_CONFIG, warn))
                    .rawExcerpt(warn)
                    .build());
        }
    }

    private static DiagnosticCategory classifyStaticMessage(String msg) {
        String lower = msg.toLowerCase(Locale.ROOT);
        if (lower.contains("aapt2 resource") || lower.contains("xml")) {
            return lower.contains("xml") && lower.contains("invalid")
                    ? DiagnosticCategory.SYNTAX_ERROR
                    : DiagnosticCategory.MISSING_RESOURCE;
        }
        if (lower.contains("permission") || lower.contains("package") || lower.contains("minsdk") || lower.contains("targetsdk")) {
            return DiagnosticCategory.MANIFEST_CONFIG;
        }
        if (lower.contains("local library")) {
            return DiagnosticCategory.DEPENDENCY_CONFLICT;
        }
        return DiagnosticCategory.SYNTAX_ERROR;
    }

    private static String suggestStaticFix(DiagnosticCategory cat, String msg) {
        if (cat == DiagnosticCategory.MISSING_RESOURCE && msg.contains("lowercase")) {
            return "Rename the resource file using strictly lowercase `[a-z0-9_.]` characters.";
        }
        if (cat == DiagnosticCategory.DEPENDENCY_CONFLICT) {
            return "Fix the local library entry identifier in `local_library` JSON.";
        }
        if (cat == DiagnosticCategory.MANIFEST_CONFIG) {
            return "Align package declarations, permissions, and SDK versions in project settings and Java source headers.";
        }
        return "Resolve the syntax or delimiter error in the affected file.";
    }

    @Nullable
    private static String extractRelativePathFromText(String text) {
        for (String prefix : new String[]{"files/java/", "files/resource/", "Injection/"}) {
            int idx = text.indexOf(prefix);
            if (idx >= 0) {
                int end = idx;
                while (end < text.length() && !Character.isWhitespace(text.charAt(end))
                        && text.charAt(end) != ':' && text.charAt(end) != '\'' && text.charAt(end) != '"') {
                    end++;
                }
                return text.substring(idx, end);
            }
        }
        return null;
    }

    private static List<DiagnosticFinding> deduplicate(List<DiagnosticFinding> list) {
        Map<String, DiagnosticFinding> unique = new LinkedHashMap<>();
        for (DiagnosticFinding f : list) {
            unique.putIfAbsent(f.getDedupKey(), f);
        }
        return new ArrayList<>(unique.values());
    }

    private static Set<String> collectReferencedFiles(List<DiagnosticFinding> findings) {
        Set<String> files = new LinkedHashSet<>();
        for (DiagnosticFinding f : findings) {
            if (f.getFilePath() != null && !f.getFilePath().startsWith("/")) {
                files.add(f.getFilePath());
            }
        }
        return files;
    }

    private static String collectNextLines(String[] lines, int startIdx, int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = startIdx; i < lines.length && i < startIdx + count; i++) {
            String t = lines[i].trim();
            if (t.isEmpty() || ECJ_HEADER_PATTERN.matcher(t).find() || FILE_LINE_ERR_PATTERN.matcher(t).find()) {
                break;
            }
            if (sb.length() > 0) sb.append('\n');
            sb.append(t);
        }
        return sb.toString();
    }

    private static String firstMeaningfulDetailLine(String block) {
        for (String line : block.split("\\r?\\n")) {
            String t = line.trim();
            if (!t.isEmpty() && !t.startsWith("^")) {
                return trimMsg(t);
            }
        }
        return "";
    }

    private static int parseLineNumber(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String trimMsg(String s) {
        String clean = s.trim();
        return clean.length() > 110 ? clean.substring(0, 110) + "..." : clean;
    }

    private static final class WorkspacePathResolver implements RuntimeCrashExplainer.PathMapper {
        private final List<String> workspacePaths = new ArrayList<>();
        private final Map<String, String> bySimpleName = new LinkedHashMap<>();

        WorkspacePathResolver(@Nullable ProjectContextSnapshot snapshot,
                              @NonNull Map<String, Set<String>> workspaceClasses) {
            if (snapshot != null) {
                for (ProjectFileEntry e : snapshot.getFiles()) {
                    if (!e.isReadable()) continue;
                    String rel = e.getRelativePath();
                    workspacePaths.add(rel);
                    int slash = rel.lastIndexOf('/');
                    String base = slash >= 0 ? rel.substring(slash + 1) : rel;
                    bySimpleName.putIfAbsent(base, rel);
                }
            }
        }

        @Nullable
        String resolveCompilerPath(@NonNull String rawPath) {
            String normalized = rawPath.replace('\\', '/').trim();
            for (String marker : new String[]{"files/java/", "files/resource/", "Injection/"}) {
                int idx = normalized.indexOf(marker);
                if (idx >= 0) {
                    String candidate = normalized.substring(idx);
                    if (workspacePaths.contains(candidate) || workspacePaths.isEmpty()) {
                        return candidate;
                    }
                }
            }
            int resIdx = normalized.lastIndexOf("/res/");
            if (resIdx >= 0) {
                String resCandidate = "files/resource/" + normalized.substring(resIdx + 5);
                if (workspacePaths.contains(resCandidate)) {
                    return resCandidate;
                }
            }
            for (String rel : workspacePaths) {
                if (normalized.endsWith("/" + rel) || normalized.equals(rel)) {
                    return rel;
                }
            }
            // Match generated package directory files like ".../com/example/app/MainActivity.java" -> "files/java/MainActivity.java"
            int slash = normalized.lastIndexOf('/');
            String base = slash >= 0 ? normalized.substring(slash + 1) : normalized;
            String byBase = bySimpleName.get(base);
            if (byBase != null) {
                return byBase;
            }
            if (normalized.endsWith("AndroidManifest.xml")) {
                return "AndroidManifest.xml";
            }
            return null;
        }

        @Override
        @Nullable
        public String mapFileName(@NonNull String simpleFileName, @Nullable String qualifiedClassName) {
            String exact = bySimpleName.get(simpleFileName);
            if (exact != null) {
                return exact;
            }
            if (qualifiedClassName != null) {
                String asPath = qualifiedClassName.replace('.', '/') + ".java";
                for (String rel : workspacePaths) {
                    if (rel.endsWith(asPath)) {
                        return rel;
                    }
                }
            }
            return null;
        }
    }
}
