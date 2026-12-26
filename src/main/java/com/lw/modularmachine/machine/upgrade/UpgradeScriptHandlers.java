package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.api.upgrade.DynamicUpgrades;
import com.lw.modularmachine.api.upgrade.UpgradeBusData;
import com.lw.modularmachine.api.upgrade.UpgradeEvents;
import com.lw.modularmachine.api.upgrade.UpgradeItemData;
import com.lw.modularmachine.api.upgrade.UpgradeNotifications;
import com.lw.modularmachine.api.upgrade.UpgradeRecipeChecks;
import com.lw.modularmachine.api.upgrade.UpgradeRuntimeData;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeDefinition;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeScriptType;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;

import com.mojang.logging.LogUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Immutable declared upgrade callbacks and definitions; the active batch is
 * owned by the upgrade domain.
 */
public final class UpgradeScriptHandlers {

    private static final int MAX_DEPENDENCY_WARNINGS = 16;

    private enum DependencyKind {
        NONE,
        UPGRADE,
        DYNAMIC_EFFECT,
        NOTIFICATION
    }

    private record MissingDependency(String description, DependencyKind kind, ResourceLocation id) {}

    private record Conflict(ResourceLocation dependent, MissingDependency missing) {}

    // All independent handlers and item matchers have already been validated.
    // Only these requirements and inline contributions can vary with the selection.
    private record DependencyShape(
                                   ResourceLocation upgrade,
                                   Set<ResourceLocation> incompatible,
                                   ResourceLocation dynamic,
                                   boolean suppliesDynamic,
                                   ResourceLocation notification,
                                   boolean suppliesNotification) {

        static DependencyShape of(Candidate candidate, Set<ResourceLocation> guaranteed) {
            var definition = candidate.definition();
            // A trial can replace an already selected declaration but never drops
            // its ID. Ignore those existence checks only in the search key.
            var required = new HashSet<>(definition.restrictions().incompatible());
            required.removeAll(guaranteed);
            return new DependencyShape(
                    definition.effect().id(),
                    Set.copyOf(required),
                    definition.dynamicEffect(),
                    candidate.inlineEffect() != null,
                    definition.notificationHandler(),
                    candidate.inlineNotification() != null);
        }
    }

    private record SelectionStep(Candidate candidate, boolean backtrack) {}

    // One deterministic allowance for the whole publication. Charge a full
    // candidate/dependency scan before copying or validating a trial and on
    // every pruning pass, even if that pass removes only one declaration.
    private static final class SelectionBudget {

        private static final int MAX_WORK = 65_536;
        private final long scanCost;
        private long remaining = MAX_WORK;

        SelectionBudget(List<Candidate> candidates, Declarations declarations) {
            long cost = (long) declarations.dynamic().size() + declarations.notifications().size();
            for (var candidate : candidates) {
                cost += 1L + candidate.definition().restrictions().incompatible().size();
            }
            scanCost = cost;
        }

        void charge(long work) {
            if (work > remaining) {
                throw new IllegalArgumentException("Upgrade dependency search exceeded " + MAX_WORK + " work units");
            }
            remaining -= work;
        }

        void chargeScan() {
            charge(scanCost);
        }
    }

    /**
     * A compiled declaration and the inline functions contributed by that
     * declaration alone.
     */
    public record Candidate(
                            UpgradeDefinition definition,
                            UpgradeScriptType type,
                            boolean fixed,
                            DynamicUpgrades.Evaluator inlineEffect,
                            UpgradeNotifications.Listener inlineNotification) {}

    public record Binding(ResourceLocation item, Map<String, Object> components, ResourceLocation type) {}

