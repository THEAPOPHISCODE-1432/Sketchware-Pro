package pro.sketchware.ai.providers;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import okhttp3.ResponseBody;
import pro.sketchware.ai.network.AiChatHandle;

/**
 * Manages active SSE / streaming handles, clean stream parsing, cancellation, and abrupt EOF detection.
 */
public final class StreamingManager {

    public interface SseEventConsumer {
        /**
         * @return true if the stream has reached its terminal event (e.g. [DONE] or message_stop).
         */
        boolean onEvent(@NonNull String eventName, @NonNull String dataPayload);
    }

    private final Map<String, AiChatHandle> activeStreams = new ConcurrentHashMap<>();

    public void register(@NonNull String key, @NonNull AiChatHandle handle) {
        activeStreams.put(key, handle);
    }

    public void unregister(@NonNull String key, @NonNull AiChatHandle handle) {
        activeStreams.remove(key, handle);
    }

    public boolean cancel(@NonNull String key) {
        AiChatHandle handle = activeStreams.remove(key);
        if (handle != null) {
            handle.cancel();
            return true;
        }
        return false;
    }

    public void cancelAll() {
        for (AiChatHandle handle : activeStreams.values()) {
            handle.cancel();
        }
        activeStreams.clear();
    }

    public int getActiveCount() {
        return activeStreams.size();
    }

    /**
     * Reads UTF-8 Server-Sent Events supporting both named events ({@code event: ...}) and
     * anonymous {@code data:} blocks, returning whether a clean terminal signal was received.
     */
    public static boolean readSseStream(@NonNull ResponseBody body,
                                        @NonNull AiChatHandle handle,
                                        @NonNull SseEventConsumer consumer) throws IOException {
        String currentEvent = "";
        StringBuilder dataBuffer = new StringBuilder();
        boolean terminalSeen = false;

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(body.byteStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (handle.isCancelled()) {
                    return false;
                }
                if (line.isEmpty()) {
                    if (dataBuffer.length() > 0) {
                        boolean done = consumer.onEvent(currentEvent, dataBuffer.toString());
                        dataBuffer.setLength(0);
                        currentEvent = "";
                        if (done) {
                            terminalSeen = true;
                            break;
                        }
                    } else {
                        currentEvent = "";
                    }
                    continue;
                }
                if (line.startsWith(":")) {
                    continue;
                }
                if (line.startsWith("event:")) {
                    currentEvent = line.substring(6).trim();
                    continue;
                }
                if (line.startsWith("data:")) {
                    if (dataBuffer.length() > 0) {
                        dataBuffer.append('\n');
                    }
                    dataBuffer.append(line.substring(5).trim());
                }
            }
        }

        if (!terminalSeen && !handle.isCancelled() && dataBuffer.length() > 0) {
            terminalSeen = consumer.onEvent(currentEvent, dataBuffer.toString());
        }
        return terminalSeen;
    }

    /**
     * Reads raw text already buffered when a proxy omits text/event-stream headers.
     */
    public static boolean readBufferedSse(@NonNull String raw,
                                          @NonNull AiChatHandle handle,
                                          @NonNull SseEventConsumer consumer) {
        String currentEvent = "";
        StringBuilder dataBuffer = new StringBuilder();
        boolean terminalSeen = false;
        for (String line : raw.split("\\r?\\n")) {
            if (handle.isCancelled()) return false;
            if (line.isEmpty()) {
                if (dataBuffer.length() > 0) {
                    boolean done = consumer.onEvent(currentEvent, dataBuffer.toString());
                    dataBuffer.setLength(0);
                    currentEvent = "";
                    if (done) {
                        terminalSeen = true;
                        break;
                    }
                } else {
                    currentEvent = "";
                }
                continue;
            }
            if (line.startsWith("event:")) {
                currentEvent = line.substring(6).trim();
            } else if (line.startsWith("data:")) {
                if (dataBuffer.length() > 0) dataBuffer.append('\n');
                dataBuffer.append(line.substring(5).trim());
            }
        }
        if (!terminalSeen && !handle.isCancelled() && dataBuffer.length() > 0) {
            terminalSeen = consumer.onEvent(currentEvent, dataBuffer.toString());
        }
        return terminalSeen;
    }

    @Nullable
    public static String nullableTrim(@Nullable String s) {
        return s == null ? null : s.trim();
    }
}
