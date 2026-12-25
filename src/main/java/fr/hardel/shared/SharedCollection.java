package fr.hardel.shared;

public interface SharedCollection {
    Object leafs$snapshot();

    void leafs$changed();
}
