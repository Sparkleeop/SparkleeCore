package dev.sparklee.core.extension;

import dev.sparklee.api.extension.ExtensionManifest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Orders extension manifests so every extension loads after the ones it
 * depends on. Pure logic (no server needed) so it can be unit tested.
 *
 * <p>An extension whose dependency is missing, failed, or part of a cycle is
 * reported in {@link Result#failures()} with the reason - and only that
 * extension (plus anything depending on it) is held back. Everything else
 * still loads, in a stable alphabetical order among equals.
 */
public final class DependencySorter {

    public record Result(List<ExtensionManifest> order, Map<String, String> failures) {
        public Result {
            order = List.copyOf(order);
            failures = Map.copyOf(failures);
        }
    }

    private DependencySorter() {
    }

    public static Result sort(List<ExtensionManifest> manifests) {
        Map<String, ExtensionManifest> byId = new HashMap<>();
        for (ExtensionManifest manifest : manifests) {
            byId.put(manifest.id(), manifest);
        }

        Map<String, String> failures = new LinkedHashMap<>();
        Set<String> remaining = new LinkedHashSet<>(byId.keySet());

        // Drop extensions with missing or already-failed dependencies, and
        // repeat: dropping one can strand its dependents.
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String id : sorted(remaining)) {
                for (String dep : byId.get(id).depends()) {
                    if (!byId.containsKey(dep)) {
                        failures.put(id, "missing dependency '" + dep + "'");
                        remaining.remove(id);
                        changed = true;
                        break;
                    }
                    if (failures.containsKey(dep)) {
                        failures.put(id, "dependency '" + dep + "' failed to load");
                        remaining.remove(id);
                        changed = true;
                        break;
                    }
                }
            }
        }

        // Kahn's algorithm, alphabetical tie-break for deterministic order.
        Map<String, Integer> pendingDeps = new HashMap<>();
        Map<String, List<String>> dependents = new HashMap<>();
        for (String id : remaining) {
            pendingDeps.put(id, byId.get(id).depends().size());
            for (String dep : byId.get(id).depends()) {
                dependents.computeIfAbsent(dep, key -> new ArrayList<>()).add(id);
            }
        }

        PriorityQueue<String> ready = new PriorityQueue<>();
        for (Map.Entry<String, Integer> entry : pendingDeps.entrySet()) {
            if (entry.getValue() == 0) {
                ready.add(entry.getKey());
            }
        }

        List<ExtensionManifest> order = new ArrayList<>();
        Set<String> ordered = new LinkedHashSet<>();
        while (!ready.isEmpty()) {
            String id = ready.poll();
            if (!ordered.add(id)) {
                continue;
            }
            order.add(byId.get(id));
            for (String dependent : dependents.getOrDefault(id, List.of())) {
                int left = pendingDeps.merge(dependent, -1, Integer::sum);
                if (left == 0) {
                    ready.add(dependent);
                }
            }
        }

        if (ordered.size() < remaining.size()) {
            Set<String> cyclic = new LinkedHashSet<>(remaining);
            cyclic.removeAll(ordered);
            String ids = String.join(", ", sorted(cyclic));
            for (String id : sorted(cyclic)) {
                failures.put(id, "dependency cycle involving: " + ids);
            }
        }

        return new Result(order, failures);
    }

    private static List<String> sorted(Set<String> ids) {
        List<String> list = new ArrayList<>(ids);
        list.sort(Comparator.naturalOrder());
        return list;
    }
}
