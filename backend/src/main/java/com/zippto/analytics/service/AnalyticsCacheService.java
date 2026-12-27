package com.zippto.analytics.service;

import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Thread-safe, bounded, import-versioned read-through cache for immutable-until-reimport analytics queries.
 * Every cache key is strictly isolated by active import generation + endpoint namespace + exact canonical filter/args.
 */
@Service
public class AnalyticsCacheService {

    private static final int MAX_ENTRIES = 512;

    private final AtomicLong generation = new AtomicLong(1L);
    private final Map<String, Object> store = new ConcurrentHashMap<>(256);

    public long currentGeneration() {
        return generation.get();
    }

    public int size() {
        return store.size();
    }

    public void invalidateAll() {
        generation.incrementAndGet();
        store.clear();
    }

    @SuppressWarnings("unchecked")
    public <T> T getOrCompute(String namespace, String key, Supplier<T> loader) {
        long gen = generation.get();
        String fullKey = gen + "|" + namespace + "|" + (key == null ? "" : key);
        Object cached = store.get(fullKey);
        if (cached != null) {
            return (T) cached;
        }
        T computed = loader.get();
        if (computed != null && generation.get() == gen) {
            if (store.size() >= MAX_ENTRIES) {
                store.clear();
            }
            store.putIfAbsent(fullKey, computed);
        }
        return computed;
    }

    public static <T> T cached(AnalyticsCacheService cache, String namespace, String key, Supplier<T> loader) {
        if (cache == null) {
            return loader.get();
        }
        return cache.getOrCompute(namespace, key, loader);
    }
}
