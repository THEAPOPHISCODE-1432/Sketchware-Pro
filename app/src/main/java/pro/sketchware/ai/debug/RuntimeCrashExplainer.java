package pro.sketchware.ai.debug;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import pro.sketchware.ai.model.DiagnosticCategory;
import pro.sketchware.ai.model.DiagnosticFinding;
import pro.sketchware.ai.model.DiagnosticSeverity;

/**
 * Pure-Java analyzer for JVM/Android logcat crash traces and Sketchware Pro's
 * {@code DebugActivity} exception payloads.
 */
public final class RuntimeCrashExplainer {

    private static final class CrashRule {
        final DiagnosticCategory category;
        final String headline;
        final String explanation;
        final String suggestedFix;

        CrashRule(DiagnosticCategory category, String headline, String explanation, String suggestedFix) {
            this.category = category;
            this.headline = headline;
            this.explanation = explanation;
            this.suggestedFix = suggestedFix;
        }
    }

    private static final Map<String, CrashRule> CRASH_RULES = new LinkedHashMap<>();

    static {
        CRASH_RULES.put("NullPointerException", new CrashRule(
                DiagnosticCategory.RUNTIME_CRASH,
                "NullPointerException at runtime",
                "An object, View reference (findViewById / ViewBinding), Intent extra, or callback result was null when dereferenced.",
                "Verify findViewById IDs match the inflated XML layout, check nullable Intent/Bundle extras, and guard uninitialized fields before use."));
        CRASH_RULES.put("ActivityNotFoundException", new CrashRule(
                DiagnosticCategory.MANIFEST_CONFIG,
                "ActivityNotFoundException: target Activity missing from manifest",
                "startActivity(...) targeted an Activity class or implicit Intent that is not registered in AndroidManifest.xml or has no matching Activity on the device.",
                "Register the target Activity in Sketchware's Activity manager / manifest metadata, or call Intent.resolveActivity(...) before launching implicit Intents."));
        CRASH_RULES.put("SecurityException", new CrashRule(
                DiagnosticCategory.MANIFEST_CONFIG,
                "SecurityException: missing Android permission or URI grant",
                "The app invoked a protected API, ContentProvider, or FileUri without the required manifest permission, runtime grant, or FileProvider flag.",
                "Declare the required android.permission.* entry, request dangerous permissions at runtime on Android 6+, and share files via FileProvider with FLAG_GRANT_READ_URI_PERMISSION."));
        CRASH_RULES.put("Resources$NotFoundException", new CrashRule(
                DiagnosticCategory.MISSING_RESOURCE,
                "Resources.NotFoundException at runtime",
                "A numeric value was passed where a resource ID (@string/@drawable/@color) was expected (e.g. TextView.setText(int)), or the referenced resource was missing from compiled APK resources.",
                "Wrap numbers in String.valueOf(...) before passing to TextView.setText(), and verify the referenced XML resource ID exists."));
        CRASH_RULES.put("InflateException", new CrashRule(
                DiagnosticCategory.MISSING_RESOURCE,
                "InflateException while inflating XML layout",
                "A layout XML file referenced an unknown widget class, missing theme attribute (?attr/...), missing drawable/style, or invalid custom view constructor.",
                "Check all widget class names, app/android attributes, Material theme parent, and custom View constructors (Context, AttributeSet)."));
        CRASH_RULES.put("ClassNotFoundException", new CrashRule(
                DiagnosticCategory.DEPENDENCY_CONFLICT,
                "ClassNotFoundException at runtime",
                "A declared Activity, Application, custom View, or library class could not be loaded from classes.dex.",
                "Confirm the class package/name matches AndroidManifest.xml, MultiDex/built-in libraries are enabled if needed, and R8/ProGuard did not strip the class."));
        CRASH_RULES.put("NoClassDefFoundError", new CrashRule(
                DiagnosticCategory.DEPENDENCY_CONFLICT,
                "NoClassDefFoundError: class missing from DEX or failed static init",
                "A referenced library class is absent from the compiled DEX or its static initializer threw an error on this Android API level.",
                "Check built-in/local library dependencies, MultiDex setting for minSdk < 21, and guard API-specific classes with Build.VERSION.SDK_INT checks."));
        CRASH_RULES.put("NetworkOnMainThreadException", new CrashRule(
                DiagnosticCategory.RUNTIME_CRASH,
                "NetworkOnMainThreadException on UI thread",
                "Synchronous network I/O (HttpURLConnection, Socket, or OkHttp.execute()) was executed directly on the main UI thread.",
                "Move network calls onto an ExecutorService or OkHttp enqueue(...) callback and post UI updates back via Handler(Looper.getMainLooper()) or runOnUiThread."));
        CRASH_RULES.put("IndexOutOfBoundsException", new CrashRule(
                DiagnosticCategory.RUNTIME_CRASH,
                "IndexOutOfBoundsException accessing List or array",
                "Code accessed a List, ArrayList, or array index negative or >= size().",
                "Check index >= 0 && index < list.size() before accessing or modifying the collection."));
        CRASH_RULES.put("StringIndexOutOfBoundsException", new CrashRule(
                DiagnosticCategory.RUNTIME_CRASH,
                "StringIndexOutOfBoundsException in substring/charAt",
                "substring() or charAt() used an index outside 0..str.length().",
                "Validate str != null && str.length() >= endIndex before slicing the string."));
        CRASH_RULES.put("NumberFormatException", new CrashRule(
                DiagnosticCategory.RUNTIME_CRASH,
                "NumberFormatException parsing string as number",
                "Integer.parseInt / Double.parseDouble received an empty string, whitespace, or non-numeric input.",
                "Trim input, guard empty strings, and wrap parsing in try/catch (NumberFormatException)."));
        CRASH_RULES.put("ArithmeticException", new CrashRule(
                DiagnosticCategory.RUNTIME_CRASH,
                "ArithmeticException (typically division by zero)",
                "An integer division or modulo operation used a zero divisor.",
                "Guard denominator != 0 before performing division or modulo."));
        CRASH_RULES.put("IllegalStateException", new CrashRule(
                DiagnosticCategory.RUNTIME_CRASH,
                "IllegalStateException in lifecycle or component state",
                "A Fragment transaction, MediaPlayer, Dialog, Adapter, or Lifecycle call occurred in an invalid lifecycle state.",
                "Guard FragmentManager operations against detached/saved state and initialize components in the proper lifecycle callback."));
        CRASH_RULES.put("IllegalArgumentException", new CrashRule(
                DiagnosticCategory.RUNTIME_CRASH,
                "IllegalArgumentException passed to Android/Java API",
                "A method received an out-of-range parameter, unregistered receiver, non-attached view, or malformed Color/Uri string.",
                "Validate argument values and lifecycle state before calling the failing API."));
        CRASH_RULES.put("CalledFromWrongThreadException", new CrashRule(
                DiagnosticCategory.RUNTIME_CRASH,
                "CalledFromWrongThreadException modifying Views off UI thread",
                "A background thread updated a TextView, Toast, Adapter, or View hierarchy directly.",
                "Dispatch UI mutations to the main thread using runOnUiThread(...) or new Handler(Looper.getMainLooper()).post(...)."));
        CRASH_RULES.put("SQLiteException", new CrashRule(
                DiagnosticCategory.RUNTIME_CRASH,
                "SQLiteException in local database query",
                "SQL table/column names did not match schema, SQL syntax failed, or database upgrade left missing columns.",
                "Check SQLiteOpenHelper CREATE TABLE / onUpgrade SQL syntax, column names, and cursor queries."));
        CRASH_RULES.put("FileUriExposedException", new CrashRule(
                DiagnosticCategory.MANIFEST_CONFIG,
                "FileUriExposedException: raw file:// URI shared across Intent",
                "Android 7+ (API 24+) blocks sharing raw file:// Uris outside the app process.",
                "Use FileProvider.getUriForFile(context, context.getPackageName() + \".provider\", file) and add Intent.FLAG_GRANT_READ_URI_PERMISSION."));
        CRASH_RULES.put("OutOfMemoryError", new CrashRule(
                DiagnosticCategory.RUNTIME_CRASH,
                "OutOfMemoryError: heap exhausted",
                "Large unscaled Bitmaps or unbounded allocations exceeded the Dalvik/ART heap budget.",
                "Decode Bitmaps with BitmapFactory.Options.inSampleSize, clear unused references, and avoid caching full-resolution images in memory."));
    }

