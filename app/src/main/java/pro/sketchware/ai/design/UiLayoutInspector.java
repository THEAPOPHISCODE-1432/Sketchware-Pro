package pro.sketchware.ai.design;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import pro.sketchware.ai.context.JavaXmlSymbolInspector;
import pro.sketchware.ai.model.UiPreviewSummary;

/**
 * Pure-Java analyzer that converts Android layout XML and resource XMLs into an inspectable
 * widget hierarchy, Material 3 readiness summary, and extracted color palette swatches.
 */
public final class UiLayoutInspector {

    private static final Pattern COLOR_TAG_PATTERN = Pattern.compile(
            "<color\\s+name=\"([A-Za-z0-9_]+)\"\\s*>\\s*(#[0-9A-Fa-f]{6,8})\\s*</color>");
    private static final Pattern HEX_LITERAL_PATTERN = Pattern.compile(
            "\"(#[0-9A-Fa-f]{6,8})\"");

    private UiLayoutInspector() {
    }

    @NonNull
    public static UiPreviewSummary inspectLayout(@NonNull String layoutXml,
                                                 @Nullable String colorsXml) {
        List<UiPreviewSummary.ColorSwatch> palette = extractPalette(layoutXml, colorsXml);

        String err = JavaXmlSymbolInspector.validateXmlWellFormedness("layout.xml", layoutXml);
        if (err != null) {
            return new UiPreviewSummary(
                    false, err, "", 0, 0, false,
                    List.of(), List.of(), palette
            );
        }

        try {
            Document doc = parseXml(layoutXml);
            Element root = doc.getDocumentElement();
            if (root == null) {
                return new UiPreviewSummary(
                        false, "Missing root element", "", 0, 0, false,
                        List.of(), List.of(), palette
                );
            }

            List<UiPreviewSummary.UiTreeNode> nodes = new ArrayList<>();
            Set<String> viewIds = new LinkedHashSet<>();
            int[] maxDepth = new int[]{0};
            boolean[] usesM3 = new boolean[]{false};

            walkNode(root, 0, nodes, viewIds, maxDepth, usesM3);

            return new UiPreviewSummary(
                    true,
                    "Valid XML layout (" + nodes.size() + " view(s), depth " + (maxDepth[0] + 1) + ")",
                    root.getTagName(),
                    nodes.size(),
                    maxDepth[0] + 1,
                    usesM3[0],
                    nodes,
                    new ArrayList<>(viewIds),
                    palette
            );
        } catch (Exception e) {
            return new UiPreviewSummary(
                    false,
                    e.getMessage() != null ? e.getMessage() : "Unable to parse XML",
                    "",
                    0,
                    0,
                    false,
                    List.of(),
                    List.of(),
                    palette
            );
        }
    }

    @NonNull
    public static List<UiPreviewSummary.ColorSwatch> extractPalette(@Nullable String layoutXml,
                                                                  @Nullable String colorsXml) {
        Map<String, UiPreviewSummary.ColorSwatch> map = new LinkedHashMap<>();

        if (colorsXml != null && !colorsXml.isEmpty()) {
            Matcher m = COLOR_TAG_PATTERN.matcher(colorsXml);
            while (m.find()) {
                String name = m.group(1);
                String hex = m.group(2).toUpperCase(Locale.ROOT);
                Integer argb = tryParseHexArgb(hex);
                if (argb != null) {
                    map.putIfAbsent(name + ":" + hex,
                            new UiPreviewSummary.ColorSwatch(name, hex, argb));
                }
            }
        }

        if (layoutXml != null && !layoutXml.isEmpty()) {
            Matcher m = HEX_LITERAL_PATTERN.matcher(layoutXml);
            int idx = 1;
            while (m.find() && map.size() < 16) {
                String hex = m.group(1).toUpperCase(Locale.ROOT);
                Integer argb = tryParseHexArgb(hex);
                if (argb != null) {
                    boolean alreadyHasHex = false;
                    for (UiPreviewSummary.ColorSwatch s : map.values()) {
                        if (s.getHex().equals(hex)) {
                            alreadyHasHex = true;
                            break;
                        }
                    }
                    if (!alreadyHasHex) {
                        map.put("inline_" + idx,
                                new UiPreviewSummary.ColorSwatch("color_" + idx, hex, argb));
                        idx++;
                    }
                }
            }
        }

        return new ArrayList<>(map.values());
    }

