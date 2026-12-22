package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Extracted structural outline (classes, methods, or XML root & view IDs) for a project file.
 */
public final class ProjectSymbolInfo {

    private final String relativePath;
    private final String packageOrRootTag;
    private final List<String> classNames;
    private final List<String> methodSignatures;
    private final List<String> xmlViewIds;

    public ProjectSymbolInfo(@NonNull String relativePath,
                             @NonNull String packageOrRootTag,
                             @NonNull List<String> classNames,
                             @NonNull List<String> methodSignatures,
                             @NonNull List<String> xmlViewIds) {
        this.relativePath = relativePath;
        this.packageOrRootTag = packageOrRootTag;
        this.classNames = Collections.unmodifiableList(new ArrayList<>(classNames));
        this.methodSignatures = Collections.unmodifiableList(new ArrayList<>(methodSignatures));
        this.xmlViewIds = Collections.unmodifiableList(new ArrayList<>(xmlViewIds));
    }

    @NonNull
    public String getRelativePath() {
        return relativePath;
    }

    @NonNull
    public String getPackageOrRootTag() {
        return packageOrRootTag;
    }

    @NonNull
    public List<String> getClassNames() {
        return classNames;
    }

    @NonNull
    public List<String> getMethodSignatures() {
        return methodSignatures;
    }

    @NonNull
    public List<String> getXmlViewIds() {
        return xmlViewIds;
    }

    @NonNull
    public String toCompactSummary() {
        StringBuilder sb = new StringBuilder();
        if (!packageOrRootTag.isEmpty()) {
            sb.append(packageOrRootTag);
        }
        if (!classNames.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("Classes: ").append(String.join(", ", classNames));
        }
        if (!methodSignatures.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("Methods (").append(methodSignatures.size()).append("): ")
                    .append(String.join(", ", methodSignatures.subList(0, Math.min(6, methodSignatures.size()))));
        }
        if (!xmlViewIds.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("IDs (").append(xmlViewIds.size()).append("): ")
                    .append(String.join(", ", xmlViewIds.subList(0, Math.min(8, xmlViewIds.size()))));
        }
        return sb.toString();
    }
}
