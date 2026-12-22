# Sketchware Pro — AI Studio & Autonomous App Development Agent Architecture (Phase 1 Spec)

> **Scope**: Custom experimental fork (`feat/ai-agent-studio`) integrating an AI-assisted Android development environment ("AI Studio") into Sketchware Pro (`v7.1.0`, `pro.sketchware`, `minSdk 26`, `targetSdk 28`, `compileSdk 37`, Java 17 / Kotlin, Gradle `9.8.2` / AGP `9.4.1`).

---

## 1. Repository & Compiler Integration Analysis

### 1.1 Existing Core Classes Inspected

| Class | Role & Integration Surface |
| --- | --- |
| `a.a.a.ProjectBuilder` | Orchestrates on-device builds: AAPT2 extraction (`maybeExtractAapt2`), built-in library selection (`buildBuiltInLibraryInformation`), `ResourceCompiler.compile()`, `ViewBindingBuilder`, `KotlinCompilerBridge`, ECJ (`compileJavaCode`), `StringFogInjector` (`runStringfog`), `R8Compiler` / `ProGuard` (`runR8` / `runProguard`), `DexCompiler` (`createDexFilesFromClasses`, `getDexFilesReady`), `ApkBuilder` (`buildApk`), and `TestkeySignBridge` (`signDebugApk`). |
| `a.a.a.yq` | Project workspace path coordinator & file generator under `/storage/emulated/0/.sketchware/mysc/<sc_id>/`. Generates `AndroidManifest.xml`, Java sources, layouts, `values/{strings,colors,styles}.xml`, `secrets.xml`, and `build.gradle`. Crucially skips generating `<Activity>.java` or `<layout>.xml` via `Jx`/`Ox` if custom files already exist in `.sketchware/data/<sc_id>/files/java/` or `files/resource/layout/`. |
| `a.a.a.Ix` | Builds `AndroidManifest.xml` from `hC` activities, `jq` feature flags, permissions (`FileResConfig`), custom components (`fpu.getManifestJava/Service/Broadcast`), and `AndroidManifestInjector` placeholder substitution. |
| `a.a.a.Jx` | Generates Java activity/component source code from Sketchware block logic (`eC` + `Fx`) and ViewBinding/widget imports (`Ox`). |
| `a.a.a.Lx` | Holds generated code templates (`build.gradle`, adapters, lifecycle blocks, `SketchwareUtil`, `FileUtil`, `RequestNetwork`, `BluetoothConnect`, etc.). |
| `a.a.a.Ox` | Converts `ViewBean` trees into Android layout XML, applying `AppCompatInjection` and `tools:replace` attribute overrides (`InjectAttributeHandler`). |
| `a.a.a.lC` & `a.a.a.wq` | Encrypts/reads project metadata (`project` file under `.sketchware/mysc/list/<sc_id>/`), allocates new `sc_id` (`lC.b()`), and initializes project `DB` preferences (`wq.a(context, sc_id)`). |
| `a.a.a.jC` (`eC`, `hC`, `iC`, `kC`) | Static session coordinator for `file` (`hC`), `view`/`logic` (`eC`), `library` (`iC`), and `resource` (`kC`) beans (precompiled inside `app/libs/a.a.a-*.jar`). `jC` holds active singletons keyed by `sc_id`; background edits to non-open projects must use isolated instances or synchronize cleanly with active `DesignActivity` state. |
| `pro.sketchware.utility.FilePathUtil` & `FileResConfig` | Maps `.sketchware/data/<sc_id>/` custom Java (`files/java/`), resources (`files/resource/`), assets (`files/assets/`), native libs (`files/native_libs/`), permissions (`permission`), Java/service/receiver manifest lists (`java`, `service`, `broadcast`), and last compile error log (`compile_log`). |
| `pro.sketchware.tools.ViewBeanParser` | Bidirectional XML-to-`ViewBean` parser (`parse()`, `getRootAttributes()`), used by `ViewCodeEditorActivity` and `LayoutPreviewActivity`. |
| `mod.hey.studios.project.backup.BackupFactory` | Creates Zip-slip-safe `.swb` project archives containing metadata, beans, resources, and custom files. |
| `mod.jbk.diagnostic.CompileErrorSaver` | Saves and displays compiler errors from `.sketchware/data/<sc_id>/compile_log`. |
| `com.besome.sketch.design.DesignActivity` | Visual IDE host (`BuildTask` 20-step pipeline, `ViewPager` tabs, `DesignDrawer`, `installBuiltApk`). Note: `DesignActivity.sc_id` is `public static String sc_id`. |
| `com.besome.sketch.export.ExportProjectActivity` | Release APK signing (`ApkSigner`/`ZipSigner`), `ZipAlign`, Gradle export, and AAB packaging (`AppBundleCompiler` via `bundletool`). |

### 1.2 Observed Compiler & Packaging Caveats (Relevant to Phase 7–8)

