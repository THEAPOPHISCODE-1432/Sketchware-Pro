# Sketchware Pro AI Studio — User & Developer Guide

AI Studio adds an end-to-end AI Android development environment inside this custom fork of Sketchware Pro while keeping your visual Sketchware projects and `ProjectBuilder` toolchain intact.

> [!NOTE]
> AI Studio features exist only in this custom experimental fork (`feat/ai-agent-studio`) and are not endorsed by or merged into official upstream Sketchware Pro.

---

## 1. Opening AI Studio

You can launch AI Studio from three places inside Sketchware Pro:

1. **Global Main Drawer** (`MainDrawer`): Tap **AI Studio** to open the global workspace (use **Select Project** chips inside any project-aware tab to attach a Sketchware project).
2. **Project Editor Drawer** (`DesignDrawer`): While editing any project, open the right drawer and tap **AI Studio** — this opens AI Studio directly bound to the current project (`sc_id`).
3. **Compile Error Viewer** (`CompileLogActivity`): After viewing a failed build log, tap the **Analyze Errors** FAB (`ic_mtrl_code`) to jump straight into **Code Assistant -> Fix Errors** with the failing compile log loaded.

---

## 2. Setting Up AI Providers & Custom URLs

Navigate to the **AI Providers** tab before running prompts:

1. Tap **Add Provider**.
2. Choose **OpenAI-Compatible** (for OpenAI, OpenRouter, Groq, Together, LM Studio, Ollama, etc.) or **Custom URL**.
3. Configure:
   - **Base URL**: HTTPS required by default. Enable *Allow http:// only for localhost / 127.0.0.1* exclusively for local servers running on loopback.
   - **Chat Completions Endpoint & Optional Models Path** (defaults: `chat/completions` and `models`).
   - **Authentication Type**: `Bearer Token`, `API Key Header` (custom header name), `Query Parameter`, or `None`.
   - **API Key & Custom Headers**: Stored encrypted with AES-256-GCM inside Android Keystore—never saved in plaintext config files.
   - **Model ID, Temperature, Max Tokens, Timeout & Streaming (SSE)**.
4. Tap **Fetch Models** (if supported by your endpoint) or **Test Connection** to validate endpoint reachability before tapping **Save Provider**, then mark it **Active**.

Configure global defaults (**System Prompt**, **Custom Instructions**, **Auto-backup before edits**, and **Require explicit approval**) in the **Settings** tab.

---

## 3. Navigation Overview (9 Material 3 Tabs)

| Tab | Capabilities |
| --- | --- |
| **AI Chat** | Multi-turn streaming chat (SSE) with Markdown rendering (`Markwon`), in-tab **Select Project** picker, live **Tools** toggle (safe local project inspection + approval-gated remote MCP calls), mode switcher, model override, conversation history, cancel, and retry. |
| **App Builder** | Natural-language complete Android app generator (`New Project` or `Existing Project`). Allocates valid Sketchware projects via `lC`/`wq`/`hC`/`eC`, supports M3 DayNight & ViewBinding options, starter presets (E-Commerce, Offline DB, Fitness Tracker, REST Client), diff review via bottom sheet, and ZIP backups. |
| **UI Designer** | Create new screens or redesign existing XML layouts (`Redesign Screen`) with Material 3 styling, brand seed palette extraction (`UiLayoutInspector`), view-tree breakdown, gradients/glassmorphism toggle, and one-tap **Open Native Preview** (`LayoutPreviewActivity`). |
| **Project Editor** | Inspect all non-secret workspace files, extract class/method/XML-ID outlines, search code, manage persistent project memory (`ProjectMemoryStore` — view or reset), create & restore `.zip` backups, preview unified line diffs, accept/reject individual proposals, and apply edits safely. |
| **Code Assistant** | Hosts 8 focused workflows (`Java Class`, `XML Layout`, `Database`, `API Client`, `Fix Errors`, `Explain Code`, `Optimize`, `Add Feature`) plus 12 one-tap **Add Feature** blueprints (Firebase Auth, Google Sign-In, Bottom Nav, Camera/Upload, Notifications, Offline DB, Animated Splash, Custom Settings, In-App Update, API Integration, Payment Checkout, Multilingual Switcher) with dependency/compatibility auditing. |
| **Build Manager** | Wraps Sketchware's `ProjectBuilder`, `AppBundleCompiler`, `CustomKeySigner`, and `TestkeySignBridge`: build **Debug APK**, **Release APK**, or **AAB** (when `bundletool` is available), inspect step-by-step live build logs, run pre-build static checks, manage version code/name, store release keystore passwords in Android Keystore, install built APKs via `FileProvider`, view build history, or send failures straight to **Fix Errors**. |
| **MCP Servers** | Manage Streamable HTTP Model Context Protocol servers, connect/disconnect, inspect discovered **Tools**, **Resources**, and **Prompts**, and test tool calls with mandatory confirmation dialogs (`REQUIRE_USER_APPROVAL`). |
| **AI Providers** | Add, edit, test, and switch between multiple OpenAI-compatible and Custom URL endpoints with Android Keystore secret protection. |
| **Settings** | Customize default system prompt, project-wide instructions, temperature/token/timeout defaults, and editing safety guardrails. |

---

## 4. Debugging, Auto-Fix & Honest Verification Workflow

In **Code Assistant -> Fix Errors** (or via **Analyze Errors with AI** from **Build Manager** or **CompileLogActivity**):

1. Tap **Load Compile Log** (or paste any Logcat / `DebugActivity` stack trace directly into the log box) and tap **Analyze Errors**.
2. Review the categorized local diagnostic breakdown (`Missing Import`, `Missing Resource`, `Syntax Error`, `Incompatible Dependency`, `Manifest & Permissions`, `Runtime Crash`) produced without requiring an API call.
3. If unambiguous missing imports are detected, tap **Review Quick Import Fix** to preview diffs and apply them immediately with automatic backup.
4. For complex compiler or logic failures, tap **Run Code Assistant** to send the structured diagnostics, trace excerpts, and referenced non-secret files to your active AI provider, then review and approve the proposed patches in the diff bottom sheet.
5. Once applied, the **Fix Verification** card starts in `APPLIED_UNVERIFIED`:
   - Tap **Static Check** to run `PreBuildValidator` (`STATIC_VALIDATED` vs `VALIDATION_FAILED`).
   - Tap **Rebuild APK & Verify** to compile with `ProjectBuilder` (`BUILD_VERIFIED` only on `BuildStatus.SUCCESS`, or `BUILD_STILL_FAILING` with updated error diagnostics loaded automatically).

---

## 5. Developer Testing & Verification

Run all JVM unit tests and assemble the debug APK locally (requires JDK 17 & Android SDK) or on GitHub Actions (`.github/workflows/ai-studio-ci.yml`):

```bash
gradle testDebugUnitTest assembleDebug
```

Test suites live under `app/src/test/java/pro/sketchware/ai/` (23 test suites, 71 tests covering security validators, Keystore-backed repositories, `OpenAiChatClient` SSE & tool calls with `MockWebServer`, `ChangePlanEngine` backups/rollbacks, `SketchwareProjectCreator`, `FeatureCompatibilityAnalyzer`, `StreamableHttpMcpClient`, `PreBuildValidator`, `LogDiagnosticAnalyzer`, `RuntimeCrashExplainer`, `FixVerificationEngine`, `AgentToolExecutor`, and `AgentToolLoopCoordinator`).
