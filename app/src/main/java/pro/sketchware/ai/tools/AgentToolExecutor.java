package pro.sketchware.ai.tools;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import mod.jbk.diagnostic.CompileErrorSaver;
import pro.sketchware.ai.build.PreBuildValidator;
import pro.sketchware.ai.debug.LogDiagnosticAnalyzer;
import pro.sketchware.ai.mcp.McpConnectionManager;
import pro.sketchware.ai.model.AiToolDefinition;
import pro.sketchware.ai.model.CodeSearchMatch;
import pro.sketchware.ai.model.DiagnosticFinding;
import pro.sketchware.ai.model.DiagnosticReport;
import pro.sketchware.ai.model.McpToolExecutionResult;
import pro.sketchware.ai.model.McpToolInfo;
import pro.sketchware.ai.model.PreBuildReport;
import pro.sketchware.ai.model.ProjectContextSnapshot;
import pro.sketchware.ai.model.ProjectFileCategory;
import pro.sketchware.ai.model.ProjectFileEntry;
import pro.sketchware.ai.model.ProjectSymbolInfo;
import pro.sketchware.ai.project.ProjectContextScanner;
import pro.sketchware.ai.project.ProjectWorkspace;

/**
 * Extensible AI tool registry & sandboxed executor exposing local non-secret Project Tools
 * and connected remote MCP tools with mandatory approval gating for sensitive/external calls.
 */
public final class AgentToolExecutor {

    public enum ApprovalPolicy {
        READ_ONLY_SAFE,
        REQUIRE_USER_APPROVAL
    }

    public static final class RegisteredTool {
        public final AiToolDefinition definition;
        public final ApprovalPolicy approvalPolicy;
        @Nullable
        public final McpToolInfo mcpBinding;

        public RegisteredTool(@NonNull AiToolDefinition definition,
                              @NonNull ApprovalPolicy approvalPolicy,
                              @Nullable McpToolInfo mcpBinding) {
            this.definition = definition;
            this.approvalPolicy = approvalPolicy;
            this.mcpBinding = mcpBinding;
        }
    }

    public interface CompileLogSource {
        @Nullable
        String readCompileLog(@NonNull String projectId);
    }

    private final ProjectContextScanner scanner;
    private final McpConnectionManager mcpManager;
    private final PreBuildValidator preBuildValidator;
    private final LogDiagnosticAnalyzer diagnosticAnalyzer;
    private final CompileLogSource compileLogSource;

    public AgentToolExecutor() {
        this(new ProjectContextScanner(), McpConnectionManager.getInstance());
    }

    public AgentToolExecutor(@NonNull ProjectContextScanner scanner,
                             @NonNull McpConnectionManager mcpManager) {
        this(scanner, mcpManager, new PreBuildValidator(scanner),
                new LogDiagnosticAnalyzer(scanner, new PreBuildValidator(scanner)),
                projectId -> new CompileErrorSaver(projectId).getLogsFromFile());
    }

    public AgentToolExecutor(@NonNull ProjectContextScanner scanner,
                             @NonNull McpConnectionManager mcpManager,
                             @NonNull PreBuildValidator preBuildValidator,
                             @NonNull LogDiagnosticAnalyzer diagnosticAnalyzer,
                             @NonNull CompileLogSource compileLogSource) {
        this.scanner = scanner;
        this.mcpManager = mcpManager;
        this.preBuildValidator = preBuildValidator;
        this.diagnosticAnalyzer = diagnosticAnalyzer;
        this.compileLogSource = compileLogSource;
    }