- `TestkeySignBridge.signWithTestkey()` passes `callback = null` to `ApkSigner.signWithTestKey()`, which catches exceptions without rethrowing—build verification must inspect output APK existence/signature rather than relying solely on no-throw return.
- `ProjectBuilder.compileJavaCode()` compiles both `yq.javaFilesPath` and recursive subdirectories of `files/java/`. However, `yq.a(...)` only lists top-level files in `files/java/` when checking whether to suppress `Jx`-generated activities—so overriding an activity registered in `hC` requires placing `<ActivityName>.java` at `files/java/<ActivityName>.java` (or updating `hC` accordingly).
- `ResourceCompiler` compiles `.sketchware/data/<sc_id>/files/resource/` as an overlay (`--auto-add-overlay`) after generated resources.

---

## 2. Target Architecture (`pro.sketchware.ai.*`)

Per `README.md` conventions, all AI Studio components live under `pro.sketchware.ai.*`, with minimal navigation hooks in `MainDrawer` / `MainActivity` and `DesignDrawer` / `DesignActivity`.

```text
pro.sketchware.ai/
├── model/        # ProviderConfig, ChatMessage, Conversation, ChangePlan, FileDiff, ToolCall, BuildDiagnostic
├── security/     # KeystoreSecretStore (AES-256-GCM via AndroidKeyStore), PathValidator, PromptRedactor
├── network/      # OpenAiCompatibleClient (OkHttp + SSE streaming), EndpointValidator, ModelDiscovery
├── mcp/          # McpClient, StreamableHttpTransport, SandboxedStdioTransport, McpServerRegistry, ApprovalGate
├── context/      # ProjectContextScanner, ProjectMemoryStore, ContextBudgeter (privacy-aware filtering)
├── project/      # HybridProjectCreator (lC/wq/hC/ViewBeanParser), SafeProjectEditor (backup + diff + apply)
├── tools/        # AgentToolRegistry + ProjectTools, CodeTools, UiTools, BuildTools (with approval policies)
├── agent/        # AgentOrchestrator (multi-step loop, cancel/retry, mode prompts, auto-fix diagnostic loop)
├── build/        # HeadlessBuildRunner (wraps ProjectBuilder / ResourceCompiler / ECJ / D8 / ApkSigner / AAB)
└── ui/           # AiStudioActivity (Material 3 NavigationRail/BottomNav: Chat, Builder, UI, Editor, Code, Build, MCP, Providers, Settings)
```

### 2.1 Hybrid Project Editing & Creation Strategy

1. **New Projects**: Allocate `sc_id` via `lC.b()`, initialize encrypted `project` metadata (`lC.a`), `DB` tables (`wq.a`), `ProjectSettings`, `hC` entries (`MainActivity` + screens), `ViewBeanParser`-parsed layouts in `eC` (so screens open in Sketchware's visual designer), and custom Java/XML/resource/manifest files under `.sketchware/data/<sc_id>/files/` & `Injection/androidmanifest/`.
2. **Existing Projects**: Always run `ProjectContextScanner` first -> compute `ChangePlan` + unified line diffs (`FileDiff`) -> create `.swb`/snapshot backup -> require explicit user approval for file writes, deletions, renames, dependency changes, and remote MCP tool calls -> apply atomically -> validate/build before reporting success.
3. **Security Guarantees**:
   - **Credentials**: API keys, bearer tokens, and custom auth headers encrypted with `AES/GCM/NoPadding` using `AndroidKeyStore` (`KeyGenParameterSpec`, `minSdk 26`). Secrets never logged or persisted in plain JSON.
   - **Networking**: HTTPS enforced by default; system `TrustManager` preserved (no trust-all overrides); configurable timeouts; safe input/URL validation.
   - **File & Tool Safety**: Canonical path containment restricted to allowed project directories (`files/`, `Injection/`, `mysc/` staging); no arbitrary shell execution (`stdio` MCP strictly restricted or disabled unless explicitly configured with allowlisted non-shell executables).

---

## 3. Phased Execution Plan

| Phase | Deliverables | Status |
| --- | --- | --- |
| **Phase 1** | Repository, Gradle & compiler analysis; architecture spec (`docs/AI_AGENT_ARCHITECTURE.md`); feature-branch CI (`ai-studio-ci.yml`) | **Complete** |
| **Phase 2** | Keystore credential store, AI Provider & Custom URL management UI, Material 3 AI Studio shell & navigation hooks, JVM test deps | Next |
| **Phase 3** | OpenAI-compatible & Custom URL HTTP/SSE streaming client, conversation history, system prompts, cancel/retry | Planned |
| **Phase 4** | Project context scanner, project memory/reset, backup-before-edit, diff preview & file-level approval engine | Planned |
| **Phase 5** | 12 generation modes, Java/XML/resource generators, Hybrid App Builder & AI UI/UX Designer with `ViewBeanParser` + preview | Planned |
| **Phase 6** | Custom feature generator & MCP client (Streamable HTTP + tool/resource/prompt discovery + approval gates) | Planned |
| **Phase 7** | Headless integration with `ProjectBuilder`, `ExportProjectActivity`/`AppBundleCompiler`, build history & installer | Planned |
| **Phase 8** | Compiler error parser (`CompileErrorSaver`, ECJ/AAPT2/D8/R8 diagnostics), stack-trace analyzer, patch & rebuild verify loop | Planned |
| **Phase 9** | Comprehensive JVM unit tests (`MockWebServer`, diff/path/parser/orchestrator), GitHub Actions build & integration fixes | Planned |
| **Phase 10** | Complete user & developer documentation | Planned |
