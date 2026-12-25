package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.orientation.OrientationCompilation;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.machine.structure.definition.StructureModifierDefinition;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntArrays;
import it.unimi.dsi.fastutil.ints.IntImmutableList;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntLists;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;

/**
 * Optional predicates share structure subscriptions and budget; their
 * mismatches mean inactive, not invalid.
 */
public final class StructureModifierTracker {

    record Condition(int part, int group, MachineDefinition.Rule rule, MachineDefinition.Part declaration) {

        StructureScriptChecks.Condition script() {
            return declaration.scriptCondition();
        }
    }

    static final class Plan {

        final List<StructureModifierDefinition> groups;
        final List<Condition> conditions;
        final Int2ObjectMap<IntList> replacements;
        final IntSet contentParts;
        final IntSet workingSensitiveParts;

        Plan(List<StructureModifierDefinition> groups, List<Condition> conditions) {
            this.groups = List.copyOf(groups);
            this.conditions = List.copyOf(conditions);
            var content = new IntOpenHashSet();
            var working = new IntOpenHashSet();
            for (var condition : conditions) {
                if (condition.script() != null && condition.script().needsData()) {
                    content.add(condition.part());
                }
                if (CompiledStructure.watchesWorkingState(condition.rule(), condition.script())) {
                    working.add(condition.part());
                }
            }
            contentParts = IntSets.unmodifiable(content);
            workingSensitiveParts = IntSets.unmodifiable(working);
            var mutable = new Int2ObjectOpenHashMap<IntList>();
            for (int index = 0; index < conditions.size(); index++) {
                var condition = conditions.get(index);
                if (condition.rule() != null && groups.get(condition.group()).allowReplacement()) {
                    mutable.computeIfAbsent(condition.part(), ignored -> new IntArrayList()).add(index);
                }
            }
            mutable.replaceAll((part, indices) -> new IntImmutableList(indices));
            replacements = Int2ObjectMaps.unmodifiable(mutable);
        }

        CheckResult read(ServerLevel level, CompiledStructure pattern, Condition condition) {
            var position = pattern.position(condition.part());
            if (level.isOutsideBuildHeight(position) || !level.hasChunkAt(position)) {
                return CheckResult.UNAVAILABLE;
            }

            var state = level.getBlockState(position);
            return condition.rule() != null && condition.rule().matches(state) && (condition.script() == null || condition.script().matches(level, position, state)) ? CheckResult.MATCH : CheckResult.MISMATCH;
        }

        Reference reference(ServerLevel level, CompiledStructure pattern) {
            return referenceSnapshot(pattern, null, index -> {
                var pos = pattern.position(index);
                return level.isOutsideBuildHeight(pos) || !level.hasChunkAt(pos) ? null : level.getBlockState(pos);
            }, index -> {
                var condition = conditions.get(index);
                var position = pattern.position(condition.part());
                return condition.script().matches(level, position, level.getBlockState(position));
            });
        }

        Reference referenceSnapshot(CompiledStructure pattern, StructureRoles previousRoles, IntFunction<BlockState> states, IntPredicate scripts) {
            return referenceSnapshot(pattern, previousRoles, null, states, scripts);
        }

        Reference referenceSnapshot(CompiledStructure pattern, StructureRoles previousRoles, int[] checks, IntFunction<BlockState> states, IntPredicate scripts) {
            if (pattern.modifierPlan() != this) {
                throw new IllegalArgumentException("Snapshot belongs to a different structure");
            }
            var active = new boolean[groups.size()];
            Arrays.fill(active, true);
            var blocks = new HashMap<Integer, Block>();
            for (int index = 0; index < conditions.size(); index++) {
                var condition = conditions.get(index);
                try {
                    var state = states.apply(condition.part());
                    if (state == null) {
                        return new Reference(
                                this,
                                active,
                                List.of(),
                                VerificationFailure.CHUNK_UNAVAILABLE,
                                condition.part(),
                                index + 1,
                                null);
                    }
                    if (replacements.containsKey(condition.part())) {
                        blocks.put(condition.part(), state.getBlock());
                    }
                    active[condition.group()] &= condition.rule() != null && condition.rule().matches(state) && (condition.script() == null || scripts.test(index));
                } catch (RuntimeException invalid) {
                    return new Reference(
                            this,
                            active,
                            List.of(),
                            VerificationFailure.CHECK_ERROR,
                            condition.part(),
                            index + 1,
                            null);
                }
            }
            var rules = new ArrayList<RecipeModifier>();
            var selected = new HashMap<Integer, MachineDefinition.Part>();
            for (int index = 0; index < groups.size(); index++) {
                if (active[index]) {
                    rules.addAll(groups.get(index).modifiers());
                }
            }
            for (var entry : replacements.int2ObjectEntrySet()) {
                int part = entry.getIntKey();
                for (int index : entry.getValue()) {
                    var condition = conditions.get(index);
                    if (!active[condition.group()]) {
                        continue;
                    }
                    var role = condition.declaration().resolveHatch(blocks.get(part));
                    var previous = selected.putIfAbsent(part, role);
                    if (previous != null && !previous.sameRole(role)) {
                        return new Reference(this, active, List.of(), VerificationFailure.MISMATCH, part, conditions.size(), null);
                    }
                }
            }

            var roles = StructureRoles.resolve(pattern, previousRoles, checks, states, blocks, selected);
            return new Reference(this, active, List.copyOf(rules), VerificationFailure.NONE, -1, conditions.size(), roles);
        }

