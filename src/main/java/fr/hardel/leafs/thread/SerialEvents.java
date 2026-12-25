package fr.hardel.leafs.thread;

import java.util.concurrent.locks.ReentrantLock;

public final class SerialEvents {
    private static final ReentrantLock DELIVERY = new ReentrantLock();

    private SerialEvents() {}

    public static void deliver(Runnable event) {
        DELIVERY.lock();
        try {
            event.run();
        } finally {
            DELIVERY.unlock();
        }
    }

    public static void released(Runnable wait) {
        int held = DELIVERY.getHoldCount();
        for (int hold = 0; hold < held; hold++) {
            DELIVERY.unlock();
        }

        try {
            wait.run();
        } finally {
            for (int hold = 0; hold < held; hold++) {
                DELIVERY.lock();
            }
        }
    }
}
