package fr.hardel.transform;

public final class Shared {

    private Shared() {
    }

    public static Object wrap(Object collection) {
        return collection == null ? null : Facade.of(collection.getClass()).wrap(collection);
    }
}
