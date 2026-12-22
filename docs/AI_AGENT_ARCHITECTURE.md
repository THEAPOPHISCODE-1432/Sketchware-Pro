# Sketchware Pro — AI Studio & Autonomous App Development Agent Architecture

> **Scope**: Custom experimental fork (`feat/ai-agent-studio`) integrating an AI-assisted Android IDE ("AI Studio") directly into Sketchware Pro (`v7.1.0`, `pro.sketchware`, `minSdk 26`, `targetSdk 28`, `compileSdk 37`, Java 17 / Kotlin, Gradle / AGP).
>
> **Important Notice**: This AI Studio integration belongs strictly to this custom fork and is **not** part of the official upstream Sketchware Pro repository.

---

## 1. Repository & Compiler Integration Surface

### 1.1 Existing Core Sketchware Classes Integrated

| Class | Role & Integration in AI Studio |
| --- | --- |
| `a.a.a.ProjectBuilder` | Orchestrates on-device builds: AAPT2 extraction (`maybeExtractAapt2`), built-in library metadata (`buildBuiltInLibraryInformation`), `ResourceCompiler.compile()`, `ViewBindingBuilder`, `KotlinCompilerBridge`, ECJ (`compileJavaCode`), `StringfogHandler`, `ProguardHandler`/`R8Compiler`, `DexCompiler` (`createDexFilesFromClasses`, `getDexFilesReady`), `ApkBuilder` (`buildApk`), `runZipalign`, and `signDebugApk`. Wrapped cleanly by `HeadlessBuildRunner`. |
| `a.a.a.yq` | Project workspace path coordinator & codegen under `.sketchware/mysc/<sc_id>/`. Generates `AndroidManifest.xml`, Java sources, layouts, values XML, and `secrets.xml`, while honoring custom files in `.sketchware/data/<sc_id>/files/java/` and `files/resource/`. |
| `a.a.a.Ix` | Generates `AndroidManifest.xml` from `hC` activities, `jq` feature flags, `permission` lists, and `Injection/androidmanifest/` configs. |
| `a.a.a.Jx` / `a.a.a.Lx` / `a.a.a.Ox` | Core activity/component/layout generators preserved untouched; `ProjectContextScanner` and `PreBuildValidator` inspect generated and custom project files without breaking visual block metadata. |
| `a.a.a.lC` & `a.a.a.wq` | Allocates Sketchware project IDs (`lC.b()`), reads/writes encrypted project metadata (`lC.a` / `lC.b`), and initializes project preference stores (`wq.a(context, sc_id)`). Used directly by `SketchwareProjectCreator` and `ProjectVersionManager`. |
| `a.a.a.jC` (`eC`, `hC`, `iC`, `kC`) | Manages Sketchware `file` (`hC`), `view`/`logic` (`eC`), `library` (`iC`), and `resource` (`kC`) beans for hybrid project creation (`SketchwareProjectCreator`) and headless builds (`HeadlessBuildRunner`). |
| `mod.jbk.build.compiler.bundle.AppBundleCompiler` | Packages `.aab` bundles when `com.android.tools.build.bundletool.commands.BuildBundleCommand` is present on the classpath (`HeadlessBuildRunner.isAabToolchainAvailable()`). |
| `kellinwood.security.zipsigner.ZipSigner`, `CustomKeySigner`, `mod.jbk.util.TestkeySignBridge` | Release APK/AAB signing with custom Keystore credentials (`SigningConfigRepository`) or explicit testkey fallback (`TestkeySignBridge`). |
| `mod.jbk.diagnostic.CompileErrorSaver` | Stores and loads `.sketchware/data/<sc_id>/compile_log`. Integrated into `HeadlessBuildRunner`, `LogDiagnosticAnalyzer`, `AgentToolExecutor`, `AiCodeAssistantFragment`, and `CompileLogActivity`. |
| `pro.sketchware.activities.preview.LayoutPreviewActivity` | Launched directly from `AiUiDesignerFragment` for native on-device layout preview alongside instant palette/hierarchy inspection. |
| `com.besome.sketch.MainDrawer`, `com.besome.sketch.design.DesignDrawer`, `com.besome.sketch.design.DesignActivity`, `com.besome.sketch.tools.CompileLogActivity` | Lightweight entry hooks launching `AiStudioActivity` from global drawer, active project editor drawer, and last compile log viewer (`aiFixButton`). |

### 1.2 Observed Compiler & Packaging Invariants

