package fr.hardel.leafs.ticking;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public final class TestTickHandle extends TickHandle {
    private static final long PERIOD_NANOS = 50_000_000L;
    private final BooleanSupplier gate;
    private final Runnable body;
    private final Consumer<Runnable> waiting;
    private long ticks;

    public TestTickHandle(long id, Runnable body) {
        this(id, () -> true, body, Runnable::run);
    }

    TestTickHandle(long id, BooleanSupplier gate, Runnable body, Consumer<Runnable> waiting) {
        super(id, "test:world", 1, () -> PERIOD_NANOS);
        this.gate = gate;
        this.body = body;
        this.waiting = waiting;
    }

    @Override
    public long currentTick() {
        return ticks;
    }

    @Override
    protected long nextStartDelayNanos() {
        return PERIOD_NANOS;
    }

    @Override
    protected boolean tick() {
        if (!gate.getAsBoolean()) {
            return false;
        }

        ticks++;
        body.run();
        return true;
    }

    @Override
    protected void whenStartable(Runnable start) {
        waiting.accept(start);
    }
}
