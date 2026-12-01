package formula.bollo.config;

import java.util.Collection;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import org.springframework.cache.Cache;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.cache.CacheManager;
import org.springframework.cache.interceptor.KeyGenerator;
import org.springframework.cache.interceptor.SimpleKey;
import org.springframework.cache.transaction.TransactionAwareCacheManagerProxy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.core.Ordered;

import formula.bollo.utils.Constants;

@Configuration
@EnableCaching(order = Ordered.HIGHEST_PRECEDENCE)
public class CacheConfig implements CachingConfigurer {
    private final AtomicLong generation;

    public CacheConfig(AtomicLong statsCacheGeneration) {
        this.generation = statsCacheGeneration;
    }

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static AtomicLong statsCacheGeneration() {
        return new AtomicLong();
    }

    @Bean
    @Override
    public KeyGenerator keyGenerator() {
        return (target, method, args) -> new SimpleKey(generation.get(), target.getClass(), method, new SimpleKey(args));
    }

    @Bean
    static BeanPostProcessor transactionAwareCaches(AtomicLong statsCacheGeneration) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (!(bean instanceof CacheManager manager)) return bean;
                // La generación cambia dentro del borrado diferido, después del commit.
                return new TransactionAwareCacheManagerProxy(new CacheManager() {
                    @Override
                    public Cache getCache(String name) {
                        Cache cache = manager.getCache(name);
                        return cache != null && Constants.CACHE_STATS.equals(name)
                                ? new GenerationCache(cache, statsCacheGeneration) : cache;
                    }

                    @Override
                    public Collection<String> getCacheNames() {
                        return manager.getCacheNames();
                    }
                });
            }
        };
    }

    private record GenerationCache(Cache delegate, AtomicLong generation) implements Cache {
        @Override public String getName() { return delegate.getName(); }
        @Override public Object getNativeCache() { return delegate.getNativeCache(); }
        @Override public ValueWrapper get(Object key) { return delegate.get(key); }
        @Override public <T> T get(Object key, Class<T> type) { return delegate.get(key, type); }
        @Override public <T> T get(Object key, Callable<T> loader) { return delegate.get(key, loader); }
        @Override public CompletableFuture<?> retrieve(Object key) { return delegate.retrieve(key); }
        @Override public <T> CompletableFuture<T> retrieve(Object key, Supplier<CompletableFuture<T>> loader) {
            return delegate.retrieve(key, loader);
        }
        @Override public void put(Object key, Object value) { delegate.put(key, value); }
        @Override public ValueWrapper putIfAbsent(Object key, Object value) { return delegate.putIfAbsent(key, value); }
        @Override public void evict(Object key) { delegate.evict(key); }
        @Override public boolean evictIfPresent(Object key) { return delegate.evictIfPresent(key); }
        @Override public void clear() {
            delegate.clear();
            // Una carga iniciada antes del borrado solo puede repoblar su generación antigua.
            generation.incrementAndGet();
        }
        @Override public boolean invalidate() {
            boolean invalidated = delegate.invalidate();
            generation.incrementAndGet();
            return invalidated;
        }
    }
}
