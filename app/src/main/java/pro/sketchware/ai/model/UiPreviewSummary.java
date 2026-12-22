package pro.sketchware.ai.model;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Result of parsing an Android layout XML tree into an inspectable hierarchy and color palette.
 */
public final class UiPreviewSummary {

    public static final class UiTreeNode {
        private final String tag;
        private final String shortTag;
        private final String viewId;
        private final String width;
        private final String height;
        private final String detail;
        private final int depth;

        public UiTreeNode(@NonNull String tag,
                          @NonNull String shortTag,
                          @NonNull String viewId,
                          @NonNull String width,
                          @NonNull String height,
                          @NonNull String detail,
                          int depth) {
            this.tag = tag;
            this.shortTag = shortTag;
            this.viewId = viewId;
            this.width = width;
            this.height = height;
            this.detail = detail;
            this.depth = depth;
        }

        public String getTag() {
            return tag;
        }

        public String getShortTag() {
            return shortTag;
        }

        public String getViewId() {
            return viewId;
        }

        public String getWidth() {
            return width;
        }

        public String getHeight() {
            return height;
        }

        public String getDetail() {
            return detail;
        }

        public int getDepth() {
            return depth;
        }
    }

    public static final class ColorSwatch {
        private final String name;
        private final String hex;
        private final int colorInt;

        public ColorSwatch(@NonNull String name, @NonNull String hex, int colorInt) {
            this.name = name;
            this.hex = hex;
            this.colorInt = colorInt;
        }

        public String getName() {
            return name;
        }

        public String getHex() {
            return hex;
        }

        public int getColorInt() {
            return colorInt;
        }
    }

    private final boolean validXml;
    private final String validationMessage;
    private final String rootTag;
    private final int totalViews;
    private final int maxDepth;
    private final boolean usesMaterialComponents;
    private final List<UiTreeNode> nodes;
    private final List<String> viewIds;
    private final List<ColorSwatch> palette;

    public UiPreviewSummary(boolean validXml,
                            @NonNull String validationMessage,
                            @NonNull String rootTag,
                            int totalViews,
                            int maxDepth,
                            boolean usesMaterialComponents,
                            @NonNull List<UiTreeNode> nodes,
                            @NonNull List<String> viewIds,
                            @NonNull List<ColorSwatch> palette) {
        this.validXml = validXml;
        this.validationMessage = validationMessage;
        this.rootTag = rootTag;
        this.totalViews = totalViews;
        this.maxDepth = maxDepth;
        this.usesMaterialComponents = usesMaterialComponents;
        this.nodes = Collections.unmodifiableList(new ArrayList<>(nodes));
        this.viewIds = Collections.unmodifiableList(new ArrayList<>(viewIds));
        this.palette = Collections.unmodifiableList(new ArrayList<>(palette));
    }

    public boolean isValidXml() {
        return validXml;
    }

    public String getValidationMessage() {
        return validationMessage;
    }

    public String getRootTag() {
        return rootTag;
    }

    public int getTotalViews() {
        return totalViews;
    }

    public int getMaxDepth() {
        return maxDepth;
    }

    public boolean isUsesMaterialComponents() {
        return usesMaterialComponents;
    }

    public List<UiTreeNode> getNodes() {
        return nodes;
    }

    public List<String> getViewIds() {
        return viewIds;
    }

    public List<ColorSwatch> getPalette() {
        return palette;
    }
}
