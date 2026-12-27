package fr.hardel.leafs.thread;

import fr.hardel.leafs.tick.RegionBorrow;

import java.util.concurrent.CancellationException;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

public final class OwnWork {
    private static final long PARK_NANOS = 50_000L;
    private final BooleanSupplier pump;

    public OwnWork(BooleanSupplier pump) {
        this.pump = pump;
    }

    public void until(BooleanSupplier done) {
        until(done, () -> false);
    }

    public void until(BooleanSupplier done, BooleanSupplier help) {
        SerialEvents.released(() -> work(done, help));
    }

    private void work(BooleanSupplier done, BooleanSupplier help) {
        RegionBorrow borrow = RegionBorrow.current();
        Thread waiter = Thread.currentThread();
        while (!done.getAsBoolean()) {
            if (waiter.isInterrupted()) {
                throw new CancellationException("%s was interrupted during a Leafs wait".formatted(waiter.getName()));
            }

            boolean pumped = pump.getAsBoolean();
            boolean drained = borrow != null && borrow.pollInboxes();
            if (!pumped && !drained && !help.getAsBoolean()) {
                LockSupport.parkNanos(PARK_NANOS);
            }
        }
    }
}
