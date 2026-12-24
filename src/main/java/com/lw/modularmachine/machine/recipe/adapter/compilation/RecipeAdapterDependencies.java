package com.lw.modularmachine.machine.recipe.adapter.compilation;

import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.machine.recipe.RecipeRejections;
import com.lw.modularmachine.machine.recipe.adapter.RecipeAdapterRegistry;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.BiPredicate;

/** Internal deterministic source-first order for machine recipe copies. */
final class RecipeAdapterDependencies {

    private RecipeAdapterDependencies() {}

    static Map<ResourceLocation, List<RecipeAdapterImport>> order(Map<ResourceLocation, List<RecipeAdapterImport>> imports) {
        // Inspect the full dependency order without accepting any candidate early.
        return expand(imports, (target, entry) -> false);
    }

    static Map<ResourceLocation, List<RecipeAdapterImport>> expand(Map<ResourceLocation, List<RecipeAdapterImport>> imports, BiPredicate<ResourceLocation, RecipeAdapterImport> generate) {
        var choices = new LinkedHashMap<ResourceLocation, List<RecipeAdapterImport>>();
        imports.forEach((target, entries) -> {
            var candidates = new ArrayList<RecipeAdapterImport>();
            for (var entry : entries) {
                var source = entry.adapter();
                if (!RecipeAdapterRegistry.known(source) && (!imports.containsKey(source) || target.equals(source))) {
                    skip(target, entry, target.equals(source) ? "Self reference" : "Unknown adapter or machine");
                } else {
                    candidates.add(entry);
                }
            }
            choices.put(target, candidates);
        });

        var edges = new HashMap<ResourceLocation, Set<ResourceLocation>>();
        var reverse = new HashMap<ResourceLocation, List<ResourceLocation>>();
        // Resolve cycles among the first candidates before accounting for fallbacks.
        // A lower-priority edge must not turn an otherwise usable first choice into
        // a cycle. Only activate a fallback when its predecessor fails to expand.
        var primary = new HashMap<ResourceLocation, List<RecipeAdapterImport>>();
        boolean removed;
        do {
            choices.forEach((target, entries) -> {
                var ids = new HashSet<String>();
                primary.put(target, entries.stream().filter(entry -> ids.add(entry.id())).toList());
            });
            indexEdges(primary, edges, reverse);
            var components = components(edges, reverse);
            removed = false;
            for (var target : choices.keySet()) {
                for (var entry : primary.get(target)) {
                    if (cyclic(target, entry, components)) {
                        skip(target, entry, "Cyclic machine copy");
                        choices.get(target).remove(entry);
                        removed = true;
                    }
                }
            }
        } while (removed);

        return sourceFirst(choices, edges, reverse, generate);
    }

    private static boolean cyclic(ResourceLocation target, RecipeAdapterImport entry, Map<ResourceLocation, ResourceLocation> components) {
        return !RecipeAdapterRegistry.known(entry.adapter()) && components.get(target).equals(components.get(entry.adapter()));
    }

    private static void indexEdges(Map<ResourceLocation, List<RecipeAdapterImport>> choices, Map<ResourceLocation, Set<ResourceLocation>> edges, Map<ResourceLocation, List<ResourceLocation>> reverse) {
        edges.clear();
        reverse.clear();
        choices.forEach((target, entries) -> {
            var sources = new HashSet<ResourceLocation>();
            for (var entry : entries) {
                if (!RecipeAdapterRegistry.known(entry.adapter()) && sources.add(entry.adapter())) {
                    reverse.computeIfAbsent(entry.adapter(), ignored -> new ArrayList<>()).add(target);
                }
            }
            edges.put(target, sources);
        });
    }

    private static void skip(ResourceLocation target, RecipeAdapterImport entry, String reason) {
        RecipeRejections.warn("recipe import", target, entry.id(), "dependencies", reason + ": " + entry.adapter());
    }

    private record Frame(ResourceLocation machine, Iterator<ResourceLocation> next) {}