- **Testkey Signer Exception Handling**: `TestkeySignBridge.signWithTestkey()` passes a null callback to `ApkSigner`, so `HeadlessBuildRunner` verifies that output `.apk` / `.aab` files exist and are non-empty before recording `BuildStatus.SUCCESS`.
- **Activity Source Precedence**: `ProjectBuilder.compileJavaCode()` compiles both generated `yq.javaFilesPath` and custom `files/java/` trees; top-level `files/java/<Activity>.java` overrides generated stubs cleanly.
- **Resource Overlay Naming**: AAPT2 requires lowercase `[a-z][a-z0-9_.]*` resource filenames in `files/resource/`. `PreBuildValidator` catches uppercase filenames, malformed XML, and syntax delimiter issues before launching slow compilation.

---

## 2. Implemented Package Architecture (`pro.sketchware.ai.*`)

All AI Studio production code resides cleanly in 95 Java source files across 14 subpackages under `pro.sketchware.ai.*`, backed by 23 JVM unit test suites (71 tests):

```text
app/src/main/java/pro/sketchware/ai/
├── build/        # HeadlessBuildRunner, PreBuildValidator, BuildHistoryRepository,
│                 # ProjectVersionManager, SigningConfigRepository
├── chat/         # ChatHistoryRepository (per-workspace JSON persistence)
├── context/      # ProjectMemoryStore, JavaXmlSymbolInspector
├── debug/        # LogDiagnosticAnalyzer, RuntimeCrashExplainer, ImportFixPlanner,
│                 # DebugFixPromptBuilder, FixVerificationEngine
├── design/       # UiLayoutInspector (color token & XML hierarchy extractor)
├── feature/      # FeatureTemplateRegistry (12 feature presets), FeatureCompatibilityAnalyzer
├── generator/    # AppGenerationParser (multi-file app blueprints), CodeGenerationPresets
├── mcp/          # StreamableHttpMcpClient (JSON-RPC 2.0 over HTTP/SSE),
│                 # McpServerRepository, McpConnectionManager
├── model/        # 33 immutable domain models, enums & builders
├── network/      # OpenAiChatClient (SSE + JSON + tool_calls), AiChatRequest,
│                 # AiChatListener, AiChatHandle, AiHttpHeaders
├── project/      # ProjectWorkspace, ProjectContextScanner, ProjectBackupManager,
│                 # UnifiedDiffBuilder, AiFileEditParser, ChangePlanEngine,
│                 # SketchwareProjectCreator
├── prompt/       # PromptComposer, ProjectSummaryReader
├── providers/    # AiProviderRepository, ProviderConnectionTester
├── security/     # SecretStore, KeystoreSecretStore (AES-256-GCM via AndroidKeyStore),
│                 # EndpointValidator, LogRedactor, ProjectPathValidator
├── tools/        # AgentToolExecutor (read-only project tools + MCP bridge),
│                 # AgentToolLoopCoordinator (bounded multi-round tool execution + approval)
└── ui/           # AiStudioActivity (9 Material 3 tabs), AiChatFragment, AiAppBuilderFragment,
                  # AiUiDesignerFragment, AiProjectEditorFragment, AiCodeAssistantFragment,
                  # AiBuildManagerFragment, AiMcpServersFragment, AiProvidersFragment,
                  # AiSettingsFragment, ChangePlanAdapter, ChangePlanReviewBottomSheet,
                  # ProviderEditorBottomSheet, McpServerEditorBottomSheet, AiUiSupport
```

---

## 3. Security, Privacy & Reliability Guarantees

1. **Hardware-Backed Credential Storage**:
   - `KeystoreSecretStore` encrypts AI provider API keys, custom auth header values, MCP bearer/header credentials, and release keystore store/key passwords using `AES/GCM/NoPadding` keys inside `AndroidKeyStore`.
   - Plain JSON repositories strip and exclude secret material; `LogRedactor` scrubs API keys, bearer tokens, and custom secrets from network/test error diagnostics.
2. **Transport & Endpoint Validation**:
   - `EndpointValidator` enforces HTTPS URLs by default (never disabling X.509 certificate verification), permits `http://` only for explicit localhost/loopback opt-ins during local development, blocks embedded `user:pass@` URL credentials, and configures explicit connect/read/write timeouts in OkHttp.
3. **Filesystem Containment & Approval-First Editing**:
   - `ProjectPathValidator` rejects `..`, absolute paths, symlinks/traversal escapes, and blocks writes outside editable directories (`files/java/`, `files/resource/`, `files/assets/`, `Injection/`) or to protected/secret configs (`secrets.xml`, `project`, keystore files).
   - `ProjectContextScanner` automatically omits sensitive files (`secrets.xml`, `.keystore`, `.jks`, `.bks`) from AI prompts and agent tools.
   - `ChangePlanEngine` stages every AI-proposed edit (`CREATE`, `MODIFY`, `DELETE`, `RENAME`) with unified diffs (`UnifiedDiffBuilder`), requires explicit user approval per-file or batch via `ChangePlanReviewBottomSheet` / Project Editor, creates a Zip-slip-safe pre-edit ZIP backup (`ProjectBackupManager`) with rollback on failure, and validates resulting Java/XML/JSON syntax (`JavaXmlSymbolInspector`).