    /**
     * Ordered candidates and independent declarations captured from one script
     * event.
     */
    public record Declarations(
                               Map<ResourceLocation, DynamicUpgrades.Evaluator> dynamic,
                               Map<ResourceLocation, UpgradeRecipeChecks.Checker> checks,
                               Map<ResourceLocation, UpgradeEvents.Listener> events,
                               Map<ResourceLocation, UpgradeItemData.Preparer> itemData,
                               Map<ResourceLocation, UpgradeBusData.Preparer> busData,
                               Map<ResourceLocation, UpgradeRuntimeData.Preparer> runtimeData,
                               Map<ResourceLocation, UpgradeNotifications.Listener> notifications,
                               List<Candidate> candidates,
                               List<Binding> bindings,
                               Set<ResourceLocation> supportedItems) {

        public static final Declarations EMPTY = new Declarations(
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                List.of(),
                List.of(),
                Set.of());

        public Declarations {
            dynamic = Map.copyOf(dynamic);
            checks = Map.copyOf(checks);
            events = Map.copyOf(events);
            itemData = Map.copyOf(itemData);
            busData = Map.copyOf(busData);
            runtimeData = Map.copyOf(runtimeData);
            notifications = Map.copyOf(notifications);
            candidates = List.copyOf(candidates);
            bindings = List.copyOf(bindings);
            supportedItems = Set.copyOf(supportedItems);
        }
    }

    record Snapshot(
                    Map<ResourceLocation, DynamicUpgrades.Evaluator> dynamic,
                    Map<ResourceLocation, UpgradeRecipeChecks.Checker> checks,
                    Map<ResourceLocation, UpgradeEvents.Listener> events,
                    Map<ResourceLocation, UpgradeItemData.Preparer> itemData,
                    Map<ResourceLocation, UpgradeBusData.Preparer> busData,
                    Map<ResourceLocation, UpgradeRuntimeData.Preparer> runtimeData,
                    List<UpgradeDefinition> definitions,
                    Map<ResourceLocation, UpgradeScriptType> types,
                    Set<ResourceLocation> supportedItems,
                    Map<ResourceLocation, UpgradeNotifications.Listener> notifications) {

        private static final Snapshot EMPTY = new Snapshot(
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                List.of(),
                Map.of(),
                Set.of(),
                Map.of());

        Snapshot {
            dynamic = Map.copyOf(dynamic);
            definitions = List.copyOf(definitions);
            types = Map.copyOf(types);
            supportedItems = Set.copyOf(supportedItems);
            notifications = Map.copyOf(notifications);
        }
    }

    private static volatile Snapshot current = Snapshot.EMPTY;

    private UpgradeScriptHandlers() {}

    public static void install(Declarations candidate) {
        var server = UpgradeHandlerRegistry.requireServer();
        var next = select(
                Objects.requireNonNull(candidate, "candidate"),
                server.registryAccess(),
                UpgradeCatalogService::knownItem);
        UpgradeCatalogService.replaceDefinitions(next.definitions(), next.types(), next.supportedItems());
        if (!next.equals(current)) {
            current = next;
            UpgradeCatalogService.invalidateDynamicEffects();
        }
    }

