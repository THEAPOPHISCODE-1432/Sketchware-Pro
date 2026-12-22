package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

/**
 * Single source code search match inside a Sketchware project file.
 */
public final class CodeSearchMatch {

    private final String relativePath;
    private final int lineNumber;
    private final String linePreview;

    public CodeSearchMatch(@NonNull String relativePath,
                           int lineNumber,
                           @NonNull String linePreview) {
        this.relativePath = relativePath;
        this.lineNumber = lineNumber;
        this.linePreview = linePreview;
    }

    @NonNull
    public String getRelativePath() {
        return relativePath;
    }

    public int getLineNumber() {
        return lineNumber;
    }

    @NonNull
    public String getLinePreview() {
        return linePreview;
    }
}
