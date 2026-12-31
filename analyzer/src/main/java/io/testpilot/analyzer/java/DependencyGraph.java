package io.testpilot.analyzer.java;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Static class dependency graph: an edge A -> B means class A uses class B.
 *
 * <p>Example: {@code OrderServiceTest -> OrderService -> OrderRepository}. The distance from the test
 * to {@code OrderRepository} is 2; a change to {@code OrderRepository} can reach that test.
 */
public final class DependencyGraph {

    private final Map<String, Set<String>> uses = new HashMap<>();
    private final Map<String, Set<String>> usedBy = new HashMap<>();

    public DependencyGraph(SourceIndex index) {
        for (ClassInfo c : index.classes()) {
            uses.put(c.name(), c.references());
            for (String r : c.references()) {
                usedBy.computeIfAbsent(r, k -> new HashSet<>()).add(c.name());
            }
        }
    }

    public Set<String> uses(String name) {
        return uses.getOrDefault(name, Set.of());
    }

    public Set<String> usedBy(String name) {
        return usedBy.getOrDefault(name, Set.of());
    }

    /** Shortest distance from a class to every class it reaches (itself at 0). */
    public Map<String, Integer> distancesFrom(String start) {
        Map<String, Integer> dist = new HashMap<>();
        Deque<String> queue = new ArrayDeque<>();
        dist.put(start, 0);
        queue.add(start);
        while (!queue.isEmpty()) {
            String c = queue.poll();
            for (String next : uses(c)) {
                if (!dist.containsKey(next)) {
                    dist.put(next, dist.get(c) + 1);
                    queue.add(next);
                }
            }
        }
        return Collections.unmodifiableMap(dist);
    }

    /** How many classes depend on this class, directly or indirectly. */
    public int dependents(String name) {
        Set<String> seen = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>(usedBy(name));
        while (!queue.isEmpty()) {
            String c = queue.poll();
            if (seen.add(c)) {
                queue.addAll(usedBy(c));
            }
        }
        seen.remove(name);
        return seen.size();
    }

    /** A shortest chain of classes from {@code from} to {@code to}, e.g. [OrderServiceTest, OrderService, Order]. */
    public java.util.List<String> path(String from, String to) {
        Map<String, String> prev = new HashMap<>();
        Deque<String> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        queue.add(from);
        seen.add(from);
        while (!queue.isEmpty()) {
            String c = queue.poll();
            if (c.equals(to)) {
                java.util.LinkedList<String> chain = new java.util.LinkedList<>();
                for (String at = to; at != null; at = prev.get(at)) {
                    chain.addFirst(at);
                }
                return chain;
            }
            for (String next : uses(c)) {
                if (seen.add(next)) {
                    prev.put(next, c);
                    queue.add(next);
                }
            }
        }
        return java.util.List.of();
    }
}