    @NonNull
    public Map<String, RegisteredTool> buildRegistry(boolean includeConnectedMcpTools) {
        Map<String, RegisteredTool> tools = new LinkedHashMap<>();
        registerBuiltin(tools, new AiToolDefinition(
                "list_project_files",
                "List editable source, layout, resource, and config files in the active Sketchware project.",
                "{\"type\":\"object\",\"properties\":{\"category\":{\"type\":\"string\"}}}"
        ));
        registerBuiltin(tools, new AiToolDefinition(
                "read_project_file",
                "Read non-secret text contents of a project file using its relative path.",
                "{\"type\":\"object\",\"properties\":{\"path\":{\"type\":\"string\"}},\"required\":[\"path\"]}"
        ));
        registerBuiltin(tools, new AiToolDefinition(
                "search_project_code",
                "Search non-secret project files for an identifier or text snippet.",
                "{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"string\"}},\"required\":[\"query\"]}"
        ));
        registerBuiltin(tools, new AiToolDefinition(
                "read_project_symbols",
                "Inspect Java packages/classes/methods and XML layout view IDs across project files.",
                "{\"type\":\"object\",\"properties\":{}}"
        ));
        registerBuiltin(tools, new AiToolDefinition(
                "inspect_project_dependencies",
                "Read project SDK versions, permissions, imports, and configured local libraries.",
                "{\"type\":\"object\",\"properties\":{}}"
        ));
        registerBuiltin(tools, new AiToolDefinition(
                "validate_project",
                "Run static pre-build validation on metadata, SDK levels, permissions, XML resources, Java syntax, and JSON configs.",
                "{\"type\":\"object\",\"properties\":{}}"
        ));
        registerBuiltin(tools, new AiToolDefinition(
                "inspect_compile_diagnostics",
                "Analyze latest Sketchware compile errors, runtime traces, and static manifest/resource checks into structured diagnostics.",
                "{\"type\":\"object\",\"properties\":{\"rawLog\":{\"type\":\"string\"}}}"
        ));

        if (includeConnectedMcpTools) {
            for (McpToolInfo mcpTool : mcpManager.listAllConnectedTools()) {
                String exposedName = sanitizeMcpToolName(mcpTool.getServerId(), mcpTool.getName());
                tools.put(exposedName, new RegisteredTool(
                        new AiToolDefinition(
                                exposedName,
                                "[MCP: " + mcpTool.getServerName() + "] " + mcpTool.getDescription(),
                                mcpTool.getInputSchemaJson()
                        ),
                        ApprovalPolicy.REQUIRE_USER_APPROVAL,
                        mcpTool
                ));
            }
        }
        return tools;
    }

    @NonNull
    public List<AiToolDefinition> listOpenAiDefinitions(boolean includeConnectedMcpTools) {
        List<AiToolDefinition> defs = new ArrayList<>();
        for (RegisteredTool tool : buildRegistry(includeConnectedMcpTools).values()) {
            defs.add(tool.definition);
        }
        return defs;
    }

    @NonNull
    public String executeTool(@NonNull String toolName,
                              @NonNull String argumentsJson,
                              @Nullable ProjectWorkspace workspace,
                              @Nullable ProjectContextScanner.MetadataAdapter metadataAdapter,
                              boolean explicitUserApprovalGranted) {
        Map<String, RegisteredTool> registry = buildRegistry(true);
        RegisteredTool tool = registry.get(toolName);
        if (tool == null) {
            return errorJson("Unknown or disconnected tool: " + toolName);
        }
        if (tool.approvalPolicy == ApprovalPolicy.REQUIRE_USER_APPROVAL && !explicitUserApprovalGranted) {
            throw new SecurityException("Explicit user approval is required before executing tool: " + toolName);
        }

        JsonObject args = parseArgsObject(argumentsJson);
        if (tool.mcpBinding != null) {
            McpToolExecutionResult mcpRes = mcpManager.executeToolWithApproval(
                    tool.mcpBinding.getServerId(),
                    tool.mcpBinding.getName(),
                    args,
                    explicitUserApprovalGranted
            );
            JsonObject out = new JsonObject();
            out.addProperty("success", mcpRes.isOverallSuccess());
            out.addProperty("output", mcpRes.getTextOutput());
            return out.toString();
        }

        if (workspace == null) {
            return errorJson("No active Sketchware project workspace selected.");
        }

        return switch (toolName) {
            case "list_project_files" -> handleListFiles(workspace, metadataAdapter, args);
            case "read_project_file" -> handleReadFile(workspace, args);
            case "search_project_code" -> handleSearchCode(workspace, args);
            case "read_project_symbols" -> handleReadSymbols(workspace);
            case "inspect_project_dependencies" -> handleInspectDeps(workspace, metadataAdapter);
            case "validate_project" -> handleValidateProject(workspace, metadataAdapter);
            case "inspect_compile_diagnostics" -> handleInspectDiagnostics(workspace, metadataAdapter, args);
            default -> errorJson("Unsupported tool: " + toolName);
        };
    }