    private static final Pattern STACK_FRAME_PATTERN = Pattern.compile(
            "^\\s*at\\s+([A-Za-z0-9_.$]+)\\.([A-Za-z0-9_<>\\$]+)\\(([^():]+):(\\d+)\\)");
    private static final Pattern EXCEPTION_LINE_PATTERN = Pattern.compile(
            "(?:FATAL EXCEPTION.*|(?:Caused by:\\s*)?([A-Za-z0-9_.$]*(?:Exception|Error|Throwable))(?::\\s*(.*))?)");
    private static final Pattern SIMPLE_NAME_PATTERN = Pattern.compile("([A-Za-z0-9_.$]+)$");
    private static final Pattern MISSING_PERMISSION_PATTERN = Pattern.compile(
            "(android\\.permission\\.[A-Z0-9_]+)");
    private static final Pattern MISSING_ACTIVITY_PATTERN = Pattern.compile(
            "Unable to find explicit activity class \\{[^/]+/([^}]+)\\}");

    private RuntimeCrashExplainer() {
    }

    @NonNull
    public static List<DiagnosticFinding> analyzeStackTraces(@NonNull String rawLog,
                                                             @NonNull PathMapper pathMapper) {
        List<DiagnosticFinding> results = new ArrayList<>();
        if (rawLog.trim().isEmpty()) {
            return results;
        }
        String[] lines = rawLog.split("\\r?\\n");
        List<StackFrame> allFrames = parseStackFrames(lines);

        // Scan lines for DebugActivity headers, FATAL EXCEPTION, Caused by, or standalone Exception/Error lines
        for (int i = 0; i < lines.length; i++) {
            String trimmed = lines[i].trim();
            if (trimmed.isEmpty()) continue;

            String matchedExceptionSimple = findKnownExceptionSimpleName(trimmed);
            boolean looksLikeCrashHeader = trimmed.startsWith("Caused by:")
                    || trimmed.contains("Exception")
                    || trimmed.contains("Error:")
                    || CRASH_RULES.containsKey(trimmed);

            if (matchedExceptionSimple == null && !looksLikeCrashHeader) {
                continue;
            }
            if (trimmed.startsWith("at ")) {
                continue;
            }

            // Skip generic wrapper lines when followed immediately by a concrete Caused by / exception
            if (trimmed.startsWith("FATAL EXCEPTION")) {
                continue;
            }

            CrashRule rule = matchedExceptionSimple != null ? CRASH_RULES.get(matchedExceptionSimple) : null;
            if (rule == null && !trimmed.contains(": ") && !trimmed.endsWith("Exception") && !trimmed.endsWith("Error")) {
                continue;
            }

            StackFrame projectFrame = findBestFrameForSection(lines, i, pathMapper);
            if (projectFrame == null && !allFrames.isEmpty()) {
                projectFrame = firstProjectFrame(allFrames, pathMapper);
            }

            String mappedFile = projectFrame != null ? pathMapper.mapFileName(projectFrame.fileName, projectFrame.fqcn) : null;
            int lineNo = projectFrame != null ? projectFrame.lineNumber : -1;

            DiagnosticCategory category = rule != null ? rule.category : DiagnosticCategory.RUNTIME_CRASH;
            String title = rule != null ? rule.headline : extractShortExceptionHeadline(trimmed);
            String explanation = rule != null ? rule.explanation : ("Runtime failure detected: " + trimmed);
            String suggestedFix = enrichFixSuggestion(trimmed, rule != null ? rule.suggestedFix
                    : "Inspect the highlighted stack frame and verify null/state assumptions before the failing call.");

            if (trimmed.contains("Cleartext HTTP traffic") && trimmed.contains("not permitted")) {
                category = DiagnosticCategory.MANIFEST_CONFIG;
                title = "Cleartext HTTP traffic blocked on Android 9+";
                explanation = "Android blocks plain http:// network requests by default starting on Android 9 (API 28).";
                suggestedFix = "Switch endpoints to https:// or configure networkSecurityConfig / android:usesCleartextTraffic=\"true\" only for trusted local endpoints.";
            }

            results.add(new DiagnosticFinding.Builder(category, title)
                    .severity(DiagnosticSeverity.ERROR)
                    .explanation(explanation)
                    .filePath(mappedFile)
                    .lineNumber(lineNo)
                    .symbolOrResource(matchedExceptionSimple != null ? matchedExceptionSimple : extractShortExceptionHeadline(trimmed))
                    .suggestedFix(suggestedFix)
                    .rawExcerpt(trimmed)
                    .build());
        }

        return results;
    }

