package pro.sketchware.ai.build;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.HashMap;
import java.util.Map;

import pro.sketchware.ai.model.BuildRecord;
import pro.sketchware.ai.model.BuildStatus;
import pro.sketchware.ai.model.BuildType;
import pro.sketchware.ai.model.SigningConfig;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.security.SecretStore;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class BuildManagersAndSigningTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private static final class MapStorage implements AiProviderRepository.ConfigStorage {
        final Map<String, String> map = new HashMap<>();

        @Override
        public String readString(String key) {
            return map.get(key);
        }

        @Override
        public void writeString(String key, String value) {
            map.put(key, value);
        }
    }

    private static final class MapSecretStore implements SecretStore {
        final Map<String, String> secrets = new HashMap<>();

        @Override
        public void putSecret(String key, String value) {
            secrets.put(key, value);
        }

        @Override
        public String getSecret(String key) {
            return secrets.get(key);
        }

        @Override
        public boolean containsSecret(String key) {
            return secrets.containsKey(key);
        }

        @Override
        public void removeSecret(String key) {
            secrets.remove(key);
        }

        @Override
        public void removeSecretsByPrefix(String prefix) {
            secrets.keySet().removeIf(k -> k.startsWith(prefix));
        }
    }

    @Test
    public void buildHistory_persistsCapsAndRejectsTraversal() {
        BuildHistoryRepository repo = new BuildHistoryRepository(
                new BuildHistoryRepository.FileHistoryStorage(tempFolder.getRoot())
        );

        for (int i = 1; i <= 30; i++) {
            repo.appendBuild(new BuildRecord.Builder("601")
                    .buildType(BuildType.DEBUG_APK)
                    .status(i % 2 == 0 ? BuildStatus.SUCCESS : BuildStatus.FAILED)
                    .versionName("1.0." + i)
                    .versionCode(String.valueOf(i))
                    .summaryMessage("Build #" + i)
                    .build());
        }

        var list = repo.listBuilds("601");
        assertEquals(BuildHistoryRepository.MAX_RECORDS_PER_PROJECT, list.size());
        assertEquals("Build #30", list.get(0).getSummaryMessage());

        repo.clearHistory("601");
        assertTrue(repo.listBuilds("601").isEmpty());
    }

    @Test(expected = IllegalArgumentException.class)
    public void buildHistory_rejectsPathTraversalProjectId() {
        new BuildHistoryRepository.FileHistoryStorage(tempFolder.getRoot()).read("../bad");
    }

    @Test
    public void signingConfigRepository_isolatesPasswordsInSecretStore() {
        MapStorage cfgStore = new MapStorage();
        MapSecretStore secretStore = new MapSecretStore();
        SigningConfigRepository repo = new SigningConfigRepository(cfgStore, secretStore);

        SigningConfig cfg = new SigningConfig.Builder()
                .keystorePath("/sdcard/sketchware/keystore/release.jks")
                .aliasName("my_release_key")
                .signatureAlgorithm("SHA256withRSA")
                .useTestkeyFallback(false)
                .build();

        repo.saveConfig("601", cfg, "store-pass-999", "key-pass-888", false);

        String storedJson = cfgStore.map.get("signing_config:601");
        assertFalse(storedJson.contains("store-pass-999"));
        assertFalse(storedJson.contains("key-pass-888"));
        assertTrue(repo.hasPasswordsSaved("601"));
        assertEquals("store-pass-999", repo.getStorePassword("601"));
        assertEquals("key-pass-888", repo.getKeyPassword("601"));

        repo.saveConfig("601", cfg, null, null, true);
        assertFalse(repo.hasPasswordsSaved("601"));
        assertNull(repo.getStorePassword("601"));
    }

    @Test
    public void projectVersionManager_readsUpdatesAndValidatesVersions() {
        Map<String, HashMap<String, Object>> store = new HashMap<>();
        HashMap<String, Object> initial = new HashMap<>();
        initial.put("sc_id", "601");
        initial.put("sc_ver_code", "3");
        initial.put("sc_ver_name", "1.2.0");
        store.put("601", initial);

        ProjectVersionManager mgr = new ProjectVersionManager(new ProjectVersionManager.MetadataBackend() {
            @Override
            public HashMap<String, Object> readProjectMetadata(String scId) {
                return store.get(scId);
            }

            @Override
            public void writeProjectMetadata(String scId, HashMap<String, Object> metadata) {
                store.put(scId, metadata);
            }
        });

        ProjectVersionManager.VersionInfo read = mgr.readVersion("601");
        assertEquals(3, read.versionCode);
        assertEquals("1.2.0", read.versionName);

        ProjectVersionManager.VersionInfo bumped = mgr.updateVersion("601", 4, "1.3.0");
        assertEquals(4, bumped.versionCode);
        assertEquals("1.3.0", bumped.versionName);
        assertEquals("4", store.get("601").get("sc_ver_code"));

        boolean rejected = false;
        try {
            mgr.updateVersion("601", 0, "1.3.0");
        } catch (IllegalArgumentException e) {
            rejected = true;
        }
        assertTrue(rejected);
    }
}