    private String handleListFiles(ProjectWorkspace ws,
                                   @Nullable ProjectContextScanner.MetadataAdapter meta,
                                   JsonObject args) {
        ProjectContextSnapshot snap = scanner.scanWorkspace(ws, meta);
        String catFilter = optString(args, "category").toUpperCase();
        JsonArray filesArr = new JsonArray();
        for (ProjectFileEntry e : snap.getFiles()) {
            if (!catFilter.isEmpty() && !e.getCategory().name().equals(catFilter)) {
                continue;
            }
            JsonObject fObj = new JsonObject();
            fObj.addProperty("path", e.getRelativePath());
            fObj.addProperty("category", e.getCategory().name());
            fObj.addProperty("editable", e.isEditable());
            fObj.addProperty("sizeBytes", e.getSizeBytes());
            filesArr.add(fObj);
        }
        JsonObject res = new JsonObject();
        res.addProperty("projectId", snap.getProjectId());
        res.addProperty("excludedSensitiveCount", snap.getExcludedSensitivePaths().size());
        res.add("files", filesArr);
        return res.toString();
    }

    private String handleReadFile(ProjectWorkspace ws, JsonObject args) {
        String path = optString(args, "path");
        if (path.isEmpty()) {
            return errorJson("Missing required 'path' argument");
        }
        try {
            String content = scanner.readFile(ws, path);
            JsonObject res = new JsonObject();
            res.addProperty("path", path);
            res.addProperty("content", content);
            return res.toString();
        } catch (Exception e) {
            return errorJson(e.getMessage() != null ? e.getMessage() : "Unable to read file");
        }
    }

    private String handleSearchCode(ProjectWorkspace ws, JsonObject args) {
        String query = optString(args, "query");
        if (query.isEmpty()) {
            return errorJson("Missing required 'query' argument");
        }
        List<CodeSearchMatch> matches = scanner.searchSourceCode(ws, query, false, 40);
        JsonArray arr = new JsonArray();
        for (CodeSearchMatch m : matches) {
            JsonObject item = new JsonObject();
            item.addProperty("path", m.getRelativePath());
            item.addProperty("line", m.getLineNumber());
            item.addProperty("preview", m.getLinePreview());
            arr.add(item);
        }
        JsonObject res = new JsonObject();
        res.addProperty("matchCount", matches.size());
        res.add("matches", arr);
        return res.toString();
    }

    private String handleReadSymbols(ProjectWorkspace ws) {
        List<ProjectSymbolInfo> symbols = scanner.extractSymbols(ws, (ProjectFileCategory) null);
        JsonArray arr = new JsonArray();
        for (ProjectSymbolInfo sym : symbols) {
            JsonObject obj = new JsonObject();
            obj.addProperty("path", sym.getRelativePath());
            obj.addProperty("summary", sym.toCompactSummary());
            arr.add(obj);
        }
        JsonObject res = new JsonObject();
        res.add("symbols", arr);
        return res.toString();
    }

    private String handleInspectDeps(ProjectWorkspace ws,
                                     @Nullable ProjectContextScanner.MetadataAdapter meta) {
        ProjectContextSnapshot snap = scanner.scanWorkspace(ws, meta);
        JsonObject res = new JsonObject();
        res.addProperty("packageName", snap.getPackageName());
        res.addProperty("minSdk", snap.getMinSdk());
        res.addProperty("targetSdk", snap.getTargetSdk());
        res.addProperty("viewBinding", snap.isViewBindingEnabled());
        res.addProperty("permissions", String.join(", ", snap.getPermissions()));
        res.addProperty("libraries", String.join(", ", snap.getLibraries()));
        res.addProperty("activities", String.join(", ", snap.getActivities()));
        return res.toString();
    }

