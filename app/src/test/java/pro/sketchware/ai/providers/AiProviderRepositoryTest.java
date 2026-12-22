package pro.sketchware.ai.providers;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.junit.Test;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import pro.sketchware.ai.model.AiProviderConfig;
import pro.sketchware.ai.model.AiStudioSettings;
import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.ProviderPreset;
import pro.sketchware.ai.security.SecretStore;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AiProviderRepositoryTest {

    private static final class InMemoryConfigStorage implements AiProviderRepository.ConfigStorage {
        final Map<String, String> values = new HashMap<>();

        @Nullable
        @Override
        public String readString(@NonNull String key) {
            return values.get(key);
        }

        @Override
        public void writeString(@NonNull String key, @NonNull String value) {
            values.put(key, value);
        }
    }

    private static final class InMemorySecretStore implements SecretStore {
        final Map<String, String> secrets = new HashMap<>();

        @Override
        public void putSecret(@NonNull String key, @NonNull String value) {
            secrets.put(key, value);
        }

        @Nullable
        @Override
        public String getSecret(@NonNull String key) {
            return secrets.get(key);
        }

        @Override
        public void removeSecret(@NonNull String key) {
            secrets.remove(key);
        }

        @Override
        public void removeSecretsByPrefix(@NonNull String prefix) {
            Iterator<String> it = secrets.keySet().iterator();
            while (it.hasNext()) {
                if (it.next().startsWith(prefix)) {
                    it.remove();
                }
            }
        }

        @Override
        public boolean containsSecret(@NonNull String key) {
            return secrets.containsKey(key);
        }
    }

    @Test
    public void saveProvider_keepsSecretsOutOfPlaintextConfigStorage() {
        InMemoryConfigStorage configStorage = new InMemoryConfigStorage();
        InMemorySecretStore secretStore = new InMemorySecretStore();
        AiProviderRepository repo = new AiProviderRepository(configStorage, secretStore);

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-Tenant-Token", "tenant-secret-42");

        AiProviderConfig saved = repo.saveProvider(
                new AiProviderConfig.Builder()
                        .id("prov-1")
                        .name("My OpenAI")
                        .preset(ProviderPreset.OPENAI_COMPATIBLE)
                        .baseUrl("https://api.openai.com/v1/")
                        .modelId("gpt-4o-mini")
                        .authType(AuthType.BEARER_TOKEN)
                        .build(),
                "sk-top-secret-1234",
                false,
                headers
        );

        String storedJson = configStorage.readString("providers_json");
        assertNotNull(storedJson);
        assertFalse(storedJson.contains("sk-top-secret-1234"));
        assertFalse(storedJson.contains("tenant-secret-42"));
        assertEquals("https://api.openai.com/v1", saved.getBaseUrl());
        assertEquals("sk-top-secret-1234", repo.getApiKey("prov-1"));
        assertEquals("••••1234", repo.getMaskedApiKey("prov-1"));
        assertEquals("tenant-secret-42", repo.getCustomHeaders(saved).get("X-Tenant-Token"));
        assertNotNull(repo.getActiveProvider());
        assertEquals("prov-1", repo.getActiveProvider().getId());
    }

    @Test
    public void deleteProvider_cleansSecretsAndSwitchesActiveProvider() {
        InMemoryConfigStorage configStorage = new InMemoryConfigStorage();
        InMemorySecretStore secretStore = new InMemorySecretStore();
        AiProviderRepository repo = new AiProviderRepository(configStorage, secretStore);

        repo.saveProvider(new AiProviderConfig.Builder().id("p1").name("P1").build(), "secret-1", false, null);
        repo.saveProvider(new AiProviderConfig.Builder().id("p2").name("P2").build(), "secret-2", false, null);

        repo.deleteProvider("p1");
        assertNull(repo.getApiKey("p1"));
        assertFalse(repo.hasApiKey("p1"));
        assertEquals("p2", repo.getActiveProvider().getId());
    }

    @Test
    public void settings_persistsAndValidatesDefaults() {
        InMemoryConfigStorage configStorage = new InMemoryConfigStorage();
        InMemorySecretStore secretStore = new InMemorySecretStore();
        AiProviderRepository repo = new AiProviderRepository(configStorage, secretStore);

        AiStudioSettings updated = repo.getSettings().toBuilder()
                .systemPrompt("Custom prompt")
                .customInstructions("Use Material 3")
                .defaultTemperature(0.4)
                .defaultMaxTokens(8192)
                .defaultTimeoutSeconds(90)
                .autoBackupBeforeEdit(true)
                .requireApprovalBeforeEdit(true)
                .build();
        repo.saveSettings(updated);

        AiStudioSettings loaded = repo.getSettings();
        assertEquals("Custom prompt", loaded.getSystemPrompt());
        assertEquals("Use Material 3", loaded.getCustomInstructions());
        assertEquals(0.4, loaded.getDefaultTemperature(), 0.0001);
        assertEquals(8192, loaded.getDefaultMaxTokens());
        assertTrue(loaded.isRequireApprovalBeforeEdit());
    }
}
