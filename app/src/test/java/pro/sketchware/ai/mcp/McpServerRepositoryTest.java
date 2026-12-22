package pro.sketchware.ai.mcp;

import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import pro.sketchware.ai.model.AuthType;
import pro.sketchware.ai.model.McpServerConfig;
import pro.sketchware.ai.model.McpTransportType;
import pro.sketchware.ai.providers.AiProviderRepository;
import pro.sketchware.ai.security.SecretStore;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class McpServerRepositoryTest {

    private static final class InMemoryConfigStorage implements AiProviderRepository.ConfigStorage {
        final Map<String, String> store = new HashMap<>();

        @Override
        public String readString(String key) {
            return store.get(key);
        }

        @Override
        public void writeString(String key, String value) {
            store.put(key, value);
        }
    }

    private static final class InMemorySecretStore implements SecretStore {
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
    public void saveAndDelete_isolatesCredentialsInSecretStore() {
        InMemoryConfigStorage cfgStorage = new InMemoryConfigStorage();
        InMemorySecretStore secretStore = new InMemorySecretStore();
        McpServerRepository repo = new McpServerRepository(cfgStorage, secretStore);

        McpServerConfig config = new McpServerConfig.Builder()
                .name("Android Docs MCP")
                .serverUrl("https://mcp.example.com/mcp")
                .transportType(McpTransportType.STREAMABLE_HTTP)
                .authType(AuthType.BEARER_TOKEN)
                .build();

        McpServerConfig saved = repo.saveServer(
                config,
                "mcp_secret_token_42",
                false,
                Map.of("X-Tenant", "tenant-secret")
        );

        String storedJson = cfgStorage.store.get("mcp_servers_json");
        assertFalse(storedJson.contains("mcp_secret_token_42"));
        assertFalse(storedJson.contains("tenant-secret"));
        assertEquals("mcp_secret_token_42", repo.getApiKey(saved.getId()));
        assertEquals("tenant-secret", repo.getCustomHeaders(saved).get("X-Tenant"));

        List<McpServerConfig> list = repo.listServers();
        assertEquals(1, list.size());

        repo.deleteServer(saved.getId());
        assertTrue(repo.listServers().isEmpty());
        assertFalse(repo.hasApiKey(saved.getId()));
        assertTrue(secretStore.secrets.isEmpty());
    }

    @Test(expected = IllegalArgumentException.class)
    public void validateServer_blocksStdioTransportInAndroidSandbox() {
        McpServerConfig stdio = new McpServerConfig.Builder()
                .name("Local Shell")
                .serverUrl("https://mcp.example.com/mcp")
                .transportType(McpTransportType.STDIO)
                .build();
        McpServerRepository.validateServer(stdio, null);
    }

    @Test(expected = IllegalArgumentException.class)
    public void validateServer_blocksRemoteCleartextHttp() {
        McpServerConfig httpRemote = new McpServerConfig.Builder()
                .name("Insecure MCP")
                .serverUrl("http://remote-mcp.example.com/mcp")
                .allowLocalCleartext(false)
                .build();
        McpServerRepository.validateServer(httpRemote, null);
    }
}