    public interface PathMapper {
        @Nullable
        String mapFileName(@NonNull String simpleFileName, @Nullable String qualifiedClassName);
    }

    private static final class StackFrame {
        final String fqcn;
        final String fileName;
        final int lineNumber;

        StackFrame(String fqcn, String fileName, int lineNumber) {
            this.fqcn = fqcn;
            this.fileName = fileName;
            this.lineNumber = lineNumber;
        }
    }

    private static List<StackFrame> parseStackFrames(String[] lines) {
        List<StackFrame> frames = new ArrayList<>();
        for (String line : lines) {
            Matcher m = STACK_FRAME_PATTERN.matcher(line);
            if (m.find()) {
                int lineNo;
                try {
                    lineNo = Integer.parseInt(m.group(4));
                } catch (NumberFormatException e) {
                    lineNo = -1;
                }
                frames.add(new StackFrame(m.group(1), m.group(3), lineNo));
            }
        }
        return frames;
    }

    @Nullable
    private static StackFrame findBestFrameForSection(String[] lines, int headerIdx, PathMapper pathMapper) {
        StackFrame firstNonFramework = null;
        for (int i = headerIdx + 1; i < lines.length && i <= headerIdx + 25; i++) {
            String trimmed = lines[i].trim();
            if (trimmed.startsWith("Caused by:")) break;
            Matcher m = STACK_FRAME_PATTERN.matcher(trimmed);
            if (!m.find()) continue;
            StackFrame frame;
            try {
                frame = new StackFrame(m.group(1), m.group(3), Integer.parseInt(m.group(4)));
            } catch (NumberFormatException e) {
                continue;
            }
            if (pathMapper.mapFileName(frame.fileName, frame.fqcn) != null) {
                return frame;
            }
            if (firstNonFramework == null && !isFrameworkClass(frame.fqcn)) {
                firstNonFramework = frame;
            }
        }
        return firstNonFramework;
    }

