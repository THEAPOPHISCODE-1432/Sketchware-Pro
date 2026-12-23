package pro.sketchware.ai.agents;

import android.content.Context;

import androidx.annotation.NonNull;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import pro.sketchware.ai.providers.AiProviderRepository;

/**
 * Persists per-agent enablement, runtime target, working directory, and approval policies.
 */
public final class AgentRegistry {

    private static final String KEY_AGENT_CONFIGS = "ai_hub_agent_configs_v1";
    private final AiProviderRepository.ConfigStorage storage;
    private final Gson gson = new Gson();
    private final Object lock = new Object();

    public AgentRegistry(@NonNull Context context) {
        this(new AiProviderRepository.SharedPrefsConfigStorage(context));
    }

    public AgentRegistry(@NonNull AiProviderRepository.ConfigStorage storage) {
        this.storage = storage;
    }

    @NonNull
    public List<AgentConfigState> listAgents() {
        Map<String, AgentConfigState> stored = loadMap();
        List<AgentConfigState> out = new ArrayList<>();
        for (AgentKind kind : AgentKind.values()) {
            AgentConfigState cfg = stored.get(kind.getId());
            out.add(cfg != null ? cfg : AgentConfigState.defaultFor(kind));
        }
        return out;
    }

    @NonNull
    public AgentConfigState getAgent(@NonNull AgentKind kind) {
        Map<String, AgentConfigState> stored = loadMap();
        AgentConfigState cfg = stored.get(kind.getId());
        return cfg != null ? cfg : AgentConfigState.defaultFor(kind);
    }

    public void saveAgent(@NonNull AgentConfigState state) {
        synchronized (lock) {
            Map<String, AgentConfigState> stored = loadMap();
            stored.put(state.getKind().getId(), state.toBuilder().updatedAtMs(System.currentTimeMillis()).build());
            storage.writeString(KEY_AGENT_CONFIGS, gson.toJson(stored));
        }
    }

    private Map<String, AgentConfigState> loadMap() {
        synchronized (lock) {
            String raw = storage.readString(KEY_AGENT_CONFIGS);
            Map<String, AgentConfigState> map = new LinkedHashMap<>();
            if (raw == null || raw.trim().isEmpty()) {
                return map;
            }
            try {
                Type type = new TypeToken<Map<String, AgentConfigState>>() {
                }.getType();
                Map<String, AgentConfigState> parsed = gson.fromJson(raw, type);
                if (parsed != null) {
                    map.putAll(parsed);
                }
            } catch (RuntimeException ignored) {
            }
            return map;
        }
    }
}
