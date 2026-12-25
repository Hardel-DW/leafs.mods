package fr.hardel.leafs.thread;

public final class RegionWorker extends LeafsThread {
    public RegionWorker(Runnable loop, int index) {
        super(loop, "Region Worker", index);
    }

    @Override
    boolean runsGame() {
        return true;
    }
}