    // Never consult the outgoing script generation to satisfy a new dependency.
    static Snapshot select(Declarations declarations, HolderLookup.Provider registries, Predicate<ResourceLocation> knownItem) {
        var remaining = new ArrayList<Candidate>();
        for (var candidate : declarations.candidates()) {
            var definition = candidate.definition();
            if (candidate.fixed() && !knownItem.test(definition.item())) {
                reject(definition, "Unknown upgrade item");
            } else if (candidate.fixed() && !validMatcher(definition, registries)) {
                continue;
            } else if (candidate.inlineEffect() != null && declarations.dynamic().containsKey(definition.dynamicEffect()) || candidate.inlineNotification() != null && declarations.notifications().containsKey(definition.notificationHandler())) {
                reject(definition, "Conflicting inline upgrade callback ID");
            } else {
                remaining.add(candidate);
            }
        }

        pruneInitialDependencies(remaining, declarations, true);
        var winners = selectCompatibleCandidates(remaining, declarations);
        var selected = new LinkedHashMap<ResourceLocation, Candidate>();
        for (var candidate : remaining) {
            var definition = candidate.definition();
            var id = definition.effect().id();
            var winner = winners.get(id);
            if (winner == candidate) {
                selected.put(id, candidate);
            } else if (winner == null) {
                reject(definition, "No compatible selection of upgrade dependencies");
            } else {
                reject(definition, "Another compatible declaration owns this ID");
            }
        }

        var dynamic = new HashMap<>(declarations.dynamic());
        var notifications = new HashMap<>(declarations.notifications());
        var definitions = new ArrayList<UpgradeDefinition>();
        var types = new LinkedHashMap<ResourceLocation, UpgradeScriptType>();
        // Publish only the winning declarations, in their original script order.
        for (var entry : selected.entrySet()) {
            var candidate = entry.getValue();
            addInline(candidate, dynamic, notifications);
            if (candidate.fixed()) {
                definitions.add(candidate.definition());
            }
            if (candidate.type() != null) {
                types.put(entry.getKey(), candidate.type());
            }
        }
        var supported = new HashSet<ResourceLocation>();
        for (var item : declarations.supportedItems()) {
            if (knownItem.test(item)) {
                supported.add(item);
            } else {
                LogUtils.getLogger().warn("Skipping unknown KubeJS upgrade item {} during support registration", item);
            }
        }
        var seen = new HashSet<Binding>();
        for (var binding : declarations.bindings()) {
            var candidate = selected.get(binding.type());
            if (candidate == null || candidate.fixed() || !seen.add(binding)) {
                LogUtils.getLogger().warn(
                        "Skipping KubeJS upgrade binding {} for {}: unknown type or duplicate binding",
                        binding.type(),
                        binding.item());
                continue;
            }
            var definition = candidate.definition().forItem(binding.item(), binding.components());
            if (!knownItem.test(binding.item())) {
                reject(definition, "Unknown upgrade item");
            } else if (validMatcher(definition, registries)) {
                definitions.add(definition);
                supported.add(binding.item());
            }
        }
        return new Snapshot(
                dynamic,
                declarations.checks(),
                declarations.events(),
                declarations.itemData(),
                declarations.busData(),
                declarations.runtimeData(),
                definitions,
                types,
                supported,
                notifications);
    }

    // Track each kind independently. Losing a duplicate declaration only
    // invalidates dependents once the last provider of that key disappears.
    private static final class ProviderIndex {

        private final Map<ResourceLocation, Integer> counts = new HashMap<>();
        private final Map<ResourceLocation, List<Candidate>> dependents = new HashMap<>();

        void provide(ResourceLocation id) {
            counts.merge(id, 1, Integer::sum);
        }

        void require(ResourceLocation id, Candidate candidate) {
            if (id != null) {
                dependents.computeIfAbsent(id, ignored -> new ArrayList<>()).add(candidate);
            }
        }

        void withdraw(ResourceLocation id, ArrayDeque<Candidate> pending) {
            if (counts.merge(id, -1, Integer::sum) == 0) {
                counts.remove(id);
                pending.addAll(dependents.getOrDefault(id, List.of()));
            }
        }
    }

