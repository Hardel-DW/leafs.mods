package fr.hardel.leafs.access;

public interface SavedEpochAccess {

    long leafs$savedEpoch();

    void leafs$markSaved(long epoch);
}
