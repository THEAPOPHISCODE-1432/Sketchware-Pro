package pro.sketchware.ai.auth;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;

import pro.sketchware.ai.model.AiProviderConfig;

/**
 * Coordinates in-flight PKCE OAuth authorization transactions across browser redirects
 * and handles Process-death resilient storage of ephemeral state & PKCE code_verifier.
 */
public final class OAuthCallbackDispatcher {

    public interface CallbackListener {
        void onOAuthCallbackReceived(@NonNull String callbackUri);
    }

    public static final class PendingTransaction {
        public final AiProviderConfig draftConfig;
        public final String state;
        public final String codeVerifier;
        public final String redirectUri;
        public final long createdAtMs;

        public PendingTransaction(AiProviderConfig draftConfig,
                                  String state,
                                  String codeVerifier,
                                  String redirectUri,
                                  long createdAtMs) {
            this.draftConfig = draftConfig;
            this.state = state;
            this.codeVerifier = codeVerifier;
            this.redirectUri = redirectUri;
            this.createdAtMs = createdAtMs;
        }
    }

    private static final String PREFS_NAME = "ai_oauth_pending_tx";
    private static final String KEY_PENDING_TX_JSON = "pending_tx";
    private static final String KEY_PENDING_CALLBACK_URI = "pending_callback_uri";
    private static final Gson GSON = new Gson();
    private static final Object LOCK = new Object();

    @Nullable
    private static String inMemoryPendingUri;
    @Nullable
    private static CallbackListener activeListener;

    private OAuthCallbackDispatcher() {
    }

    public static void savePendingTransaction(@NonNull Context context, @NonNull PendingTransaction tx) {
        synchronized (LOCK) {
            SharedPreferences prefs = context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit().putString(KEY_PENDING_TX_JSON, GSON.toJson(tx)).apply();
        }
    }

    @Nullable
    public static PendingTransaction getPendingTransaction(@NonNull Context context) {
        synchronized (LOCK) {
            SharedPreferences prefs = context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String raw = prefs.getString(KEY_PENDING_TX_JSON, null);
            if (raw == null || raw.isEmpty()) return null;
            try {
                PendingTransaction tx = GSON.fromJson(raw, PendingTransaction.class);
                // Expire transactions older than 15 minutes
                if (tx == null || (System.currentTimeMillis() - tx.createdAtMs) > 900_000L) {
                    clearPendingTransaction(context);
                    return null;
                }
                return tx;
            } catch (RuntimeException e) {
                clearPendingTransaction(context);
                return null;
            }
        }
    }

    public static void clearPendingTransaction(@NonNull Context context) {
        synchronized (LOCK) {
            SharedPreferences prefs = context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit().remove(KEY_PENDING_TX_JSON).remove(KEY_PENDING_CALLBACK_URI).apply();
            inMemoryPendingUri = null;
        }
    }

    public static void dispatchCallback(@NonNull Context context, @NonNull String callbackUri) {
        CallbackListener listenerSnapshot;
        synchronized (LOCK) {
            inMemoryPendingUri = callbackUri;
            context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_PENDING_CALLBACK_URI, callbackUri)
                    .apply();
            listenerSnapshot = activeListener;
        }
        if (listenerSnapshot != null) {
            listenerSnapshot.onOAuthCallbackReceived(callbackUri);
        }
    }

    @Nullable
    public static String consumePendingCallback(@NonNull Context context) {
        synchronized (LOCK) {
            String uri = inMemoryPendingUri;
            inMemoryPendingUri = null;
            SharedPreferences prefs = context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            if (uri == null || uri.isEmpty()) {
                uri = prefs.getString(KEY_PENDING_CALLBACK_URI, null);
            }
            prefs.edit().remove(KEY_PENDING_CALLBACK_URI).apply();
            return uri;
        }
    }

    public static void setListener(@Nullable CallbackListener listener) {
        synchronized (LOCK) {
            activeListener = listener;
        }
    }
}