    // Both initial passes can contain long chains. Validate each declaration
    // once, then revisit only consumers whose last provider was removed.
    private static void pruneInitialDependencies(Collection<Candidate> candidates, Declarations declarations, boolean report) {
        var upgrades = new ProviderIndex();
        var dynamic = new ProviderIndex();
        var notifications = new ProviderIndex();
        declarations.dynamic().keySet().forEach(dynamic::provide);
        declarations.notifications().keySet().forEach(notifications::provide);
        for (var candidate : candidates) {
            var definition = candidate.definition();
            upgrades.provide(definition.effect().id());
            for (var incompatible : definition.restrictions().incompatible()) {
                upgrades.require(incompatible, candidate);
            }
            if (candidate.inlineEffect() != null) {
                dynamic.provide(definition.dynamicEffect());
            } else {
                dynamic.require(definition.dynamicEffect(), candidate);
            }
            if (candidate.inlineNotification() != null) {
                notifications.provide(definition.notificationHandler());
            } else {
                notifications.require(definition.notificationHandler(), candidate);
            }
        }

        var removed = Collections.newSetFromMap(new IdentityHashMap<Candidate, Boolean>());
        var pending = new ArrayDeque<>(candidates);
        while (!pending.isEmpty()) {
            var candidate = pending.removeFirst();
            if (removed.contains(candidate)) {
                continue;
            }
            var definition = candidate.definition();
            var missing = missingDependency(
                    definition,
                    upgrades.counts.keySet(),
                    declarations,
                    dynamic.counts,
                    notifications.counts);
            if (missing == null) {
                continue;
            }
            removed.add(candidate);
            // Report the missing tail first, before its cascade fills the log.
            if (report && removed.size() <= MAX_DEPENDENCY_WARNINGS) {
                reject(definition, "Missing " + missing.description());
            }
            upgrades.withdraw(definition.effect().id(), pending);
            if (candidate.inlineEffect() != null) {
                dynamic.withdraw(definition.dynamicEffect(), pending);
            }
            if (candidate.inlineNotification() != null) {
                notifications.withdraw(definition.notificationHandler(), pending);
            }
        }
        candidates.removeIf(removed::contains);
        if (report && removed.size() > MAX_DEPENDENCY_WARNINGS) {
            LogUtils.getLogger().warn(
                    "Skipped {} KubeJS upgrade declarations with missing dependencies (first {} shown)",
                    removed.size(),
                    MAX_DEPENDENCY_WARNINGS);
        }
    }

    // Trial scans share the publication budget, including each pruning pass.
    private static Set<ResourceLocation> pruneTrialDependencies(List<Candidate> candidates, Declarations declarations, SelectionBudget budget) {
        var ids = new HashSet<ResourceLocation>();
        boolean removed;
        do {
            budget.chargeScan();
            ids.clear();
            var dynamic = new HashMap<>(declarations.dynamic());
            var notifications = new HashMap<>(declarations.notifications());
            for (var candidate : candidates) {
                ids.add(candidate.definition().effect().id());
                addInline(candidate, dynamic, notifications);
            }
            removed = candidates.removeIf(
                    candidate -> missingDependency(candidate.definition(), ids, declarations, dynamic, notifications) != null);
        } while (removed);
        return ids;
    }

    private static Map<ResourceLocation, Candidate> selectCompatibleCandidates(List<Candidate> candidates, Declarations declarations) {
        // Keep every ID that already works with the first declarations. Pruning
        // this copy leaves all alternatives available for subsequent trials.
        var selected = new LinkedHashMap<ResourceLocation, Candidate>();
        for (var candidate : candidates) {
            selected.putIfAbsent(candidate.definition().effect().id(), candidate);
        }
        pruneInitialDependencies(selected.values(), declarations, false);
        if (candidates.stream().allMatch(candidate -> selected.containsKey(candidate.definition().effect().id()))) {
            return selected;
        }

        // Keep the first actual declaration for each equivalent branch, including
        // its item, costs and callback instances. Leave the original list intact.
        var shapes = new HashSet<DependencyShape>();
        var alternatives = new ArrayList<Candidate>();
        var indices = new IdentityHashMap<Candidate, Integer>();
        for (var candidate : candidates) {
            if (shapes.add(DependencyShape.of(candidate, selected.keySet()))) {
                indices.put(candidate, alternatives.size());
                alternatives.add(candidate);
            }
        }
        var budget = new SelectionBudget(alternatives, declarations);
        for (var candidate : alternatives) {
            if (!selected.containsKey(candidate.definition().effect().id())) {
                tryExtendSelection(selected, candidate, alternatives, indices, declarations, budget);
            }
        }
        return selected;
    }

