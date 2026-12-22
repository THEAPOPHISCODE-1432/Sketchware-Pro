package pro.sketchware.ai.context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import pro.sketchware.ai.model.FileChangeProposal;
import pro.sketchware.ai.model.ProjectSymbolInfo;

/**
 * Pure-Java structural inspector and post-edit validator for Java/Kotlin sources, Android XML,
 * and JSON configuration files.
 */
public final class JavaXmlSymbolInspector {

    private static final Pattern PACKAGE_PATTERN = Pattern.compile("(?m)^\\s*package\\s+([a-zA-Z0-9_.]+)\\s*;?");
    private static final Pattern TYPE_PATTERN = Pattern.compile(
            "(?m)^\\s*(?:(?:public|protected|private|abstract|final|static|sealed|open|data)\\s+)*"
                    + "(?:class|interface|enum|record)\\s+([A-Za-z_][A-Za-z0-9_]*)");
    private static final Pattern METHOD_PATTERN = Pattern.compile(
            "(?m)^\\s*(?:public|protected|private|static|final|synchronized|abstract|override|fun)\\s+"
                    + "(?:[A-Za-z0-9_<>,?\\[\\].]+\\s+)+([A-Za-z_][A-Za-z0-9_]*)\\s*\\(([^)]*)\\)");

    private JavaXmlSymbolInspector() {
    }