        boolean allows(int part, boolean[] active) {
            for (int index : replacements.getOrDefault(part, IntLists.emptyList())) {
                if (active[conditions.get(index).group()]) {
                    return true;
                }
            }

            return false;
        }

        boolean allows(int part, Reference reference) {
            if (!reference.belongsTo(this)) {
                throw new IllegalArgumentException("Reference belongs to a different structure");
            }

            // A resolved base hatch does not authorize bypassing its normal block predicate.
            return reference.failure() == VerificationFailure.NONE && allows(part, reference.active);
        }
    }

    /** Per-call match result, never a cached production certificate. */
    public static final class Reference {

        private final Plan source;
        private final boolean[] active;
        private final List<RecipeModifier> rules;
        private final VerificationFailure failure;
        private final int failedPart;
        private final int checks;
        final StructureRoles roles;

        private Reference(Plan source, boolean[] active, List<RecipeModifier> rules, VerificationFailure failure, int failedPart, int checks, StructureRoles roles) {
            this.roles = roles;
            this.source = source;
            this.active = active;
            this.rules = rules;
            this.failure = failure;
            this.failedPart = failedPart;
            this.checks = checks;
        }

        boolean belongsTo(Plan plan) {
            return source == plan;
        }

        public List<RecipeModifier> rules() {
            return rules;
        }

        public VerificationFailure failure() {
            return failure;
        }

        public int failedPart() {
            return failedPart;
        }

        public int checks() {
            return checks;
        }
    }

    static final class Builder {

        private final List<StructureModifierDefinition> groups;
        private final MachineOrientation orientation;
        private final List<Condition> conditions = new ArrayList<>();
        private int group;
        private int part;
        private OrientationCompilation.RulePreparation preparation;
        private Plan result;

        Builder(MachineDefinition definition, MachineOrientation orientation) {
            groups = definition.structureModifiers();
            this.orientation = orientation;
            if (groups.isEmpty()) {
                result = new Plan(groups, List.of());
            }
        }

        int advance(int budget) {
            int used = 0;
            while (used < budget && result == null) {
                var current = groups.get(group);
                boolean supported = current.compilation().allows(orientation);
                if (supported && preparation == null) {
                    preparation = current.compilation().prepareRules(orientation);
                }
                if (preparation != null && !preparation.complete()) {
                    used += preparation.advance(budget - used);
                    if (!preparation.complete() || used == budget) {
                        break;
                    }
                }
                conditions.add(
                        new Condition(
                                current.partIndices().get(part),
                                group,
                                supported ? preparation.result().get(part) : null,
                                current.conditions().get(part)));
                used++;
                if (++part == current.partIndices().size()) {
                    part = 0;
                    preparation = null;
                    if (++group == groups.size()) {
                        result = new Plan(groups, conditions);
                    }
                }
            }

            return used;
        }

        boolean complete() {
            return result != null;
        }

        Plan result() {
            if (result == null) {
                throw new IllegalStateException("Structure modifier predicates are still preparing");
            }

            return result;
        }
    }

    private final Plan plan;
    private final CompiledStructure pattern;
    private final IncrementalVerifier verifier;
    private final Int2IntMap watchedGroups;
    private final Int2ObjectMap<int[]> affectedGroups;
    private final boolean[] matched;
    private final int[] missing;
    private boolean[] active;
    private List<RecipeModifier> rules = List.of();