    @Nullable
    public static Integer tryParseHexArgb(@NonNull String rawHex) {
        String s = rawHex.trim();
        if (!s.startsWith("#")) return null;
        String hex = s.substring(1);
        try {
            if (hex.length() == 6) {
                long rgb = Long.parseLong(hex, 16);
                return (int) (0xFF000000L | rgb);
            }
            if (hex.length() == 8) {
                long argb = Long.parseLong(hex, 16);
                return (int) argb;
            }
            return null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void walkNode(Element el,
                                 int depth,
                                 List<UiPreviewSummary.UiTreeNode> outNodes,
                                 Set<String> outIds,
                                 int[] maxDepth,
                                 boolean[] usesM3) {
        if (depth > maxDepth[0]) {
            maxDepth[0] = depth;
        }
        String tag = el.getTagName();
        int dot = tag.lastIndexOf('.');
        String shortTag = dot >= 0 && dot + 1 < tag.length() ? tag.substring(dot + 1) : tag;

        if (tag.startsWith("com.google.android.material.")
                || tag.contains("androidx.constraintlayout")
                || tag.contains("androidx.recyclerview")) {
            usesM3[0] = true;
        }

        String rawId = attr(el, "android:id");
        String cleanId = "";
        if (rawId.startsWith("@+id/")) {
            cleanId = rawId.substring(5);
        } else if (rawId.startsWith("@id/")) {
            cleanId = rawId.substring(4);
        } else {
            cleanId = rawId;
        }
        if (!cleanId.isEmpty()) {
            outIds.add(cleanId);
        }

        String width = simplifyDimen(attr(el, "android:layout_width"));
        String height = simplifyDimen(attr(el, "android:layout_height"));

        StringBuilder detail = new StringBuilder();
        String orientation = attr(el, "android:orientation");
        if (!orientation.isEmpty()) detail.append(orientation);
        String text = attr(el, "android:text");
        if (text.isEmpty()) text = attr(el, "android:hint");
        if (text.isEmpty()) text = attr(el, "app:title");
        if (!text.isEmpty()) {
            if (detail.length() > 0) detail.append(" · ");
            detail.append('"').append(text.length() > 28 ? text.substring(0, 28) + "..." : text).append('"');
        }

        outNodes.add(new UiPreviewSummary.UiTreeNode(
                tag, shortTag, cleanId, width, height, detail.toString(), depth
        ));

        NodeList children = el.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element childEl) {
                walkNode(childEl, depth + 1, outNodes, outIds, maxDepth, usesM3);
            }
        }
    }

    private static String attr(Element el, String name) {
        String val = el.getAttribute(name);
        return val != null ? val.trim() : "";
    }

    private static String simplifyDimen(String raw) {
        if ("match_parent".equals(raw)) return "match";
        if ("wrap_content".equals(raw)) return "wrap";
        return raw;
    }

    private static Document parseXml(@NonNull String xml) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        trySetFeature(dbf, XMLConstants.FEATURE_SECURE_PROCESSING, true);
        trySetFeature(dbf, "http://apache.org/xml/features/disallow-doctype-decl", true);
        trySetFeature(dbf, "http://xml.org/sax/features/external-general-entities", false);
        trySetFeature(dbf, "http://xml.org/sax/features/external-parameter-entities", false);
        dbf.setXIncludeAware(false);
        dbf.setExpandEntityReferences(false);
        DocumentBuilder builder = dbf.newDocumentBuilder();
        builder.setErrorHandler(null);
        return builder.parse(new InputSource(new StringReader(xml)));
    }

    private static void trySetFeature(DocumentBuilderFactory dbf, String name, boolean value) {
        try {
            dbf.setFeature(name, value);
        } catch (ParserConfigurationException ignored) {
        }
    }
}
