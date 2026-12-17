package com.testpilot.analyzer.graph;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Class-level dependency graph of one project version.
 *
 * <p>An edge {@code A -> B} means "a change in B can affect A". Two kinds:
 * <ul>
 *   <li>{@link EdgeKind#USES}: A's code mentions B (field type, call, import, annotation, ...).</li>
 *   <li>{@link EdgeKind#SUBTYPE}: B implements or extends A. Added so that code using an
 *       interface also depends on its implementations. Example: {@code PaymentService} uses the
 *       interface {@code PaymentGateway}; at runtime it may call {@code StripeGateway}. With the
 *       edge {@code PaymentGateway -> StripeGateway}, a change in {@code StripeGateway} reaches
 *       {@code PaymentService} and its tests. Only added when the subclass is production code. This is deliberately conservative.</li>
 * </ul>
 */
public final class DependencyGraph {

    public enum EdgeKind { USES, SUBTYPE }

    private final Map<String, Map<String, EdgeKind>> outgoing = new TreeMap<>();
    private final Map<String, Map<String, EdgeKind>> incoming = new TreeMap<>();

    void addNode(String fqn) {
        outgoing.computeIfAbsent(fqn, k -> new LinkedHashMap<>());
        incoming.computeIfAbsent(fqn, k -> new LinkedHashMap<>());
    }

    void addEdge(String from, String to, EdgeKind kind) {
        if (from.equals(to)) {
            return;
        }
        addNode(from);
        addNode(to);
        // USES wins over SUBTYPE when both exist: it is the more direct explanation.
        outgoing.get(from).merge(to, kind, (a, b) -> a == EdgeKind.USES || b == EdgeKind.USES ? EdgeKind.USES : a);
        incoming.get(to).merge(from, kind, (a, b) -> a == EdgeKind.USES || b == EdgeKind.USES ? EdgeKind.USES : a);
    }

    public Set<String> nodes() {
        return Collections.unmodifiableSet(outgoing.keySet());
    }

    /** Classes that {@code fqn} depends on. */
    public Map<String, EdgeKind> dependenciesOf(String fqn) {
        return Collections.unmodifiableMap(outgoing.getOrDefault(fqn, Map.of()));
    }

    /** Classes that depend on {@code fqn} (its "fan-in"). */
    public Map<String, EdgeKind> dependentsOf(String fqn) {
        return Collections.unmodifiableMap(incoming.getOrDefault(fqn, Map.of()));
    }

    public int edgeCount() {
        return outgoing.values().stream().mapToInt(Map::size).sum();
    }
}