    @Nullable
    private static StackFrame firstProjectFrame(List<StackFrame> frames, PathMapper pathMapper) {
        for (StackFrame f : frames) {
            if (pathMapper.mapFileName(f.fileName, f.fqcn) != null) {
                return f;
            }
        }
        return null;
    }

    private static boolean isFrameworkClass(String fqcn) {
        return fqcn.startsWith("android.")
                || fqcn.startsWith("androidx.")
                || fqcn.startsWith("java.")
                || fqcn.startsWith("javax.")
                || fqcn.startsWith("dalvik.")
                || fqcn.startsWith("com.android.");
    }

    @Nullable
    private static String findKnownExceptionSimpleName(String line) {
        if (CRASH_RULES.containsKey(line)) {
            return line;
        }
        for (String key : CRASH_RULES.keySet()) {
            if (line.contains("." + key) || line.startsWith(key + ":") || line.contains(" " + key + ":")) {
                return key;
            }
        }
        return null;
    }

    private static String extractShortExceptionHeadline(String line) {
        String cleaned = line.replaceFirst("^Caused by:\\s*", "").trim();
        int colon = cleaned.indexOf(':');
        if (colon > 0) {
            String left = cleaned.substring(0, colon).trim();
            int dot = left.lastIndexOf('.');
            String simple = dot >= 0 && dot + 1 < left.length() ? left.substring(dot + 1) : left;
            String msg = cleaned.substring(colon + 1).trim();
            if (msg.length() > 90) msg = msg.substring(0, 90) + "...";
            return msg.isEmpty() ? simple : simple + ": " + msg;
        }
        return cleaned.length() > 100 ? cleaned.substring(0, 100) + "..." : cleaned;
    }

    private static String enrichFixSuggestion(String line, String baseFix) {
        Matcher permM = MISSING_PERMISSION_PATTERN.matcher(line);
        if (permM.find()) {
            return "Add permission `" + permM.group(1) + "` to the project permissions config (and request it at runtime if dangerous).";
        }
        Matcher actM = MISSING_ACTIVITY_PATTERN.matcher(line);
        if (actM.find()) {
            return "Register Activity `" + actM.group(1) + "` in Sketchware's activity list / AndroidManifest.xml.";
        }
        return baseFix;
    }
}
