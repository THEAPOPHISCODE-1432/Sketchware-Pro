package pro.sketchware.ai.network;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.Call;

/**
 * Handle for cancelling or awaiting an in-flight AI completion request across any adapter.
 */
public final class AiChatHandle {

    private final AtomicReference<Call> callRef = new AtomicReference<>();
    private final AtomicReference<Runnable> cancelHook = new AtomicReference<>();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final CountDownLatch completedLatch = new CountDownLatch(1);

    public AiChatHandle() {
    }

    public AiChatHandle(@NonNull Call call) {
        this.callRef.set(call);
    }

    public void attachCall(@NonNull Call call) {
        this.callRef.set(call);
        if (cancelled.get()) {
            call.cancel();
        }
    }

    public void setCancelHook(@Nullable Runnable hook) {
        this.cancelHook.set(hook);
        if (cancelled.get() && hook != null) {
            hook.run();
        }
    }

    public void cancel() {
        cancelled.set(true);
        Call call = callRef.get();
        if (call != null) {
            call.cancel();
        }
        Runnable hook = cancelHook.get();
        if (hook != null) {
            hook.run();
        }
    }

    public boolean isCancelled() {
        Call call = callRef.get();
        return cancelled.get() || (call != null && call.isCanceled());
    }

    public boolean await(long timeout, TimeUnit unit) throws InterruptedException {
        return completedLatch.await(timeout, unit);
    }

    public void markCompleted() {
        completedLatch.countDown();
    }
}