    @NonNull
    public static ProjectSymbolInfo inspectFile(@NonNull String relativePath, @NonNull String content) {
        String lower = relativePath.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".xml")) {
            return inspectXml(relativePath, content);
        }
        if (lower.endsWith(".java") || lower.endsWith(".kt")) {
            return inspectJava(relativePath, content);
        }
        return new ProjectSymbolInfo(relativePath, "", List.of(), List.of(), List.of());
    }

    @NonNull
    public static ProjectSymbolInfo inspectJava(@NonNull String relativePath, @NonNull String source) {
        String pkg = "";
        Matcher pkgMatcher = PACKAGE_PATTERN.matcher(source);
        if (pkgMatcher.find()) {
            pkg = pkgMatcher.group(1);
        }

        Set<String> classes = new LinkedHashSet<>();
        Matcher typeMatcher = TYPE_PATTERN.matcher(source);
        while (typeMatcher.find()) {
            classes.add(typeMatcher.group(1));
        }

        Set<String> methods = new LinkedHashSet<>();
        Matcher methodMatcher = METHOD_PATTERN.matcher(source);
        while (methodMatcher.find()) {
            String name = methodMatcher.group(1);
            if (!"if".equals(name) && !"for".equals(name) && !"while".equals(name)
                    && !"switch".equals(name) && !"catch".equals(name)) {
                String params = methodMatcher.group(2).trim().replaceAll("\\s+", " ");
                if (params.length() > 32) {
                    params = params.substring(0, 32) + "...";
                }
                methods.add(name + "(" + params + ")");
            }
        }
        return new ProjectSymbolInfo(
                relativePath,
                pkg,
                new ArrayList<>(classes),
                new ArrayList<>(methods),
                List.of()
        );
    }

    @NonNull
    public static ProjectSymbolInfo inspectXml(@NonNull String relativePath, @NonNull String xml) {
        String rootTag = "";
        Set<String> viewIds = new LinkedHashSet<>();
        try {
            Document doc = parseXmlDocument(xml);
            Element root = doc.getDocumentElement();
            if (root != null) {
                rootTag = root.getTagName();
                collectXmlIds(root, viewIds);
            }
        } catch (Exception ignored) {
        }
        return new ProjectSymbolInfo(
                relativePath,
                rootTag,
                List.of(),
                List.of(),
                new ArrayList<>(viewIds)
        );
    }

    @Nullable
    public static String validateJavaDelimiters(@NonNull String relativePath, @NonNull String source) {
        if (source.trim().isEmpty()) {
            return relativePath + ": Java file is empty";
        }
        Deque<Character> stack = new ArrayDeque<>();
        Deque<Integer> lineStack = new ArrayDeque<>();

        int n = source.length();
        int line = 1;
        boolean inLineComment = false;
        boolean inBlockComment = false;
        boolean inString = false;
        boolean inChar = false;

        for (int i = 0; i < n; i++) {
            char c = source.charAt(i);
            char next = i + 1 < n ? source.charAt(i + 1) : '\0';

            if (c == '\n') {
                line++;
                inLineComment = false;
                continue;
            }
            if (inLineComment) {
                continue;
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false;
                    i++;
                }
                continue;
            }
            if (inString) {
                if (c == '\\' && i + 1 < n) {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (inChar) {
                if (c == '\\' && i + 1 < n) {
                    i++;
                } else if (c == '\'') {
                    inChar = false;
                }
                continue;
            }

            if (c == '/' && next == '/') {
                inLineComment = true;
                i++;
                continue;
            }
            if (c == '/' && next == '*') {
                inBlockComment = true;
                i++;
                continue;
            }
            if (c == '"') {
                inString = true;
                continue;
            }
            if (c == '\'') {
                inChar = true;
                continue;
            }

            if (c == '{' || c == '(' || c == '[') {
                stack.push(c);
                lineStack.push(line);
            } else if (c == '}' || c == ')' || c == ']') {
                if (stack.isEmpty()) {
                    return relativePath + ": Unexpected '" + c + "' at line " + line;
                }
                char open = stack.pop();
                lineStack.pop();
                if ((c == '}' && open != '{') || (c == ')' && open != '(') || (c == ']' && open != '[')) {
                    return relativePath + ": Mismatched '" + open + "' closed with '" + c + "' at line " + line;
                }
            }
        }

        if (inBlockComment) {
            return relativePath + ": Unclosed block comment /* ... */";
        }
        if (inString) {
            return relativePath + ": Unclosed string literal";
        }
        if (!stack.isEmpty()) {
            return relativePath + ": Unclosed '" + stack.peek() + "' opened at line " + lineStack.peek();
        }
        return null;
    }

    @Nullable
    public static String validateXmlWellFormedness(@NonNull String relativePath, @NonNull String xml) {
        if (xml.trim().isEmpty()) {
            return relativePath + ": XML file is empty";
        }
        try {
            Document doc = parseXmlDocument(xml);
            if (doc.getDocumentElement() == null) {
                return relativePath + ": Missing XML root element";
            }
            return null;
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            return relativePath + ": Invalid XML - " + msg;
        }
    }

    @Nullable
    public static String validateJsonSyntax(@NonNull String relativePath, @NonNull String json) {
        if (json.trim().isEmpty()) {
            return relativePath + ": JSON file is empty";
        }
        try {
            JsonParser.parseString(json);
            return null;
        } catch (JsonSyntaxException e) {
            return relativePath + ": Invalid JSON - " + e.getMessage();
        }
    }

    @NonNull
    public static List<String> validateAppliedProposals(@NonNull List<FileChangeProposal> applied) {
        List<String> issues = new ArrayList<>();
        for (FileChangeProposal proposal : applied) {
            if (proposal.getAction() == FileChangeProposal.Action.DELETE) {
                continue;
            }
            String path = proposal.getAction() == FileChangeProposal.Action.RENAME
                    ? proposal.getTargetRelativePath()
                    : proposal.getRelativePath();
            String content = proposal.getAction() == FileChangeProposal.Action.RENAME
                    ? (!proposal.getProposedContent().isEmpty() ? proposal.getProposedContent() : proposal.getOriginalContent())
                    : proposal.getProposedContent();

            String lower = path.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".xml")) {
                String err = validateXmlWellFormedness(path, content);
                if (err != null) issues.add(err);
            } else if (lower.endsWith(".java")) {
                String err = validateJavaDelimiters(path, content);
                if (err != null) issues.add(err);
            } else if (lower.endsWith(".json")) {
                String err = validateJsonSyntax(path, content);
                if (err != null) issues.add(err);
            }
        }
        return issues;
    }

    private static Document parseXmlDocument(@NonNull String xml) throws Exception {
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

    private static void collectXmlIds(Element element, Set<String> outIds) {
        NamedNodeMap attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String nodeName = attr.getNodeName();
            if ("android:id".equals(nodeName) || "id".equals(nodeName)) {
                String val = attr.getNodeValue();
                if (val != null) {
                    if (val.startsWith("@+id/")) {
                        outIds.add(val.substring(5));
                    } else if (val.startsWith("@id/")) {
                        outIds.add(val.substring(4));
                    }
                }
            }
        }
        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element childEl) {
                collectXmlIds(childEl, outIds);
            }
        }
    }
}