    private static void tryExtendSelection(Map<ResourceLocation, Candidate> selected, Candidate addition, List<Candidate> candidates, Map<Candidate, Integer> indices, Declarations declarations, SelectionBudget budget) {
        // The baseline stays fixed throughout this search. The same choices reached
        // in a different order have the same remaining dependencies.
        var failed = new HashSet<BitSet>();
        var fixed = new BitSet(candidates.size());
        var choices = new LinkedHashMap<ResourceLocation, Candidate>();
        var pending = new ArrayDeque<SelectionStep>();
        pending.push(new SelectionStep(addition, false));
        while (!pending.isEmpty()) {
            budget.charge(1);
            var step = pending.pop();
            var index = indices.get(step.candidate());
            var upgrade = step.candidate().definition().effect().id();
            if (step.backtrack()) {
                // All descendants failed. Bound retained keys independently of work.
                if (failed.size() < candidates.size()) {
                    failed.add((BitSet) fixed.clone());
                }
                choices.remove(upgrade);
                fixed.clear(index);
                continue;
            }
            fixed.set(index);
            if (failed.contains(fixed)) {
                fixed.clear(index);
                continue;
            }
            choices.put(upgrade, step.candidate());
            pending.push(new SelectionStep(step.candidate(), true));
            budget.chargeScan();
            var trial = new LinkedHashMap<>(selected);
            trial.putAll(choices);
            var conflict = firstConflict(trial, declarations);
            if (conflict == null) {
                selected.putAll(choices);
                return;
            }

            // Discard impossible branches before enumerating dependent fallbacks.
            budget.chargeScan();
            var available = new ArrayList<>(candidates);
            available.removeIf(candidate -> {
                var chosen = choices.get(candidate.definition().effect().id());
                return chosen != null && chosen != candidate;
            });
            if (!pruneTrialDependencies(available, declarations, budget).containsAll(trial.keySet())) {
                continue;
            }
            // Push in reverse so the earliest compatible declaration wins.
            budget.chargeScan();
            for (var candidate : available.reversed()) {
                var id = candidate.definition().effect().id();
                if (choices.containsKey(id) || trial.get(id) == candidate) {
                    continue;
                }
                if (id.equals(conflict.dependent()) || provides(candidate, conflict.missing())) {
                    pending.push(new SelectionStep(candidate, false));
                }
            }
        }
    }

    private static Conflict firstConflict(Map<ResourceLocation, Candidate> trial, Declarations declarations) {
        var dynamic = new HashMap<>(declarations.dynamic());
        var notifications = new HashMap<>(declarations.notifications());
        for (var candidate : trial.values()) {
            addInline(candidate, dynamic, notifications);
        }
        for (var candidate : trial.values()) {
            var definition = candidate.definition();
            var missing = missingDependency(definition, trial.keySet(), declarations, dynamic, notifications);
            if (missing != null) {
                return new Conflict(definition.effect().id(), missing);
            }
        }
        return null;
    }

    private static void addInline(Candidate candidate, Map<ResourceLocation, DynamicUpgrades.Evaluator> dynamic, Map<ResourceLocation, UpgradeNotifications.Listener> notifications) {
        if (candidate.inlineEffect() != null) {
            dynamic.put(candidate.definition().dynamicEffect(), candidate.inlineEffect());
        }
        if (candidate.inlineNotification() != null) {
            notifications.put(candidate.definition().notificationHandler(), candidate.inlineNotification());
        }
    }

    private static boolean provides(Candidate provider, MissingDependency missing) {
        var definition = provider.definition();
        return switch (missing.kind()) {
            case UPGRADE -> definition.effect().id().equals(missing.id());
            case DYNAMIC_EFFECT -> provider.inlineEffect() != null && Objects.equals(definition.dynamicEffect(), missing.id());
            case NOTIFICATION -> provider.inlineNotification() != null && Objects.equals(definition.notificationHandler(), missing.id());
            case NONE -> false;
        };
    }

    private static boolean validMatcher(UpgradeDefinition definition, HolderLookup.Provider registries) {
        if (definition.exactComponents()) {
            try {
                definition.compileMatcher(registries);
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                reject(definition, "Invalid item component matcher");
                return false;
            }
        }
        return true;
    }

    private static void reject(UpgradeDefinition definition, String reason) {
        LogUtils.getLogger().warn(
                "Skipping KubeJS upgrade {} for item {} during catalog validation: {}",
                definition.effect().id(),
                definition.item(),
                reason);
    }