    StructureModifierTracker(CompiledStructure pattern, long now) {
        this.pattern = pattern;
        plan = pattern.modifierPlan();
        matched = new boolean[plan.conditions.size()];
        missing = new int[plan.groups.size()];
        active = new boolean[plan.groups.size()];
        var localGroups = new Int2ObjectLinkedOpenHashMap<IntList>();
        for (int index = 0; index < plan.conditions.size(); index++) {
            var condition = plan.conditions.get(index);
            missing[condition.group()]++;
            int sectionGroup = pattern.groupFor(pattern.position(condition.part()));
            localGroups.computeIfAbsent(sectionGroup, ignored -> new IntArrayList()).add(index);
        }
        var watch = new Int2IntOpenHashMap();
        var checks = new ArrayList<int[]>();
        for (var entry : localGroups.int2ObjectEntrySet()) {
            watch.put(entry.getIntKey(), checks.size());
            checks.add(entry.getValue().toIntArray());
        }
        watchedGroups = watch;
        verifier = checks.isEmpty() ? null : new IncrementalVerifier(checks.toArray(int[][]::new), now);
        var propagation = new Int2ObjectOpenHashMap<IntLinkedOpenHashSet>();
        for (var group : plan.groups) {
            var sections = new IntLinkedOpenHashSet();
            for (int partIndex : group.partIndices()) {
                sections.add(pattern.groupFor(pattern.position(partIndex)));
            }
            for (int section : sections) {
                propagation.computeIfAbsent(section, ignored -> new IntLinkedOpenHashSet()).addAll(sections);
            }
        }
        var frozen = new Int2ObjectOpenHashMap<int[]>();
        for (var entry : propagation.int2ObjectEntrySet()) {
            frozen.put(entry.getIntKey(), entry.getValue().toIntArray());
        }
        affectedGroups = frozen;
    }

    int[] markDirty(int group, long now) {
        int local = watchedGroups.getOrDefault(group, -1);
        if (local >= 0) {
            verifier.markDirty(local, now);
        }

        return affectedGroups.getOrDefault(group, IntArrays.EMPTY_ARRAY);
    }

    void markAllDirty(long now) {
        if (verifier != null) {
            verifier.markAllDirty(now);
        }
    }

    int advance(ServerLevel level, int budget, long now, int timeout) {
        if (verifier == null) {
            return 0;
        }
        int used = verifier.advance(budget, now, timeout, index -> {
            var condition = plan.conditions.get(index);
            var result = plan.read(level, pattern, condition);
            if (result == CheckResult.UNAVAILABLE) {
                return result;
            }
            boolean value = result == CheckResult.MATCH;
            if (matched[index] != value) {
                matched[index] = value;
                missing[condition.group()] += value ? -1 : 1;
            }

            return CheckResult.MATCH;
        });
        if (used > 0 && verifier.canCommit()) {
            var next = new ArrayList<RecipeModifier>();
            var nextActive = new boolean[plan.groups.size()];
            for (int group = 0; group < missing.length; group++) {
                nextActive[group] = missing[group] == 0;
                if (nextActive[group]) {
                    next.addAll(plan.groups.get(group).modifiers());
                }
            }
            active = nextActive;
            rules = List.copyOf(next);
        }

        return used;
    }

    boolean canCommit() {
        return verifier == null || verifier.canCommit();
    }

    void acceptSnapshot(Reference reference) {
        if (!reference.belongsTo(plan) || reference.failure() != VerificationFailure.NONE) {
            throw new IllegalArgumentException("Invalid structure modifier snapshot");
        }
        active = reference.active.clone();
        rules = reference.rules();
        Arrays.fill(missing, 0);
        for (int index = 0; index < matched.length; index++) {
            matched[index] = active[plan.conditions.get(index).group()];
            if (!matched[index]) {
                missing[plan.conditions.get(index).group()]++;
            }
        }
        if (verifier != null) {
            verifier.confirmSnapshot();
        }
    }

    VerificationFailure failure() {
        return verifier == null ? VerificationFailure.NONE : verifier.failure();
    }

    boolean invalid() {
        return verifier != null && verifier.state() == VerificationState.INVALID;
    }

    int failedPart() {
        return verifier == null || verifier.failurePosition() < 0 ? -1 : plan.conditions.get(verifier.failurePosition())
                .part();
    }

    boolean sameGroups(Reference reference) {
        return Arrays.equals(active, reference.active);
    }

    boolean allows(int part) {
        return canCommit() && plan.allows(part, active);
    }

    List<RecipeModifier> rules() {
        if (!canCommit()) {
            throw new IllegalStateException("Structure modifier proof is pending or invalid");
        }

        return rules;
    }

    List<String> activeIds() {
        if (!canCommit()) {
            throw new IllegalStateException("Structure modifier proof is pending or invalid");
        }
        var ids = new ArrayList<String>();
        for (int index = 0; index < active.length; index++) {
            if (active[index]) {
                ids.add(plan.groups.get(index).id());
            }
        }

        return List.copyOf(ids);
    }
}
