package pro.sketchware.ai.security;

import androidx.annotation.NonNull;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Enforces canonical path containment, secret exclusion, and Sketchware Pro editable
 * file policy checks so AI tools and edits cannot escape project roots or leak/corrupt secrets.
 */
public final class ProjectPathValidator {

    public static final int MAX_TEXT_FILE_BYTES = 512 * 1024;

    private static final Set<String> TOP_LEVEL_EDITABLE_CONFIGS = new HashSet<>(Arrays.asList(
            "proguard-rules.pro",
            "project_config",
            "permission",
            "import",
            "java",
            "service",
            "broadcast",
            "local_library"
    ));

    private static final Set<String> PROTECTED_INTERNAL_NAMES = new HashSet<>(Arrays.asList(
            "file",
            "view",
            "logic",
            "library",
            "resource",
            "project",
            "compile_log"
    ));

    private static final Set<String> SENSITIVE_EXTENSIONS = new HashSet<>(Arrays.asList(
            ".jks", ".keystore", ".bks", ".p12", ".pfx", ".pem", ".key", ".der", ".crt"
    ));

    private static final Set<String> SENSITIVE_EXACT_NAMES = new HashSet<>(Arrays.asList(
            "secrets.xml",
            "google-services.json",
            "local.properties",
            ".env"
    ));

    private static final Set<String> BINARY_EXTENSIONS = new HashSet<>(Arrays.asList(
            ".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp", ".ico",
            ".ttf", ".otf", ".woff", ".woff2",
            ".mp3", ".ogg", ".wav", ".aac", ".mp4", ".webm",
            ".so", ".jar", ".dex", ".apk", ".aab", ".zip", ".pdf"
    ));

    private ProjectPathValidator() {
    }

    @NonNull
    public static String normalizeRelativePath(@NonNull String rawPath) {
        String p = rawPath.trim().replace('\\', '/');
        if (p.isEmpty() || p.indexOf('\0') >= 0) {
            throw new SecurityException("Empty or invalid file path");
        }
        if (p.startsWith("/") || (p.length() >= 2 && p.charAt(1) == ':')) {
            throw new SecurityException("Absolute paths are not allowed: " + p);
        }
        String[] segments = p.split("/", -1);
        for (String seg : segments) {
            if (seg.isEmpty() || ".".equals(seg) || "..".equals(seg)) {
                throw new SecurityException("Path traversal or empty segment is not allowed: " + p);
            }
        }
        return p;
    }

    @NonNull
    public static File resolveSafeFile(@NonNull File rootDir, @NonNull String rawRelativePath) {
        String normalized = normalizeRelativePath(rawRelativePath);
        File target = new File(rootDir, normalized);
        try {
            String canonicalRoot = rootDir.getCanonicalPath();
            String canonicalTarget = target.getCanonicalPath();
            if (!canonicalTarget.startsWith(canonicalRoot + File.separator)) {
                throw new SecurityException("Resolved path escapes project root: " + normalized);
            }
            return target;
        } catch (IOException e) {
            throw new SecurityException("Unable to canonicalize project path: " + normalized, e);
        }
    }

    public static boolean isSensitivePath(@NonNull String relativePath) {
        String p = relativePath.replace('\\', '/').toLowerCase(Locale.ROOT);
        String name = p;
        int slash = p.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < p.length()) {
            name = p.substring(slash + 1);
        }
        if (p.startsWith("keystore/") || p.contains("/keystore/")) {
            return true;
        }
        if (SENSITIVE_EXACT_NAMES.contains(name) || name.startsWith(".env.")) {
            return true;
        }
        if (name.startsWith("service-account") && name.endsWith(".json")) {
            return true;
        }
        for (String ext : SENSITIVE_EXTENSIONS) {
            if (name.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isProtectedInternalFile(@NonNull String relativePath) {
        String p = relativePath.replace('\\', '/');
        String lower = p.toLowerCase(Locale.ROOT);
        if (lower.startsWith("converted-vectors/")
                || lower.startsWith("files/library/")
                || lower.startsWith("files/native_libs/")) {
            return true;
        }
        return PROTECTED_INTERNAL_NAMES.contains(lower);
    }

    public static boolean isBinaryExtension(@NonNull String relativePath) {
        String lower = relativePath.toLowerCase(Locale.ROOT);
        for (String ext : BINARY_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isEditablePath(@NonNull String rawRelativePath) {
        String p;
        try {
            p = normalizeRelativePath(rawRelativePath);
        } catch (SecurityException e) {
            return false;
        }
        if (isSensitivePath(p) || isProtectedInternalFile(p) || isBinaryExtension(p)) {
            return false;
        }
        return p.startsWith("files/java/")
                || p.startsWith("files/resource/")
                || p.startsWith("files/assets/")
                || p.startsWith("files/broadcast/")
                || p.startsWith("files/service/")
                || p.startsWith("Injection/")
                || TOP_LEVEL_EDITABLE_CONFIGS.contains(p);
    }

    @NonNull
    public static String requireEditablePath(@NonNull String rawRelativePath) {
        String normalized = normalizeRelativePath(rawRelativePath);
        if (isSensitivePath(normalized)) {
            throw new SecurityException("Access to sensitive credential/secret file is blocked: " + normalized);
        }
        if (isProtectedInternalFile(normalized)) {
            throw new SecurityException("Direct raw edits to protected internal Sketchware file are blocked: " + normalized);
        }
        if (isBinaryExtension(normalized)) {
            throw new SecurityException("Binary files cannot be edited as source text: " + normalized);
        }
        if (!isEditablePath(normalized)) {
            throw new SecurityException("Path is outside allowed project source/resource roots: " + normalized);
        }
        return normalized;
    }

    public static boolean isReadableTextPath(@NonNull String rawRelativePath) {
        String p;
        try {
            p = normalizeRelativePath(rawRelativePath);
        } catch (SecurityException e) {
            return false;
        }
        return !isSensitivePath(p) && !isProtectedInternalFile(p) && !isBinaryExtension(p);
    }

    public static boolean isLikelyBinaryContent(@NonNull byte[] bytes) {
        int checkLen = Math.min(bytes.length, 4096);
        for (int i = 0; i < checkLen; i++) {
            if (bytes[i] == 0) {
                return true;
            }
        }
        return false;
    }

    @NonNull
    public static String decodeUtf8Safely(@NonNull byte[] bytes, @NonNull String path) {
        if (bytes.length > MAX_TEXT_FILE_BYTES) {
            throw new IllegalArgumentException("File exceeds " + (MAX_TEXT_FILE_BYTES / 1024) + " KB read limit: " + path);
        }
        if (isLikelyBinaryContent(bytes)) {
            throw new IllegalArgumentException("Binary file content cannot be inspected as text: " + path);
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
