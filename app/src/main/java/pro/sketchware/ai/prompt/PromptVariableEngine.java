package pro.sketchware.ai.prompt;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bounded, non-recursive template variable expander for prompts and system instructions.
 * Built-in tokens: {{sent_date}}, {{sent_time}}, {{timezone}}, {{lang}}, {{project_id}},
 * {{app_name}}, {{package_name}}, plus user-defined variables.
 */
public final class PromptVariableEngine {

    public static final int MAX_VARIABLES = 32;
    public static final int MAX_VALUE_LENGTH = 2048;
    public static final int MAX_TOTAL_INSERTED = 8192;
    private static final Pattern TOKEN_PATTERN = Pattern.compile("\\{\\{([a-z][a-z0-9_]{0,31})\\}\\}");
    private static final Pattern NAME_PATTERN = Pattern.compile("^[a-z][a-z0-9_]{0,31}$");

    private PromptVariableEngine() {
    }

    public static boolean isValidVariableName(@Nullable String name) {
        return name != null && NAME_PATTERN.matcher(name.trim()).matches();
    }

    @NonNull
    public static Map<String, String> buildBuiltIns(@Nullable ProjectSummaryReader.ProjectSummary summary,
                                                    @Nullable String projectId) {
        Date now = new Date();
        SimpleDateFormat dateFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.ROOT);
        TimeZone tz = TimeZone.getDefault();
        dateFmt.setTimeZone(tz);
        timeFmt.setTimeZone(tz);

        Map<String, String> map = new LinkedHashMap<>();
        map.put("sent_date", dateFmt.format(now));
        map.put("sent_time", timeFmt.format(now));
        map.put("timezone", tz.getID());
        map.put("lang", Locale.getDefault().toLanguageTag());
        if (projectId != null && !projectId.trim().isEmpty()) {
            map.put("project_id", projectId.trim());
        }
        if (summary != null) {
            if (!summary.getAppName().isEmpty()) map.put("app_name", summary.getAppName());
            if (!summary.getPackageName().isEmpty()) map.put("package_name", summary.getPackageName());
        }
        return Collections.unmodifiableMap(map);
    }

    @NonNull
    public static String expand(@Nullable String input,
                                @Nullable Map<String, String> userVariables,
                                @Nullable Map<String, String> builtInVariables) {
        if (input == null || input.isEmpty() || !input.contains("{{")) {
            return input != null ? input : "";
        }
        Matcher matcher = TOKEN_PATTERN.matcher(input);
        StringBuffer out = new StringBuffer();
        int insertedChars = 0;
        int replacements = 0;
        while (matcher.find()) {
            if (replacements >= 64) break;
            String key = matcher.group(1);
            String val = userVariables != null ? userVariables.get(key) : null;
            if (val == null && builtInVariables != null) {
                val = builtInVariables.get(key);
            }
            if (val == null) {
                matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group(0)));
                continue;
            }
            String bounded = val.length() > MAX_VALUE_LENGTH ? val.substring(0, MAX_VALUE_LENGTH) : val;
            if (insertedChars + bounded.length() > MAX_TOTAL_INSERTED) {
                matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group(0)));
                continue;
            }
            insertedChars += bounded.length();
            replacements++;
            matcher.appendReplacement(out, Matcher.quoteReplacement(bounded));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    @NonNull
    public static Map<String, String> parseLines(@Nullable String rawLines) {
        Map<String, String> out = new LinkedHashMap<>();
        if (rawLines == null || rawLines.trim().isEmpty()) return out;
        for (String line : rawLines.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            int eq = trimmed.indexOf('=');
            if (eq <= 0) continue;
            String key = trimmed.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String val = trimmed.substring(eq + 1).trim();
            if (!isValidVariableName(key)) {
                throw new IllegalArgumentException(
                        "Invalid variable name '" + key + "' (use lowercase letters, digits, underscore)");
            }
            if (val.length() > MAX_VALUE_LENGTH) {
                throw new IllegalArgumentException("Variable '" + key + "' exceeds " + MAX_VALUE_LENGTH + " chars");
            }
            if (out.size() >= MAX_VARIABLES) {
                throw new IllegalArgumentException("Maximum " + MAX_VARIABLES + " prompt variables allowed");
            }
            out.put(key, val);
        }
        return out;
    }
}
