package pro.sketchware.ai.providers;

import androidx.annotation.NonNull;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks per-provider session request count, cumulative token usage, and last observed latency.
 */
public final class SessionUsageTracker {

    public static final class ProviderUsageStats {
        public final int requests;
        public final long promptTokens;
        public final long completionTokens;
        public final long totalTokens;
        public final long lastLatencyMs;

        public ProviderUsageStats(int requests,
                                  long promptTokens,
                                  long completionTokens,
                                  long totalTokens,
                                  long lastLatencyMs) {
            this.requests = requests;
            this.promptTokens = promptTokens;
            this.completionTokens = completionTokens;
            this.totalTokens = totalTokens;
            this.lastLatencyMs = lastLatencyMs;
        }
    }

    private static final SessionUsageTracker INSTANCE = new SessionUsageTracker();
    private final Map<String, ProviderUsageStats> statsByProvider = new ConcurrentHashMap<>();

    public static SessionUsageTracker getInstance() {
        return INSTANCE;
    }

    public void record(@NonNull String providerId,
                       int promptTokens,
                       int completionTokens,
                       int totalTokens,
                       long latencyMs) {
        statsByProvider.compute(providerId, (id, cur) -> {
            long effectiveTotal = totalTokens > 0 ? totalTokens : (promptTokens + completionTokens);
            if (cur == null) {
                return new ProviderUsageStats(1, promptTokens, completionTokens, effectiveTotal, latencyMs);
            }
            return new ProviderUsageStats(
                    cur.requests + 1,
                    cur.promptTokens + promptTokens,
                    cur.completionTokens + completionTokens,
                    cur.totalTokens + effectiveTotal,
                    latencyMs > 0 ? latencyMs : cur.lastLatencyMs
            );
        });
    }

    @NonNull
    public ProviderUsageStats getStats(@NonNull String providerId) {
        ProviderUsageStats stats = statsByProvider.get(providerId);
        return stats != null ? stats : new ProviderUsageStats(0, 0L, 0L, 0L, 0L);
    }

    @NonNull
    public String formatCompactSummary(@NonNull String providerId) {
        ProviderUsageStats s = getStats(providerId);
        if (s.requests == 0) {
            return "";
        }
        String tokText = s.totalTokens >= 1000
                ? String.format(Locale.ROOT, "%.1fK", s.totalTokens / 1000.0)
                : String.valueOf(s.totalTokens);
        String latText = s.lastLatencyMs > 0 ? (" • " + s.lastLatencyMs + " ms") : "";
        return s.requests + " req • " + tokText + " tok" + latText;
    }

    public void clear(@NonNull String providerId) {
        statsByProvider.remove(providerId);
    }
}
