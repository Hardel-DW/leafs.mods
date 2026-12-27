package fr.hardel.leafs.tick;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.function.Supplier;

public final class TickEpochs {
    public static final int SERVER = 0;
    private static final long CLOSED = Long.MAX_VALUE;
    private final AtomicLong clock = new AtomicLong();
    private final AtomicLongArray open;
    private final Runnable drain;

    public TickEpochs(int workers, Runnable drain) {
        this.open = new AtomicLongArray(workers + 1);
        this.drain = drain;
        for (int slot = 0; slot < open.length(); slot++) {
            open.set(slot, CLOSED);
        }
    }

    public int workers() {
        return open.length() - 1;
    }

    public <T> T during(int slot, Supplier<T> tick) {
        open(slot);
        try {
            return tick.get();
        } finally {
            close(slot);
        }
    }

    public void open(int worker) {
        open.set(worker, clock.get());
        clock.incrementAndGet();
    }

    public void close(int worker) {
        open.set(worker, CLOSED);
        drain.run();
    }

    public long now() {
        return clock.get();
    }

    public long oldestOpen() {
        long oldest = clock.get() + 1;
        for (int slot = 0; slot < open.length(); slot++) {
            oldest = Math.min(oldest, open.get(slot));
        }

        return oldest;
    }
}