4. **Tool & MCP Zero-Trust Execution**:
   - `AgentToolExecutor` and `AgentToolLoopCoordinator` allow automatic execution **only** for read-only local project tools (`list_project_files`, `read_project_file`, `search_project_code`, `read_project_symbols`, `inspect_project_dependencies`, `validate_project`, `inspect_compile_diagnostics`).
   - All remote MCP tools (`mcp__*`) default to `ApprovalPolicy.REQUIRE_USER_APPROVAL` and show an interactive user confirmation dialog (`MaterialAlertDialogBuilder`) with server identity, tool name, and arguments before execution. Arbitrary shell/`stdio` process spawning is disabled inside the Android sandbox (`McpTransportType`).
5. **Honest Post-Fix Verification**:
   - `FixVerificationEngine` maintains `FixVerificationState` (`APPLIED_UNVERIFIED` -> `STATIC_VALIDATED` / `VALIDATION_FAILED` -> `BUILD_VERIFIED` / `BUILD_STILL_FAILING`), ensuring AI Studio never reports a fix as verified until `PreBuildValidator` and/or `HeadlessBuildRunner` (`ProjectBuilder`) actually succeeds.

---

## 4. Known Technical Limitations

1. **MCP `stdio` Transport**: Because Android application processes cannot safely spawn unrestricted desktop subprocess toolchains (`npx`, Python, arbitrary shells), `McpTransportType.STDIO` is explicitly rejected in the sandbox; use `Streamable HTTP` (`HTTPS` remote or local companion server) instead.
2. **On-Device Build Requirements**: Triggering `HeadlessBuildRunner` or post-fix APK rebuild verification requires Android storage access and Sketchware's runtime compile assets (`android.jar`, built-in libraries, AAPT2 binary). AAB packaging additionally depends on runtime resolution of `BuildBundleCommand` (`bundletool`).
3. **Hybrid Block Sync**: Sketchware block logic (`eC`/`Fx`) continues to work via visual blocks; AI edits targeting custom Java sources (`files/java/`) or XML resources (`files/resource/`) operate directly on the textual files in Sketchware's official override folders without rewriting visual Scratch blocks.
4. **Single-Turn Code Actions vs Chat Tool Loop**: Multi-round function tool calling runs in `AiChatFragment` via `AgentToolLoopCoordinator`; focused builders (`App Builder`, `UI Designer`, `Code Assistant`, `Project Editor`) use bounded context snapshots + structured JSON diff plans so proposals stay deterministic and single-step reviewable.
5. **Release Signing on Feature CI**: Repository release builds (`assembleRelease` in `.github/workflows/android.yml`) expect `GOOGLE_SERVICES_JSON` on `main`, while feature CI (`.github/workflows/ai-studio-ci.yml`) runs `gradle testDebugUnitTest assembleDebug` against `app/src/debug/google-services.json`.

---

## 5. Phased Implementation Status

| Phase | Scope Delivered | Status |
| --- | --- | --- |
| **Phase 1** | Repository/compiler inspection, architecture blueprint & feature-branch CI | **Complete** |
| **Phase 2** | Keystore secret store, AI Providers/Custom URLs, Material 3 Studio shell & Settings | **Complete** |
| **Phase 3** | OpenAI-compatible HTTP/SSE streaming chat, cancel/retry, history & prompt composer | **Complete** |
| **Phase 4** | Project scanner, memory, backup/restore, unified diff builder & Project Editor | **Complete** |
| **Phase 5** | App Builder (`SketchwareProjectCreator`), UI Designer (`UiLayoutInspector`), Code Assistant | **Complete** |
| **Phase 6** | 12 Custom Feature generators & compatibility audit; Streamable HTTP MCP client & tools | **Complete** |
| **Phase 7** | `ProjectBuilder` Debug/Release APK & AAB workflow, signing, version control & history | **Complete** |
| **Phase 8** | Compiler/AAPT2/D8/Manifest diagnostic analyzer, crash explainer, quick fixes & verification | **Complete** |
| **Phase 9** | Chat tool-loop coordination, `CompileLogActivity` AI fix bridge, state sync & cleanup | **Complete** |
| **Phase 10** | Architecture spec, AI Studio User & Developer Guide, and fork `README.md` documentation | **Complete** |
