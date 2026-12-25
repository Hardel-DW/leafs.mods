package fr.hardel.excess;

import it.unimi.dsi.fastutil.objects.AbstractObjectSet;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectSpliterator;
import it.unimi.dsi.fastutil.objects.ObjectSpliterators;
import org.jspecify.annotations.NonNull;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Function;

final class ConcurrentEntries<E, K, V> extends AbstractObjectSet<E> {
    private final ConcurrentHashMap<K, V> map;
    private final Function<Object, V> lookup;
    private final BiFunction<K, V, E> conversion;

    ConcurrentEntries(ConcurrentHashMap<K, V> map, Function<Object, V> lookup, BiFunction<K, V, E> conversion) {
        this.map = map;
        this.lookup = lookup;
        this.conversion = conversion;
    }

    @Override
    public @NonNull ObjectIterator<E> iterator() {
        Iterator<Map.Entry<K, V>> backing = map.entrySet().iterator();
        return new ObjectIterator<>() {
            @Override
            public boolean hasNext() {
                return backing.hasNext();
            }

            @Override
            public E next() {
                Map.Entry<K, V> entry = backing.next();
                return conversion.apply(entry.getKey(), entry.getValue());
            }
        };
    }

    @Override
    public @NonNull ObjectSpliterator<E> spliterator() {
        return ObjectSpliterators.asSpliteratorUnknownSize(iterator(), 0);
    }

    @Override
    public int size() {
        return map.size();
    }

    @Override
    public boolean contains(Object object) {
        return object instanceof Map.Entry<?, ?> entry && entry.getKey() != null && entry.getValue() != null && entry.getValue().equals(lookup.apply(entry.getKey()));
    }
}
