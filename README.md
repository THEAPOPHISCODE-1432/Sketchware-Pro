<p align="center">
  <img src="assets/Sketchware-Pro.png" style="width: 30%;" />
</p>

# Sketchware Pro — AI Studio Edition (Custom Fork)
[![GitHub contributors](https://img.shields.io/github/contributors/Sketchware-Pro/Sketchware-Pro)](https://github.com/Sketchware-Pro/Sketchware-Pro/graphs/contributors)
[![GitHub last commit](https://img.shields.io/github/last-commit/Sketchware-Pro/Sketchware-Pro)](https://github.com/Sketchware-Pro/Sketchware-Pro/commits/)
[![Discord server stats](https://img.shields.io/discord/790686719753846785)](http://discord.gg/kq39yhT4rX)
[![Total downloads](https://img.shields.io/github/downloads/Sketchware-Pro/Sketchware-Pro/total)](https://github.com/Sketchware-Pro/Sketchware-Pro/releases)
[![Repository Size](https://img.shields.io/github/repo-size/Sketchware-Pro/Sketchware-Pro)](https://github.com/Sketchware-Pro/Sketchware-Pro)

> [!WARNING]
> **Custom Experimental Fork (`feat/ai-agent-studio`)**: This branch integrates **AI Studio**, an autonomous Android development environment built under `pro.sketchware.ai.*`. AI-agent and LLM integrations are strictly specific to this custom fork and are **out of scope / not accepted** in the official upstream Sketchware Pro repository.

Welcome to the custom AI Studio fork of Sketchware Pro! Alongside the classic visual block IDE, compiler (`ProjectBuilder`), and APK/AAB build pipeline, this fork embeds a Material 3 AI Studio workbench for generating, editing, debugging, and compiling Android applications using OpenAI-compatible or Custom URL AI endpoints.

---

## AI Studio Capabilities

All AI Studio modules live under `pro.sketchware.ai.*` and are accessible from the **Main Drawer**, **Project Design Drawer**, and **Last Compile Log** viewer:

- **AI Chat (`AiChatFragment`)**: Streaming OpenAI-compatible chat (SSE), Markdown rendering, multi-turn history, cancel/retry, in-tab project picker, and bounded multi-round agent tool execution (`AgentToolLoopCoordinator`) combining safe workspace tools with approval-gated MCP server tools.
- **Complete App Builder (`AiAppBuilderFragment` & `SketchwareProjectCreator`)**: Generates multi-file Android projects (`AndroidManifest` injections, Java sources, XML layouts, drawables, colors, strings, themes, permissions) into new Sketchware project IDs or existing workspaces.
- **Material 3 UI/UX Designer (`AiUiDesignerFragment` & `UiLayoutInspector`)**: Creates and redesigns screens, extracts palette swatches and XML view trees, and launches Sketchware's native `LayoutPreviewActivity`.
- **Safe Project Editor (`AiProjectEditorFragment`, `ChangePlanEngine`, `ProjectBackupManager`)**: Scans non-secret project structure, persists per-project memory (`ProjectMemoryStore`), builds unified line diffs (`UnifiedDiffBuilder`), requires explicit per-file/batch approval before writing, and creates ZIP backups with rollback protection.
- **Code Assistant & Feature Generator (`AiCodeAssistantFragment`, `FeatureTemplateRegistry`)**: 8 focused assistant workflows (`Java`, `XML`, `Database`, `API`, `Fix Errors`, `Explain`, `Optimize`, `Add Feature`) plus 12 feature integration blueprints (Firebase Auth, Google Sign-In, Bottom Nav, Camera/Upload, Notifications, Offline DB, Splash, Settings, In-App Update, API Client, Payment Checkout, Multilingual Selector) with compatibility auditing.
- **APK/AAB Build Manager (`AiBuildManagerFragment` & `HeadlessBuildRunner`)**: Wraps `ProjectBuilder`, `AppBundleCompiler`, `CustomKeySigner`, and `TestkeySignBridge` for cancellable Debug APK, Release APK, and AAB builds, live logs, version management (`ProjectVersionManager`), Keystore-protected signing passwords (`SigningConfigRepository`), `FileProvider` APK install launch, and build history.
- **AI Debugging, Auto-Fix & Honest Verification (`LogDiagnosticAnalyzer`, `RuntimeCrashExplainer`, `ImportFixPlanner`, `FixVerificationEngine`)**: Diagnoses ECJ/`javac`/AAPT2/D8/R8/manifest errors and Logcat/`DebugActivity` crashes, plans unambiguous missing-import patches, feeds focused code context to AI, and enforces verification via `PreBuildValidator` and `ProjectBuilder` rebuilds before claiming any fix works.
- **MCP & AI Provider Security (`StreamableHttpMcpClient`, `AiProviderRepository`, `KeystoreSecretStore`, `EndpointValidator`, `ProjectPathValidator`)**: Connects Streamable HTTP MCP servers with mandatory user approval prompts, encrypts API keys and keystore passwords with `AES/GCM/NoPadding` inside Android Keystore, enforces HTTPS by default, and redacts secrets from errors.

### Detailed AI Studio Documentation

- [AI Studio Architecture & Compiler Integration](docs/AI_AGENT_ARCHITECTURE.md)
- [AI Studio User & Developer Guide](docs/AI_STUDIO_GUIDE.md)

---

## Building & Testing

### Gradle Commands (JDK 17 & Android SDK Required)

```bash
# Run all AI Studio JVM unit tests and build the Debug APK
gradle testDebugUnitTest assembleDebug

# GitHub Actions CI automatically runs on feat/** pushes via:
# .github/workflows/ai-studio-ci.yml
```

> [!NOTE]
> Debug builds use `app/src/debug/google-services.json`. Release builds (`gradle assembleRelease`) inject `GOOGLE_SERVICES_JSON` in CI and apply R8 shrinking/keep rules from `app/proguard-rules.pro`.

---

## Sketchware Pro Source Code Map

| Package / Class | Role |
| --- | --- |
| `pro.sketchware.ai.*` | AI Studio models, Keystore security, OpenAI HTTP/SSE networking, MCP client, diff/backup editor, feature/UI/app generators, `ProjectBuilder` wrapper, diagnostics/auto-fix engine, and Material 3 fragments. |
| `a.a.a.ProjectBuilder` | Helper for compiling an entire project (AAPT2, ViewBinding, Kotlin, ECJ, StringFog, D8/R8, APK packaging & signing). |
| `a.a.a.Ix` | Responsible for generating `AndroidManifest.xml`. |
| `a.a.a.Jx` | Generates source code of activities. |
| `a.a.a.Lx` | Generates source code of components, adapters, and listeners. |
| `a.a.a.Ox` | Responsible for generating XML files of layouts. |
| `a.a.a.qq` | Registry of built-in libraries' dependencies. |
| `a.a.a.tq` | Compiling dialog resources and helpers. |
| `a.a.a.yq` | Organizes Sketchware projects' workspace paths. |
| `mod.*` | Community compiler, diagnostics, logcat, and editor extensions. |

---

## Contributing & Commit Conventions

For official upstream Sketchware Pro contributions:
- Follow [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `build:`, `refactor:`, `style:`, `docs:`, `test:`, `ci:`, `chore:`) with lowercase types, concise imperative summaries, and no emojis in prefixes.
- Keep upstream PRs focused on core IDE stability, tooling, compiler updates, and visual block functionality—do **not** submit AI/LLM changes to official upstream Sketchware Pro.

## Discord

Want to discuss upstream Sketchware Pro or community modding? Join the community Discord:

[![Join our Discord server!](https://img.shields.io/discord/790686719753846785?label=Discord&logo=discord&logoColor=white&color=5865F2)](https://discord.gg/kq39yhT4rX)

## Disclaimer

This mod was created to keep Sketchware Pro alive by the community for the community. Please use it at your own discretion. Publishing Sketchware Pro (as-is or modified) on Google Play or other app stores is not permitted. When using external AI endpoints or MCP tools, review generated diffs carefully and never connect untrusted endpoints or share sensitive secrets unnecessarily.
