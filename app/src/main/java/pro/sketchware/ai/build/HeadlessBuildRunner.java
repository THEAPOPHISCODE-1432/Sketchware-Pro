package pro.sketchware.ai.build;

import android.content.Context;
import android.os.Environment;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.spongycastle.jce.provider.BouncyCastleProvider;

import java.io.File;
import java.security.Security;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import a.a.a.MapUtils;
import a.a.a.ProjectBuilder;
import a.a.a.eC;
import a.a.a.hC;
import a.a.a.iC;
import a.a.a.kC;
import a.a.a.lC;
import a.a.a.oB;
import a.a.a.wq;
import a.a.a.yq;
import a.a.a.zy;
import kellinwood.security.zipsigner.ZipSigner;
import kellinwood.security.zipsigner.optional.CustomKeySigner;
import mod.hey.studios.compiler.kotlin.KotlinCompilerBridge;
import mod.hey.studios.project.proguard.ProguardHandler;
import mod.hey.studios.project.stringfog.StringfogHandler;
import mod.jbk.build.BuildProgressReceiver;
import mod.jbk.build.BuiltInLibraries;
import mod.jbk.build.compiler.bundle.AppBundleCompiler;
import mod.jbk.diagnostic.CompileErrorSaver;
import mod.jbk.diagnostic.MissingFileException;
import mod.jbk.util.TestkeySignBridge;
import pro.sketchware.ai.model.BuildRecord;
import pro.sketchware.ai.model.BuildStatus;
import pro.sketchware.ai.model.BuildType;
import pro.sketchware.ai.model.SigningConfig;
import pro.sketchware.utility.FileUtil;

/**
 * Integrates Sketchware Pro's existing {@link ProjectBuilder}, {@link AppBundleCompiler},
 * {@link TestkeySignBridge}, and {@link CustomKeySigner} to execute cancellable Debug APK,
 * Release APK, and AAB builds with real step logs and {@link BuildHistoryRepository} persistence.
 */
public final class HeadlessBuildRunner {

    public static final int TOTAL_STEPS = 20;

    public interface Listener {
        void onProgress(int step, int totalSteps, @NonNull String message);

        void onLog(@NonNull String line);

        void onFinished(@NonNull BuildRecord record);
    }

    public static final class BuildExecutionHandle {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);

        public void cancel() {
            cancelled.set(true);
        }

