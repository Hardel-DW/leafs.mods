package fr.hardel.transform;

public interface SharedCollection {
    Object leafs$snapshot();

    void leafs$changed();
}
