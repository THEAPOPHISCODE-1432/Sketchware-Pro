package pro.sketchware.ai.network;

import androidx.annotation.NonNull;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Call;

/**
 * Handle for cancelling or awaiting an in-flight AI completion request.
 */
public final class AiChatHandle {

    private final Call call;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final CountDownLatch completedLatch = new CountDownLatch(1);

    AiChatHandle(@NonNull Call call) {
        this.call = call;
    }

    public void cancel() {
        cancelled.set(true);
        call.cancel();
    }

    public boolean isCancelled() {
        return cancelled.get() || call.isCanceled();
    }

    public boolean await(long timeout, TimeUnit unit) throws InterruptedException {
        return completedLatch.await(timeout, unit);
    }

    void markCompleted() {
        completedLatch.countDown();
    }
}