    // Iterative Kosaraju traversal. Nodes downstream of a cycle remain usable and
    // deep chains do not consume the Java call stack.
    private static Map<ResourceLocation, ResourceLocation> components(Map<ResourceLocation, Set<ResourceLocation>> edges, Map<ResourceLocation, List<ResourceLocation>> reverse) {
        var seen = new HashSet<ResourceLocation>();
        var finished = new ArrayDeque<ResourceLocation>();
        var path = new ArrayDeque<Frame>();
        for (var root : edges.keySet()) {
            if (!seen.add(root)) {
                continue;
            }
            path.push(new Frame(root, edges.get(root).iterator()));
            while (!path.isEmpty()) {
                var frame = path.peek();
                if (frame.next().hasNext()) {
                    var source = frame.next().next();
                    if (seen.add(source)) {
                        path.push(new Frame(source, edges.get(source).iterator()));
                    }
                } else {
                    finished.push(path.pop().machine());
                }
            }
        }
        var result = new HashMap<ResourceLocation, ResourceLocation>();
        var pending = new ArrayDeque<ResourceLocation>();
        for (var root : finished) {
            if (result.putIfAbsent(root, root) != null) {
                continue;
            }
            pending.push(root);
            while (!pending.isEmpty()) {
                for (var target : reverse.getOrDefault(pending.pop(), List.of())) {
                    if (result.putIfAbsent(target, root) == null) {
                        pending.push(target);
                    }
                }
            }
        }
        return result;
    }

    private static boolean dependsOn(Map<ResourceLocation, Set<ResourceLocation>> edges, ResourceLocation source, ResourceLocation target) {
        if (edges.get(source).isEmpty()) {
            return false;
        }
        var pending = new ArrayDeque<ResourceLocation>();
        var seen = new HashSet<ResourceLocation>();
        pending.push(source);
        while (!pending.isEmpty()) {
            var machine = pending.pop();
            if (machine.equals(target)) {
                return true;
            }
            if (seen.add(machine)) {
                pending.addAll(edges.get(machine));
            }
        }

        return false;
    }

    private static Map<ResourceLocation, List<RecipeAdapterImport>> sourceFirst(Map<ResourceLocation, List<RecipeAdapterImport>> choices, Map<ResourceLocation, Set<ResourceLocation>> edges, Map<ResourceLocation, List<ResourceLocation>> reverse, BiPredicate<ResourceLocation, RecipeAdapterImport> generate) {
        var ready = new PriorityQueue<ResourceLocation>();
        edges.forEach((machine, sources) -> {
            if (sources.isEmpty()) {
                ready.add(machine);
            }
        });
        record Resume(int index, Set<String> accepted) {}
        var suspended = new HashMap<ResourceLocation, Resume>();
        var result = new LinkedHashMap<ResourceLocation, List<RecipeAdapterImport>>();
        while (!ready.isEmpty()) {
            var machine = ready.remove();
            var entries = choices.get(machine);
            var resume = suspended.remove(machine);
            var accepted = resume == null ? new HashSet<String>() : resume.accepted();
            for (int index = resume == null ? 0 : resume.index(); index < entries.size(); index++) {
                var entry = entries.get(index);
                var source = entry.adapter();
                if (accepted.contains(entry.id())) {
                    skip(machine, entry, "An earlier valid import owns this ID");
                } else if (!RecipeAdapterRegistry.known(source) && !result.containsKey(source)) {
                    // Only a newly activated fallback can still be waiting. Do not expose
                    // a partial source or replay earlier admissions and expansion charges.
                    if (dependsOn(edges, source, machine)) {
                        skip(machine, entry, "Cyclic machine copy");
                        continue;
                    }
                    edges.get(machine).add(source);
                    reverse.computeIfAbsent(source, ignored -> new ArrayList<>()).add(machine);
                    suspended.put(machine, new Resume(index, accepted));
                    break;
                } else if (generate.test(machine, entry)) {
                    accepted.add(entry.id());
                }
            }
            if (suspended.containsKey(machine)) {
                continue;
            }
            result.put(machine, entries);
            for (var target : reverse.getOrDefault(machine, List.of())) {
                var dependencies = edges.get(target);
                dependencies.remove(machine);
                if (dependencies.isEmpty()) {
                    ready.add(target);
                }
            }
        }
        if (result.size() != choices.size()) {
            throw new IllegalStateException("Incomplete recipe adapter dependency order");
        }
        return result;
    }
}