    private static MissingDependency missingDependency(UpgradeDefinition effect, Set<ResourceLocation> ids, Declarations next, Map<ResourceLocation, ?> dynamic, Map<ResourceLocation, ?> notifications) {
        for (var incompatible : effect.restrictions().incompatible()) {
            if (!ids.contains(incompatible)) {
                return new MissingDependency("incompatible upgrade " + incompatible, DependencyKind.UPGRADE, incompatible);
            }
        }
        if (missing(effect.dynamicEffect(), dynamic, DynamicUpgradeHandlers::hasJavaHandler)) {
            return new MissingDependency(
                    "dynamic effect " + effect.dynamicEffect(),
                    DependencyKind.DYNAMIC_EFFECT,
                    effect.dynamicEffect());
        }
        if (missing(effect.recipeCheckHandler(), next.checks(), UpgradeRecipeCheckHandlers::hasJavaHandler)) {
            return new MissingDependency("recipe check " + effect.recipeCheckHandler(), DependencyKind.NONE, null);
        }
        if (missing(effect.startDataHandler(), next.itemData(), UpgradeItemDataHandlers::hasJavaHandler)) {
            return new MissingDependency("item data handler " + effect.startDataHandler(), DependencyKind.NONE, null);
        }
        if (missing(effect.startBusDataHandler(), next.busData(), UpgradeBusDataHandlers::hasJavaHandler)) {
            return new MissingDependency("bus data handler " + effect.startBusDataHandler(), DependencyKind.NONE, null);
        }
        if (missing(effect.tickDataHandler(), next.runtimeData(), UpgradeRuntimeDataHandlers::hasJavaHandler)) {
            return new MissingDependency("tick data handler " + effect.tickDataHandler(), DependencyKind.NONE, null);
        }
        if (missing(effect.finishDataHandler(), next.runtimeData(), UpgradeRuntimeDataHandlers::hasJavaHandler)) {
            return new MissingDependency("finish data handler " + effect.finishDataHandler(), DependencyKind.NONE, null);
        }
        if (missing(effect.lifecycleHandler(), next.events(), UpgradeLifecyclePublisher::hasJavaHandler)) {
            return new MissingDependency("lifecycle handler " + effect.lifecycleHandler(), DependencyKind.NONE, null);
        }
        if (missing(effect.notificationHandler(), notifications, UpgradeNotificationPublisher::hasJavaHandler)) {
            return new MissingDependency(
                    "notification handler " + effect.notificationHandler(),
                    DependencyKind.NOTIFICATION,
                    effect.notificationHandler());
        }
        return null;
    }

    private static boolean missing(ResourceLocation id, Map<ResourceLocation, ?> script, Predicate<ResourceLocation> javaHandler) {
        // Other namespaces can be provided later by Java. Existing runtime checks
        // still fail closed if the required host callback is not installed.
        return id != null && id.getNamespace().equals("kubejs") && !script.containsKey(id) && !javaHandler.test(id);
    }

    public static DynamicUpgrades.Evaluator dynamic(ResourceLocation id) {
        return current.dynamic().get(id);
    }

    public static UpgradeScriptType type(ResourceLocation id) {
        return current.types().get(id);
    }

    public static UpgradeRecipeChecks.Checker recipeCheck(ResourceLocation id) {
        return current.checks().get(id);
    }

    public static UpgradeEvents.Listener lifecycle(ResourceLocation id) {
        return current.events().get(id);
    }

    public static boolean hasEvents() {
        return !current.events().isEmpty();
    }

    public static UpgradeNotifications.Listener notification(ResourceLocation id) {
        return current.notifications().get(id);
    }

    public static boolean hasNotifications() {
        return !current.notifications().isEmpty();
    }

    public static UpgradeItemData.Preparer startItemData(ResourceLocation id) {
        return current.itemData().get(id);
    }

    public static UpgradeBusData.Preparer startBusData(ResourceLocation id) {
        return current.busData().get(id);
    }

    public static UpgradeRuntimeData.Preparer runtimeData(ResourceLocation id) {
        return current.runtimeData().get(id);
    }

    static void clearOnServerStop() {
        current = Snapshot.EMPTY;
    }
}
