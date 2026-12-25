package fr.hardel.excess;

import it.unimi.dsi.fastutil.ints.AbstractInt2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectFunction;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectCollection;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import org.jspecify.annotations.NonNull;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.IntFunction;

public final class ConcurrentInt2ObjectMap<V> extends AbstractInt2ObjectMap<V> {
    private final ConcurrentHashMap<Integer, V> map = new ConcurrentHashMap<>();
    private final ConcurrentValues<V> values = new ConcurrentValues<>(map);

    @Override
    public V get(int key) {
        return orDefault(map.get(key));
    }

    @Override
    public V put(int key, V value) {
        return orDefault(map.put(key, value));
    }

    @Override
    public V remove(int key) {
        return orDefault(map.remove(key));
    }

    @Override
    public V putIfAbsent(int key, V value) {
        return orDefault(map.putIfAbsent(key, value));
    }

    @Override
    public boolean remove(int key, Object value) {
        return map.remove(key, value);
    }

    @Override
    public boolean replace(int key, V oldValue, V newValue) {
        return map.replace(key, oldValue, newValue);
    }

    @Override
    public V replace(int key, V value) {
        return orDefault(map.replace(key, value));
    }

    @Override
    public V computeIfAbsent(int key, IntFunction<? extends V> mapping) {
        return orDefault(map.computeIfAbsent(key, mapping::apply));
    }

    @Override
    public V computeIfAbsent(int key, Int2ObjectFunction<? extends V> mapping) {
        return orDefault(map.computeIfAbsent(key, boxed -> mapping.get((int) boxed)));
    }

    @Override
    public V computeIfPresent(int key, BiFunction<? super Integer, ? super V, ? extends V> remapping) {
        return orDefault(map.computeIfPresent(key, remapping));
    }

    @Override
    public V compute(int key, BiFunction<? super Integer, ? super V, ? extends V> remapping) {
        return orDefault(map.compute(key, remapping));
    }

    @Override
    public V merge(int key, V value, BiFunction<? super V, ? super V, ? extends V> remapping) {
        return orDefault(map.merge(key, value, remapping));
    }

    @Override
    public void replaceAll(BiFunction<? super Integer, ? super V, ? extends V> function) {
        map.replaceAll(function);
    }

    private V orDefault(V value) {
        return value == null ? defaultReturnValue() : value;
    }

    @Override
    public boolean containsKey(int key) {
        return map.containsKey(key);
    }

    @Override
    public boolean containsValue(Object value) {
        return map.containsValue(value);
    }

    @Override
    public int size() {
        return map.size();
    }

    @Override
    public boolean isEmpty() {
        return map.isEmpty();
    }

    @Override
    public void clear() {
        map.clear();
    }

    @Override
    public @NonNull ObjectCollection<V> values() {
        return values;
    }

    @Override
    public ObjectSet<Int2ObjectMap.Entry<V>> int2ObjectEntrySet() {
        return new ConcurrentEntries<>(map, map::get, BasicEntry::new);
    }
}