        public boolean isCancelled() {
            return cancelled.get();
        }
    }

    public static final class ArtifactLocations {
        @Nullable
        public final File debugApk;
        @Nullable
        public final File releaseApk;
        @Nullable
        public final File appBundle;

        public ArtifactLocations(@Nullable File debugApk,
                                 @Nullable File releaseApk,
                                 @Nullable File appBundle) {
            this.debugApk = debugApk;
            this.releaseApk = releaseApk;
            this.appBundle = appBundle;
        }
    }

    public static boolean isAabToolchainAvailable() {
        try {
            Class.forName("com.android.tools.build.bundletool.commands.BuildBundleCommand");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @NonNull
    public static String getDefaultReleaseKeystorePath() {
        return wq.j();
    }

    @NonNull
    public static ArtifactLocations locateExistingArtifacts(@NonNull Context context, @NonNull String scId) {
        try {
            yq meta = new yq(context.getApplicationContext(), scId);
            File dbg = new File(meta.finalToInstallApkPath);
            File rel = new File(meta.releaseApkPath);
            File aab = new File(
                    Environment.getExternalStorageDirectory(),
                    "sketchware" + File.separator + "signed_aab" + File.separator + meta.projectName + ".aab"
            );
            return new ArtifactLocations(
                    dbg.isFile() ? dbg : null,
                    rel.isFile() ? rel : null,
                    aab.isFile() ? aab : null
            );
        } catch (Throwable t) {
            return new ArtifactLocations(null, null, null);
        }
    }

    @NonNull
    public BuildExecutionHandle startBuild(@NonNull Context context,
                                           @NonNull String scId,
                                           @NonNull BuildType buildType,
                                           boolean cleanRebuild,
                                           @NonNull BuildHistoryRepository historyRepo,
                                           @NonNull SigningConfigRepository signingRepo,
                                           @NonNull Listener listener) {
        BuildExecutionHandle handle = new BuildExecutionHandle();
        Context appCtx = context.getApplicationContext();

        Thread worker = new Thread(
                () -> executeBuild(appCtx, scId, buildType, cleanRebuild, historyRepo, signingRepo, handle, listener),
                "AiStudio-Build-" + scId
        );
        worker.setDaemon(true);
        worker.start();
        return handle;
    }

    private void executeBuild(Context appCtx,
                              String scId,
                              BuildType buildType,
                              boolean cleanRebuild,
                              BuildHistoryRepository historyRepo,
                              SigningConfigRepository signingRepo,
                              BuildExecutionHandle handle,
                              Listener listener) {
        long startMs = System.currentTimeMillis();
        StringBuilder logBuffer = new StringBuilder();
        ProjectVersionManager.VersionInfo versionInfo = new ProjectVersionManager().readVersion(scId);

        if (buildType == BuildType.APP_BUNDLE && !isAabToolchainAvailable()) {
            BuildRecord failed = recordAndEmit(historyRepo, scId, buildType, BuildStatus.FAILED,
                    versionInfo, startMs, "",
                    "Android App Bundle toolchain (bundletool) is unavailable in this build.",
                    logBuffer.toString(), listener);
            listener.onFinished(failed);
            return;
        }

        BuildProgressReceiver receiver = (progress, step) -> {
            appendLog(logBuffer, "[" + Math.max(0, step) + "/" + TOTAL_STEPS + "] " + progress, listener);
            listener.onProgress(Math.max(0, step), TOTAL_STEPS, progress);
        };

        FileUtil.buildInFlight = true;
        try {
            appendLog(logBuffer, "Starting " + buildType.getDisplayName() + " build for #" + scId
                    + " (v" + versionInfo.versionName + " / " + versionInfo.versionCode + ")", listener);

            if (cleanRebuild) {
                new CompileErrorSaver(scId).deleteSavedLogs();
                appendLog(logBuffer, "Cleared previous compile error log for clean rebuild.", listener);
            }

            yq q = new yq(appCtx, scId);
            if (checkCancelled(handle)) {
                finishCancelled(historyRepo, scId, buildType, versionInfo, startMs, logBuffer, listener);
                return;
            }

            receiver.onProgress("Cleaning temporary staging files...", 1);
            FileUtil.deleteFile(q.projectMyscPath);
            q.c(appCtx);
            q.a();
            q.a(appCtx, wq.e("600"));

            if (MapUtils.a(lC.b(scId), "custom_icon")) {
                q.aa(wq.e() + File.separator + scId + File.separator + "mipmaps");
                if (MapUtils.a(lC.b(scId), "isIconAdaptive", false)) {
                    q.createLauncherIconXml("""
                            <?xml version="1.0" encoding="utf-8"?>
                            <adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android" >
                            <background android:drawable="@mipmap/ic_launcher_background"/>
                            <foreground android:drawable="@mipmap/ic_launcher_foreground"/>
                            <monochrome android:drawable="@mipmap/ic_launcher_monochrome"/>
                            </adaptive-icon>""");
                } else {
                    q.a(wq.e() + File.separator + scId + File.separator + "icon.png");
                }
            }

            receiver.onProgress("Loading project metadata & generating Java/XML...", 2);
            hC fileManager = new hC(scId);
            kC resManager = new kC(scId);
            eC dataManager = new eC(scId);
            iC libManager = new iC(scId);
            fileManager.i();
            resManager.s();
            dataManager.g();
            dataManager.e();
            libManager.i();

            resManager.b(q.resDirectoryPath + File.separator + "drawable-xhdpi");
            resManager.c(q.resDirectoryPath + File.separator + "raw");
            resManager.a(q.assetsPath + File.separator + "fonts");

            ProjectBuilder builder = new ProjectBuilder(receiver, appCtx, q);
            yq.ExportType exportType = switch (buildType) {
                case DEBUG_APK -> yq.ExportType.DEBUG_APP;
                case RELEASE_APK -> yq.ExportType.SIGN_APP;
                case APP_BUNDLE -> yq.ExportType.AAB;
            };
            if (buildType == BuildType.APP_BUNDLE) {
                builder.setBuildAppBundle(true);
            }
            q.a(libManager, fileManager, dataManager, exportType);
            builder.buildBuiltInLibraryInformation();
            q.b(fileManager, dataManager, libManager, builder.getBuiltInLibraryManager());
            q.f();
            q.e();

            builder.maybeExtractAapt2();
            if (checkCancelled(handle)) {
                finishCancelled(historyRepo, scId, buildType, versionInfo, startMs, logBuffer, listener);
                return;
            }

            receiver.onProgress("Extracting built-in compile assets...", 3);
            BuiltInLibraries.extractCompileAssets(receiver);
            if (checkCancelled(handle)) {
                finishCancelled(historyRepo, scId, buildType, versionInfo, startMs, logBuffer, listener);
                return;
            }

            receiver.onProgress("Compiling Android resources with AAPT2...", 8);
            builder.compileResources();
            if (checkCancelled(handle)) {
                finishCancelled(historyRepo, scId, buildType, versionInfo, startMs, logBuffer, listener);
                return;
            }

            receiver.onProgress("Generating ViewBinding classes...", 11);
            builder.generateViewBinding();
            if (checkCancelled(handle)) {
                finishCancelled(historyRepo, scId, buildType, versionInfo, startMs, logBuffer, listener);
                return;
            }

            KotlinCompilerBridge.compileKotlinCodeIfPossible(receiver, builder);
            if (checkCancelled(handle)) {
                finishCancelled(historyRepo, scId, buildType, versionInfo, startMs, logBuffer, listener);
                return;
            }

            receiver.onProgress("Compiling Java sources (ECJ)...", 13);
            builder.compileJavaCode();
            if (checkCancelled(handle)) {
                finishCancelled(historyRepo, scId, buildType, versionInfo, startMs, logBuffer, listener);
                return;
            }

            new StringfogHandler(scId).start(receiver, builder);
            if (checkCancelled(handle)) {
                finishCancelled(historyRepo, scId, buildType, versionInfo, startMs, logBuffer, listener);
                return;
            }

            new ProguardHandler(scId).start(receiver, builder);
            if (checkCancelled(handle)) {
                finishCancelled(historyRepo, scId, buildType, versionInfo, startMs, logBuffer, listener);
                return;
            }

            receiver.onProgress(builder.getDxRunningText(), 17);
            builder.createDexFilesFromClasses();
            if (checkCancelled(handle)) {
                finishCancelled(historyRepo, scId, buildType, versionInfo, startMs, logBuffer, listener);
                return;
            }

            receiver.onProgress("Merging DEX libraries...", 18);
            builder.getDexFilesReady();
            if (checkCancelled(handle)) {
                finishCancelled(historyRepo, scId, buildType, versionInfo, startMs, logBuffer, listener);
                return;
            }

            File finalArtifact;
            if (buildType == BuildType.APP_BUNDLE) {
                finalArtifact = buildAndSignAab(scId, builder, q, signingRepo, receiver);
            } else if (buildType == BuildType.RELEASE_APK) {
                finalArtifact = buildAndSignReleaseApk(scId, builder, q, signingRepo, receiver);
            } else {
                receiver.onProgress("Building Debug APK...", 19);
                builder.buildApk();
                receiver.onProgress("Signing Debug APK (testkey)...", 20);
                builder.signDebugApk();
                finalArtifact = new File(q.finalToInstallApkPath);
            }

            if (!finalArtifact.isFile() || finalArtifact.length() <= 0L) {
                throw new IllegalStateException("Expected build output artifact missing or empty: "
                        + finalArtifact.getAbsolutePath());
            }

            appendLog(logBuffer, "Build succeeded: " + finalArtifact.getAbsolutePath()
                    + " (" + finalArtifact.length() + " bytes)", listener);

            BuildRecord success = recordAndEmit(historyRepo, scId, buildType, BuildStatus.SUCCESS,
                    versionInfo, startMs, finalArtifact.getAbsolutePath(),
                    buildType.getDisplayName() + " built (" + (finalArtifact.length() / 1024) + " KB)",
                    logBuffer.toString(), listener);
            listener.onFinished(success);
        } catch (MissingFileException e) {
            String errMsg = "Missing file/directory: " + e.getMissingFile().getAbsolutePath();
            new CompileErrorSaver(scId).writeLogsToFile(errMsg);
            appendLog(logBuffer, "ERROR: " + errMsg, listener);
            BuildRecord failed = recordAndEmit(historyRepo, scId, buildType, BuildStatus.FAILED,
                    versionInfo, startMs, "", errMsg, logBuffer.toString(), listener);
            listener.onFinished(failed);
        } catch (zy compilerErr) {
            String rawErr = compilerErr.getMessage() != null ? compilerErr.getMessage() : "Compilation failed";
            new CompileErrorSaver(scId).writeLogsToFile(rawErr);
            appendLog(logBuffer, "COMPILER ERROR:\n" + rawErr, listener);
            BuildRecord failed = recordAndEmit(historyRepo, scId, buildType, BuildStatus.FAILED,
                    versionInfo, startMs, "", firstLine(rawErr), logBuffer.toString(), listener);
            listener.onFinished(failed);
        } catch (Throwable tr) {
            String stack = Log.getStackTraceString(tr);
            String msg = tr.getMessage() != null && !tr.getMessage().isEmpty()
                    ? tr.getMessage() : tr.getClass().getSimpleName();
            new CompileErrorSaver(scId).writeLogsToFile(stack.isEmpty() ? msg : stack);
            appendLog(logBuffer, "BUILD EXCEPTION:\n" + stack, listener);
            BuildRecord failed = recordAndEmit(historyRepo, scId, buildType, BuildStatus.FAILED,
                    versionInfo, startMs, "", msg, logBuffer.toString(), listener);
            listener.onFinished(failed);
        } finally {
            FileUtil.buildInFlight = false;
        }
    }

    private File buildAndSignReleaseApk(String scId,
                                        ProjectBuilder builder,
                                        yq q,
                                        SigningConfigRepository signingRepo,
                                        BuildProgressReceiver receiver) throws Exception {
        oB util = new oB();
        if (!util.e(wq.o())) {
            util.f(wq.o());
        }
        receiver.onProgress("Building unsigned Release APK...", 19);
        builder.buildApk();
        builder.runZipalign(q.unsignedUnalignedApkPath, q.unsignedAlignedApkPath);

        receiver.onProgress("Signing Release APK...", 20);
        File outFile = new File(q.releaseApkPath);
        File parent = outFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        if (outFile.exists()) {
            outFile.delete();
        }

        SigningConfig signing = signingRepo.getConfig(scId, wq.j());
        String storePw = signingRepo.getStorePassword(scId);
        String keyPw = signingRepo.getKeyPassword(scId);

        if (signing.hasCustomKeystoreConfigured()
                && new File(signing.getKeystorePath()).isFile()
                && storePw != null && !storePw.isEmpty()
                && keyPw != null && !keyPw.isEmpty()) {
            Security.addProvider(new BouncyCastleProvider());
            CustomKeySigner.signZip(
                    new ZipSigner(),
                    signing.getKeystorePath(),
                    storePw.toCharArray(),
                    signing.getAliasName(),
                    keyPw.toCharArray(),
                    signing.getSignatureAlgorithm(),
                    q.unsignedAlignedApkPath,
                    outFile.getAbsolutePath()
            );
        } else if (signing.isUseTestkeyFallback()) {
            TestkeySignBridge.signWithTestkey(q.unsignedAlignedApkPath, outFile.getAbsolutePath());
        } else {
            throw new IllegalStateException(
                    "Release keystore file/passwords missing; configure Signing or enable testkey fallback.");
        }
        return outFile;
    }

    private File buildAndSignAab(String scId,
                                 ProjectBuilder builder,
                                 yq q,
                                 SigningConfigRepository signingRepo,
                                 BuildProgressReceiver receiver) throws Exception {
        AppBundleCompiler compiler = new AppBundleCompiler(builder);
        receiver.onProgress("Creating base AAB module...", 19);
        compiler.createModuleMainArchive();
        compiler.buildBundle();

        receiver.onProgress("Signing Android App Bundle (.aab)...", 20);
        String createdAab = AppBundleCompiler.getDefaultAppBundleOutputFile(q).getAbsolutePath();
        String signedAabDir = Environment.getExternalStorageDirectory()
                + File.separator + "sketchware" + File.separator + "signed_aab";
        FileUtil.makeDir(signedAabDir);
        File outFile = new File(signedAabDir, q.projectName + ".aab");
        if (outFile.exists()) {
            outFile.delete();
        }

        SigningConfig signing = signingRepo.getConfig(scId, wq.j());
        String storePw = signingRepo.getStorePassword(scId);
        String keyPw = signingRepo.getKeyPassword(scId);

        if (signing.hasCustomKeystoreConfigured()
                && new File(signing.getKeystorePath()).isFile()
                && storePw != null && !storePw.isEmpty()
                && keyPw != null && !keyPw.isEmpty()) {
            Security.addProvider(new BouncyCastleProvider());
            CustomKeySigner.signZip(
                    new ZipSigner(),
                    signing.getKeystorePath(),
                    storePw.toCharArray(),
                    signing.getAliasName(),
                    keyPw.toCharArray(),
                    signing.getSignatureAlgorithm(),
                    createdAab,
                    outFile.getAbsolutePath()
            );
        } else if (signing.isUseTestkeyFallback()) {
            ZipSigner signer = new ZipSigner();
            signer.setKeymode(ZipSigner.KEY_TESTKEY);
            signer.signZip(createdAab, outFile.getAbsolutePath());
        } else {
            throw new IllegalStateException(
                    "AAB signing keystore missing; configure Signing or enable testkey fallback.");
        }
        return outFile;
    }

    private void finishCancelled(BuildHistoryRepository historyRepo,
                                 String scId,
                                 BuildType buildType,
                                 ProjectVersionManager.VersionInfo versionInfo,
                                 long startMs,
                                 StringBuilder logBuffer,
                                 Listener listener) {
        appendLog(logBuffer, "Build cancelled by user.", listener);
        BuildRecord rec = recordAndEmit(historyRepo, scId, buildType, BuildStatus.CANCELLED,
                versionInfo, startMs, "", "Cancelled by user", logBuffer.toString(), listener);
        listener.onFinished(rec);
    }

    private static BuildRecord recordAndEmit(BuildHistoryRepository repo,
                                             String scId,
                                             BuildType buildType,
                                             BuildStatus status,
                                             ProjectVersionManager.VersionInfo ver,
                                             long startMs,
                                             String outputPath,
                                             String summary,
                                             String fullLog,
                                             Listener listener) {
        String snippet = fullLog.length() > 16_000
                ? fullLog.substring(fullLog.length() - 16_000) : fullLog;
        BuildRecord record = new BuildRecord.Builder(scId)
                .buildType(buildType)
                .status(status)
                .versionName(ver.versionName)
                .versionCode(String.valueOf(ver.versionCode))
                .startedAtMs(startMs)
                .durationMs(System.currentTimeMillis() - startMs)
                .outputPath(outputPath)
                .summaryMessage(summary)
                .logSnippet(snippet)
                .build();
        repo.appendBuild(record);
        return record;
    }

    private static boolean checkCancelled(BuildExecutionHandle handle) {
        return handle.isCancelled() || Thread.currentThread().isInterrupted();
    }

    private static void appendLog(StringBuilder buffer, String text, Listener listener) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String line = ts + " " + text;
        if (buffer.length() > 0) buffer.append('\n');
        buffer.append(line);
        listener.onLog(line);
    }

    private static String firstLine(String raw) {
        if (raw == null) return "";
        int nl = raw.indexOf('\n');
        String first = nl > 0 ? raw.substring(0, nl) : raw;
        return first.length() > 140 ? first.substring(0, 140) + "..." : first;
    }
}
