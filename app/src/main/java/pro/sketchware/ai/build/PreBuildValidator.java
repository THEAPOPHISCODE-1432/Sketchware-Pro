package pro.sketchware.ai.build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import pro.sketchware.ai.context.JavaXmlSymbolInspector;
import pro.sketchware.ai.model.PreBuildReport;
import pro.sketchware.ai.model.ProjectContextSnapshot;
import pro.sketchware.ai.model.ProjectFileCategory;
import pro.sketchware.ai.model.ProjectFileEntry;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;

/**
 * Performs fast static pre-build validation across dependencies, manifest injections,
 * Android resource naming/XML well-formedness, and Java source delimiter integrity.
 */
public final class PreBuildValidator {

    private static final Pattern PACKAGE_NAME_REGEX =
            Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$");
    private static final Pattern ANDROID_RES_NAME_REGEX =
            Pattern.compile("^[a-z][a-z0-9_.]*$");
    private static final Pattern JAVA_PACKAGE_DECL_REGEX =
            Pattern.compile("(?m)^\\s*package\\s+([a-zA-Z0-9_.]+)\\s*;");
    private static final Pattern PERMISSION_REGEX =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_.]+$");

    private final ProjectContextScanner scanner;

    public PreBuildValidator() {
        this(new ProjectContextScanner());
    }

    public PreBuildValidator(@NonNull ProjectContextScanner scanner) {
        this.scanner = scanner;
    }

    @NonNull
    public PreBuildReport validate(@NonNull ProjectWorkspace workspace,
                                   @Nullable ProjectContextScanner.MetadataAdapter metadataAdapter) {
        ProjectContextSnapshot snapshot = scanner.scanWorkspace(workspace, metadataAdapter);
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int checkedCount = 0;

        // 1. Metadata & package validation
        String pkg = snapshot.getPackageName();
        if (pkg.isEmpty()) {
            warnings.add("Project package name metadata not loaded; verify project file before release build.");
        } else if (!PACKAGE_NAME_REGEX.matcher(pkg).matches()) {
            errors.add("Invalid project package name: '" + pkg + "'");
        }

        // 2. SDK sanity
        try {
            int minSdk = Integer.parseInt(snapshot.getMinSdk());
            int targetSdk = Integer.parseInt(snapshot.getTargetSdk());
            if (minSdk < 14 || minSdk > 37) {
                warnings.add("Unusual minSdkVersion: " + minSdk);
            }
            if (targetSdk < minSdk) {
                errors.add("targetSdk (" + targetSdk + ") is lower than minSdk (" + minSdk + ")");
            }
        } catch (NumberFormatException ignored) {
        }

        // 3. Permission format check
        for (String perm : snapshot.getPermissions()) {
            if (!PERMISSION_REGEX.matcher(perm).matches()) {
                errors.add("Invalid Android permission declaration: '" + perm + "'");
            }
        }

        // 4. Local libraries JSON check
        for (String lib : snapshot.getLibraries()) {
            if (lib.contains("..") || lib.contains("/") || lib.contains("\\")) {
                errors.add("Invalid local library identifier: '" + lib + "'");
            }
        }

        // 5. Inspect Java, XML, Resource filenames, and Manifest Injection JSONs
        for (ProjectFileEntry entry : snapshot.getFiles()) {
            String rel = entry.getRelativePath();
            if (!entry.isReadable()) {
                continue;
            }
            checkedCount++;

            if (entry.getCategory() == ProjectFileCategory.LAYOUT_XML
                    || entry.getCategory() == ProjectFileCategory.RESOURCE_XML) {
                validateResourceEntry(workspace, rel, errors);
            } else if (rel.startsWith("files/java/") && rel.endsWith(".java")) {
                validateJavaEntry(workspace, rel, pkg, errors, warnings);
            } else if (rel.startsWith("Injection/") && rel.endsWith(".json")) {
                validateJsonEntry(workspace, rel, errors);
            } else if ("local_library".equals(rel) || "permission".equals(rel)
                    || "java".equals(rel) || "service".equals(rel) || "broadcast".equals(rel)) {
                validateJsonArrayEntry(workspace, rel, errors);
            }
        }

        return new PreBuildReport(errors.isEmpty(), checkedCount, errors, warnings);
    }

    private void validateResourceEntry(ProjectWorkspace ws, String rel, List<String> errors) {
        String fileName = rel;
        int slash = rel.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < rel.length()) {
            fileName = rel.substring(slash + 1);
        }
        String lowerName = fileName.toLowerCase(Locale.ROOT);
        if (!ANDROID_RES_NAME_REGEX.matcher(fileName).matches()) {
            errors.add("AAPT2 resource name must use lowercase [a-z0-9_.] only: " + rel);
        }
        if (lowerName.endsWith(".xml")) {
            try {
                String xml = scanner.readFile(ws, rel);
                String xmlErr = JavaXmlSymbolInspector.validateXmlWellFormedness(rel, xml);
                if (xmlErr != null) {
                    errors.add(xmlErr);
                }
            } catch (Exception e) {
                errors.add("Cannot read resource XML " + rel + ": " + e.getMessage());
            }
        }
    }

    private void validateJavaEntry(ProjectWorkspace ws,
                                   String rel,
                                   String projectPackage,
                                   List<String> errors,
                                   List<String> warnings) {
        try {
            String src = scanner.readFile(ws, rel);
            String syntaxErr = JavaXmlSymbolInspector.validateJavaDelimiters(rel, src);
            if (syntaxErr != null) {
                errors.add(syntaxErr);
            }
            if ("files/java/MainActivity.java".equals(rel) && !projectPackage.isEmpty()) {
                Matcher m = JAVA_PACKAGE_DECL_REGEX.matcher(src);
                if (m.find() && !projectPackage.equals(m.group(1))) {
                    errors.add("files/java/MainActivity.java package '" + m.group(1)
                            + "' does not match project package '" + projectPackage + "'");
                }
            } else if (!src.contains("package ") && !src.trim().isEmpty()) {
                warnings.add("Missing package declaration in " + rel);
            }
        } catch (Exception e) {
            errors.add("Cannot read Java source " + rel + ": " + e.getMessage());
        }
    }

    private void validateJsonEntry(ProjectWorkspace ws, String rel, List<String> errors) {
        try {
            String json = scanner.readFile(ws, rel);
            String err = JavaXmlSymbolInspector.validateJsonSyntax(rel, json);
            if (err != null) {
                errors.add(err);
            }
        } catch (Exception e) {
            errors.add("Cannot read JSON config " + rel + ": " + e.getMessage());
        }
    }

    private void validateJsonArrayEntry(ProjectWorkspace ws, String rel, List<String> errors) {
        try {
            String raw = scanner.readFile(ws, rel).trim();
            if (raw.isEmpty()) return;
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonArray()) {
                errors.add(rel + " must contain a JSON array");
            }
        } catch (Exception e) {
            errors.add("Invalid JSON array in " + rel + ": " + e.getMessage());
        }
    }
}