    private String handleValidateProject(ProjectWorkspace ws,
                                         @Nullable ProjectContextScanner.MetadataAdapter meta) {
        PreBuildReport report = preBuildValidator.validate(ws, meta);
        JsonObject res = new JsonObject();
        res.addProperty("passed", report.isPassed());
        res.addProperty("checkedFilesCount", report.getCheckedFilesCount());
        JsonArray errs = new JsonArray();
        for (String e : report.getErrors()) errs.add(e);
        JsonArray warns = new JsonArray();
        for (String w : report.getWarnings()) warns.add(w);
        res.add("errors", errs);
        res.add("warnings", warns);
        return res.toString();
    }

    private String handleInspectDiagnostics(ProjectWorkspace ws,
                                            @Nullable ProjectContextScanner.MetadataAdapter meta,
                                            JsonObject args) {
        String rawLog = optString(args, "rawLog");
        String sourceLabel = "Pasted / Tool Diagnostic Log";
        if (rawLog.isEmpty()) {
            String saved = compileLogSource.readCompileLog(ws.getProjectId());
            rawLog = saved != null ? saved : "";
            sourceLabel = rawLog.isEmpty() ? "Static Workspace Check" : "Last Compile Log";
        }
        DiagnosticReport report = diagnosticAnalyzer.analyze(sourceLabel, rawLog, ws, meta);
        JsonObject res = new JsonObject();
        res.addProperty("sourceLabel", report.getSourceLabel());
        res.addProperty("hasErrors", report.hasErrors());
        res.addProperty("errorCount", report.getErrorCount());
        res.addProperty("warningCount", report.getWarningCount());
        res.addProperty("quickFixCount", report.getQuickFixSpecs().size());
        res.addProperty("breakdown", report.formatCategoryBreakdown());

        JsonArray findingsArr = new JsonArray();
        for (DiagnosticFinding f : report.getFindings()) {
            JsonObject fObj = new JsonObject();
            fObj.addProperty("category", f.getCategory().name());
            fObj.addProperty("severity", f.getSeverity().name());
            fObj.addProperty("title", f.getTitle());
            if (f.getFilePath() != null) fObj.addProperty("filePath", f.getFilePath());
            if (f.getLineNumber() > 0) fObj.addProperty("lineNumber", f.getLineNumber());
            fObj.addProperty("suggestedFix", f.getSuggestedFix());
            findingsArr.add(fObj);
        }
        res.add("findings", findingsArr);
        JsonArray filesArr = new JsonArray();
        for (String rf : report.getReferencedFiles()) filesArr.add(rf);
        res.add("referencedFiles", filesArr);
        return res.toString();
    }

    private static void registerBuiltin(Map<String, RegisteredTool> tools, AiToolDefinition def) {
        tools.put(def.getName(), new RegisteredTool(def, ApprovalPolicy.READ_ONLY_SAFE, null));
    }

    @NonNull
    public static String sanitizeMcpToolName(@NonNull String serverId, @NonNull String toolName) {
        String shortServer = serverId.replaceAll("[^A-Za-z0-9]", "");
        if (shortServer.length() > 8) shortServer = shortServer.substring(0, 8);
        String cleanTool = toolName.replaceAll("[^A-Za-z0-9_\\-]", "_");
        String combined = "mcp__" + shortServer + "__" + cleanTool;
        return combined.length() > 64 ? combined.substring(0, 64) : combined;
    }

    private static JsonObject parseArgsObject(@Nullable String json) {
        if (json == null || json.trim().isEmpty()) {
            return new JsonObject();
        }
        try {
            JsonElement el = JsonParser.parseString(json);
            return el.isJsonObject() ? el.getAsJsonObject() : new JsonObject();
        } catch (RuntimeException e) {
            return new JsonObject();
        }
    }

    private static String optString(JsonObject obj, String key) {
        return obj.has(key) && obj.get(key).isJsonPrimitive()
                ? obj.get(key).getAsString().trim() : "";
    }

    private static String errorJson(String message) {
        JsonObject err = new JsonObject();
        err.addProperty("error", message);
        return err.toString();
    }
}
