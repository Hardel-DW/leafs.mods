package fr.hardel.leafs.chunk.owner;

import fr.hardel.leafs.Leafs;
import fr.hardel.leafs.LeafsConfig;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

public final class RegionInbox {
    public record Posted(int chunkX, int chunkZ, Work work, Runnable task) {}

    private final ArrayDeque<Posted> chunkWork = new ArrayDeque<>();
    private final ArrayDeque<Posted> gameWork = new ArrayDeque<>();
    private final Predicate<Posted> owns;
    private final Consumer<Posted> elsewhere;
    private boolean closed;

    public RegionInbox() {
        this(_ -> true, _ -> { });
    }

    public RegionInbox(Predicate<Posted> owns, Consumer<Posted> elsewhere) {
        this.owns = owns;
        this.elsewhere = elsewhere;
    }

    public synchronized boolean post(int chunkX, int chunkZ, Work work, Runnable task) {
        if (closed) {
            return false;
        }

        queueOf(work).addLast(new Posted(chunkX, chunkZ, work, task));
        return true;
    }

    public int drain() {
        return drain(Long.MAX_VALUE);
    }

    public int drain(long deadlineNanos) {
        return drain(chunkWork, deadlineNanos, Integer.MAX_VALUE) + drain(gameWork, deadlineNanos, Integer.MAX_VALUE);
    }

    public boolean pollChunkWork() {
        return drain(chunkWork, Long.MAX_VALUE, 1) > 0;
    }

    private int drain(ArrayDeque<Posted> queue, long deadlineNanos, int limit) {
        int planned;
        synchronized (this) {
            planned = Math.min(queue.size(), limit);
        }

        int ran = 0;
        while (ran < planned && System.nanoTime() < deadlineNanos) {
            Posted next;
            synchronized (this) {
                next = queue.pollFirst();
            }

            if (next == null) {
                break;
            }

            ran++;
            if (!owns.test(next)) {
                elsewhere.accept(next);
                continue;
            }

            long began = System.nanoTime();
            next.task().run();
            long took = System.nanoTime() - began;
            if (took >= LeafsConfig.get().debug().slowTaskNanos()) {
                String owner = next.task().getClass().getName();
                Leafs.LOGGER.warn("Inbox task at [{}, {}] took {} ms: {}", next.chunkX(), next.chunkZ(), took / 1_000_000L, owner.substring(owner.lastIndexOf('.') + 1));
            }
        }

        return ran;
    }

    public void close(Consumer<Posted> leftover) {
        List<Posted> mail;
        synchronized (this) {
            closed = true;
            mail = Stream.concat(chunkWork.stream(), gameWork.stream()).toList();
            chunkWork.clear();
            gameWork.clear();
        }

        mail.forEach(leftover);
    }

    public synchronized void handOver(Function<Posted, Optional<RegionInbox>> heirOf) {
        closed = true;
        Predicate<Posted> handed = posted -> heirOf.apply(posted).map(heir -> heir.post(posted.chunkX(), posted.chunkZ(), posted.work(), posted.task())).orElse(false);
        chunkWork.removeIf(handed);
        gameWork.removeIf(handed);
    }

    public synchronized int size() {
        return chunkWork.size() + gameWork.size();
    }

    private ArrayDeque<Posted> queueOf(Work work) {
        return work == Work.CHUNK ? chunkWork : gameWork;
    }
}
