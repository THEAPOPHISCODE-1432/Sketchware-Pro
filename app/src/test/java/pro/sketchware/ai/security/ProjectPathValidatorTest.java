package pro.sketchware.ai.security;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ProjectPathValidatorTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void editablePaths_allowsJavaResourceInjectionAndKnownConfigs() {
        assertTrue(ProjectPathValidator.isEditablePath("files/java/MainActivity.java"));
        assertTrue(ProjectPathValidator.isEditablePath("files/resource/layout/main.xml"));
        assertTrue(ProjectPathValidator.isEditablePath("files/resource/values/colors.xml"));
        assertTrue(ProjectPathValidator.isEditablePath("Injection/androidmanifest/attributes.json"));
        assertTrue(ProjectPathValidator.isEditablePath("proguard-rules.pro"));
        assertTrue(ProjectPathValidator.isEditablePath("permission"));
    }

    @Test
    public void sensitiveAndInternalPaths_areBlocked() {
        assertTrue(ProjectPathValidator.isSensitivePath("files/assets/google-services.json"));
        assertTrue(ProjectPathValidator.isSensitivePath("files/resource/values/secrets.xml"));
        assertTrue(ProjectPathValidator.isSensitivePath("release.jks"));
        assertTrue(ProjectPathValidator.isSensitivePath("keystore/prod.keystore"));
        assertTrue(ProjectPathValidator.isSensitivePath(".env.production"));

        assertFalse(ProjectPathValidator.isEditablePath("files/assets/google-services.json"));
        assertFalse(ProjectPathValidator.isEditablePath("files/resource/values/secrets.xml"));
        assertFalse(ProjectPathValidator.isEditablePath("file"));
        assertFalse(ProjectPathValidator.isEditablePath("view"));
        assertFalse(ProjectPathValidator.isEditablePath("logic"));
        assertFalse(ProjectPathValidator.isEditablePath("project"));
        assertFalse(ProjectPathValidator.isEditablePath("files/library/jar/app.jar"));
        assertFalse(ProjectPathValidator.isEditablePath("files/resource/drawable/icon.png"));
    }

    @Test(expected = SecurityException.class)
    public void resolveSafeFile_rejectsTraversal() {
        ProjectPathValidator.resolveSafeFile(tempFolder.getRoot(), "../outside.txt");
    }

    @Test(expected = SecurityException.class)
    public void normalizeRelativePath_rejectsAbsolutePath() {
        ProjectPathValidator.normalizeRelativePath("/data/data/secret");
    }

    @Test(expected = SecurityException.class)
    public void requireEditablePath_blocksSensitiveCredentials() {
        ProjectPathValidator.requireEditablePath("files/resource/values/secrets.xml");
    }

    @Test(expected = IllegalArgumentException.class)
    public void decodeUtf8Safely_rejectsBinaryNullBytes() {
        byte[] binary = new byte[]{'a', 'b', 0, 'c'};
        ProjectPathValidator.decodeUtf8Safely(binary, "files/assets/data.txt");
    }

    @Test
    public void decodeUtf8Safely_acceptsValidText() {
        File root = tempFolder.getRoot();
        File target = ProjectPathValidator.resolveSafeFile(root, "files/java/Helper.java");
        assertTrue(target.getPath().startsWith(root.getPath()));
        String decoded = ProjectPathValidator.decodeUtf8Safely(
                "public class Helper {}".getBytes(StandardCharsets.UTF_8),
                "files/java/Helper.java");
        assertTrue(decoded.contains("Helper"));
    }
}
