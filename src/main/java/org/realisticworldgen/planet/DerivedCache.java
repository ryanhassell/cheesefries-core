package org.realisticworldgen.planet;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Single-builder storage for immutable objects derived from one planet.
 *
 * <p>Completed reads are lock-free. Construction flights are installed with {@link ConcurrentHashMap#putIfAbsent}, never
 * from a map callback, because a derived constructor may request another derived kind. Exactly the thread that installed a
 * flight invokes the factory; other callers await its completed value. An object is published only after its constructor
 * returns. A failed factory publishes nothing, wakes waiters with the same failure and leaves the kind retryable.</p>
 *
 * <p>The dependency graph of kinds using this cache must be acyclic. Same-thread recursion for one kind is detected and
 * rejected, but this deliberately small helper is not a general cross-thread wait-graph detector. Factories must also not
 * acquire external locks in an order that can be inverted by another derived factory. Those are construction-graph
 * contracts, not conditions this cache can repair.</p>
 */
final class DerivedCache {
    private static final class Flight<T> {
        final Thread owner;
        final CompletableFuture<T> future=new CompletableFuture<>();
        Flight(Thread owner){this.owner=owner;}
    }

    private final ConcurrentHashMap<Class<?>,Object> completed=new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Class<?>,Flight<?>> flights=new ConcurrentHashMap<>();
    private final ThreadLocal<ArrayDeque<Class<?>>> constructing=ThreadLocal.withInitial(ArrayDeque::new);

    /** Returns the completed canonical value, or null while absent or still under construction. */
    <T> T get(Class<T> kind) {
        Objects.requireNonNull(kind,"missing derived kind");
        Object value=completed.get(kind);
        return value==null?null:kind.cast(value);
    }

    /** Legacy canonicalization for callers that have already built their value. */
    <T> T putIfAbsent(Class<T> kind,T built) {
        Objects.requireNonNull(kind,"missing derived kind");
        T value=kind.cast(Objects.requireNonNull(built,"missing derived value"));
        Object raced=completed.putIfAbsent(kind,value);
        return raced==null?value:kind.cast(raced);
    }

    /** Builds this kind once, or waits for the thread already building it. */
    <T> T getOrBuild(Class<T> kind,Supplier<? extends T> factory) {
        Objects.requireNonNull(kind,"missing derived kind");
        Objects.requireNonNull(factory,"missing derived factory");
        T ready=get(kind);
        if(ready!=null)return ready;

        var offered=new Flight<T>(Thread.currentThread());
        Flight<?> raced=flights.putIfAbsent(kind,offered);
        if(raced!=null) {
            if(raced.owner==Thread.currentThread())
                throw new IllegalStateException("recursive derived construction for "+kind.getName());
            return await(kind,raced);
        }

        var stack=constructing.get();
        if(stack.contains(kind)) {
            flights.remove(kind,offered);
            throw new IllegalStateException("recursive derived construction for "+kind.getName());
        }
        stack.push(kind);
        try {
            // A legacy caller may have published after our initial read but before this flight was installed.
            ready=get(kind);
            if(ready==null)ready=putIfAbsent(kind,kind.cast(
                Objects.requireNonNull(factory.get(),"derived factory returned null")));
            offered.future.complete(ready);
            return ready;
        } catch(Throwable failure) {
            // A waiter can retry as soon as it sees the failure. Retire this flight before
            // waking it, or the retry can join the same failed future a second time.
            // The conditional removal in finally cannot evict a replacement flight.
            flights.remove(kind,offered);
            offered.future.completeExceptionally(failure);
            return throwFailure(failure);
        } finally {
            Class<?> popped=stack.pop();
            if(popped!=kind)throw new IllegalStateException("derived construction stack is corrupt");
            if(stack.isEmpty())constructing.remove();
            flights.remove(kind,offered);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T await(Class<T> kind,Flight<?> flight) {
        try {
            return kind.cast(CacheWait.join(((Flight<Object>)flight).future));
        } catch(CompletionException failure) {
            return throwFailure(failure.getCause()==null?failure:failure.getCause());
        }
    }

    private static <T> T throwFailure(Throwable failure) {
        if(failure instanceof RuntimeException runtime)throw runtime;
        if(failure instanceof Error error)throw error;
        throw new CompletionException(failure);
    }
}
