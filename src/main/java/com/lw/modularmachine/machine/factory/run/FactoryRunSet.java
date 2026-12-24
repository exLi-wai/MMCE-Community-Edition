package com.lw.modularmachine.machine.factory.run;

import com.lw.modularmachine.api.recipe.RecipeRunState;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Immutable paid factory batch, including inert original entries rejected during recovery. */
public final class FactoryRunSet {

    private static final FactoryRunSet EMPTY = new FactoryRunSet(List.of(), 0, List.of());
    private final List<FrozenRecipeRun> runs;
    private final int pendingOutputs;
    private final List<RejectedEntry> rejectedEntries;
    private Set<ResourceLocation> recipeIds;

    private FactoryRunSet(List<FrozenRecipeRun> runs, int pendingOutputs, List<RejectedEntry> rejectedEntries) {
        this.runs = List.copyOf(runs);
        this.pendingOutputs = pendingOutputs;
        this.rejectedEntries = List.copyOf(rejectedEntries);
    }

    /** An inert original entry; neither the stored payload nor an executable run escapes. */
    public static final class RejectedEntry {

        private final CompoundTag payload;
        private final String reason;

        RejectedEntry(CompoundTag payload, String reason) {
            this.payload = Objects.requireNonNull(payload, "payload").copy();
            String message = Objects.requireNonNull(reason, "reason").replace('\n', ' ').replace('\r', ' ');
            this.reason = message.substring(0, Math.min(message.length(), 512));
        }

        public CompoundTag payload() {
            return payload.copy();
        }

        public String reason() {
            return reason;
        }

        private Optional<UUID> runId() {
            if (!payload.contains("run", Tag.TAG_COMPOUND)) {
                return Optional.empty();
            }
            var run = payload.getCompound("run");
            return run.hasUUID("run_id") ? Optional.of(run.getUUID("run_id")) : Optional.empty();
        }
    }

    public static FactoryRunSet empty() {
        return EMPTY;
    }

    public static FactoryRunSet ofRuns(List<FrozenRecipeRun> runs) {
        Objects.requireNonNull(runs, "runs");
        var ids = new HashSet<UUID>();
        int pending = 0;
        for (var run : runs) {
            if (run == null || !ids.add(run.runId())) {
                throw new IllegalArgumentException("Null or duplicate factory run");
            }
            if (run.pendingOutput()) {
                pending++;
            }
        }
        return new FactoryRunSet(runs, pending, List.of());
    }

    static FactoryRunSet recovered(List<FrozenRecipeRun> runs, List<RejectedEntry> rejectedEntries) {
        return ofRuns(runs).withRejectedEntries(rejectedEntries);
    }

    FactoryRunSet withRejectedEntries(List<RejectedEntry> entries) {
        return rejectedEntries.equals(entries) ? this : new FactoryRunSet(runs, pendingOutputs, entries);
    }

    FactoryRunSet withoutRuns() {
        return runs.isEmpty() ? this : new FactoryRunSet(List.of(), 0, rejectedEntries);
    }

    public List<RejectedEntry> rejectedEntries() {
        return rejectedEntries;
    }

    public boolean hasRejectedEntries() {
        return !rejectedEntries.isEmpty();
    }

    /** Includes preserved paid state that has deliberately not been made executable. */
    public boolean isEmpty() {
        return runs.isEmpty() && rejectedEntries.isEmpty();
    }

    public List<FrozenRecipeRun> runs() {
        return runs;
    }

    public boolean allPendingOutput() {
        return pendingOutputs > 0 && pendingOutputs == runs.size();
    }

    /**
     * Thread admission consults the same immutable batch for many catalog
     * candidates.
     */
    public boolean containsRecipe(ResourceLocation recipe) {
        if (runs.size() <= 1) {
            return !runs.isEmpty() && runs.getFirst().recipeId().equals(recipe);
        }
        if (recipeIds == null) {
            var ids = new HashSet<ResourceLocation>();
            runs.forEach(run -> ids.add(run.recipeId()));
            recipeIds = Set.copyOf(ids);
        }
        return recipeIds.contains(recipe);
    }

    public Optional<FrozenRecipeRun> find(UUID runId) {
        Objects.requireNonNull(runId, "runId");
        return runs.stream().filter(run -> run.runId().equals(runId)).findFirst();
    }

    public FactoryRunSet add(FrozenRecipeRun run) {
        return addAll(List.of(Objects.requireNonNull(run, "run")));
    }

    public FactoryRunSet addAll(List<FrozenRecipeRun> additions) {
        Objects.requireNonNull(additions, "additions");
        var ids = new HashSet<UUID>();
        for (var run : runs) {
            ids.add(run.runId());
        }
        rejectedEntries.forEach(entry -> entry.runId().ifPresent(ids::add));
        int pending = pendingOutputs;
        for (var run : additions) {
            if (run == null || !ids.add(run.runId())) {
                throw new IllegalArgumentException("Null or duplicate factory run");
            }
            if (run.pendingOutput()) {
                pending++;
            }
        }
        if (additions.isEmpty()) {
            return this;
        }
        var next = new ArrayList<FrozenRecipeRun>(Math.addExact(runs.size(), additions.size()));
        next.addAll(runs);
        next.addAll(additions);
        return new FactoryRunSet(next, pending, rejectedEntries);
    }

    public FactoryRunSet replaceAll(Map<UUID, FrozenRecipeRun> replacements) {
        Objects.requireNonNull(replacements, "replacements");
        if (replacements.isEmpty()) {
            return this;
        }
        var next = new ArrayList<>(runs);
        var replaced = new HashSet<UUID>();
        var retainedIds = recipeIds;
        int pending = pendingOutputs;
        for (int i = 0; i < next.size(); i++) {
            var current = next.get(i);
            var replacement = replacements.get(current.runId());
            if (replacement != null) {
                if (!replacement.runId().equals(current.runId())) {
                    throw new IllegalArgumentException("Replacement run UUID changed");
                }
                next.set(i, replacement);
                pending += pendingChange(current, replacement);
                if (!replacement.recipeId().equals(current.recipeId())) {
                    retainedIds = null;
                }
                replaced.add(current.runId());
            }
        }
        if (replaced.size() != replacements.size()) {
            throw new IllegalArgumentException("Unknown factory run replacement");
        }
        var updated = new FactoryRunSet(next, pending, rejectedEntries);
        updated.recipeIds = retainedIds;
        return updated;
    }

    public FactoryRunSet replace(FrozenRecipeRun run) {
        Objects.requireNonNull(run, "run");
        var next = new ArrayList<>(runs);
        for (int i = 0; i < next.size(); i++) {
            var current = next.get(i);
            if (current.runId().equals(run.runId())) {
                next.set(i, run);
                return new FactoryRunSet(next, pendingOutputs + pendingChange(current, run), rejectedEntries);
            }
        }
        throw new IllegalArgumentException("Unknown factory run");
    }

    public FactoryRunSet remove(UUID runId) {
        Objects.requireNonNull(runId, "runId");
        for (int i = 0; i < runs.size(); i++) {
            var run = runs.get(i);
            if (run.runId().equals(runId)) {
                var next = new ArrayList<>(runs);
                next.remove(i);
                return new FactoryRunSet(next, pendingOutputs - (run.pendingOutput() ? 1 : 0), rejectedEntries);
            }
        }
        throw new IllegalArgumentException("Unknown factory run");
    }

    private static int pendingChange(FrozenRecipeRun before, FrozenRecipeRun after) {
        return Boolean.compare(after.pendingOutput(), before.pendingOutput());
    }

    public FactoryRunSet applyFailureDecisions(Map<UUID, FrozenRecipeRun> replacements, Set<UUID> discarded) {
        Objects.requireNonNull(replacements, "replacements");
        Objects.requireNonNull(discarded, "discarded");
        if (replacements.isEmpty() && discarded.isEmpty()) {
            return this;
        }
        if (replacements.keySet().stream().anyMatch(discarded::contains)) {
            throw new IllegalArgumentException("A failed run cannot be both replaced and discarded");
        }
        var next = new ArrayList<FrozenRecipeRun>(runs.size());
        var resolved = new HashSet<UUID>();
        for (var current : runs) {
            if (discarded.contains(current.runId())) {
                if (current.pendingOutput() || current.state() != RecipeRunState.RUNNING) {
                    throw new IllegalArgumentException("Only active paid runs may be discarded");
                }
                resolved.add(current.runId());
                continue;
            }
            var replacement = replacements.get(current.runId());
            if (replacement != null) {
                if (!current.sameRecipe(replacement) || current.state() != RecipeRunState.RUNNING || replacement.state() != RecipeRunState.RUNNING || replacement.progress() > current.progress() || replacement.lastProgressTick() <= current.lastProgressTick()) {
                    throw new IllegalArgumentException("Invalid resource failure run replacement");
                }
                next.add(replacement);
                resolved.add(current.runId());
            } else {
                next.add(current);
            }
        }
        var expectedIds = new HashSet<>(replacements.keySet());
        expectedIds.addAll(discarded);
        if (!resolved.equals(expectedIds)) {
            throw new IllegalArgumentException("Unknown resource failure run");
        }

        // Failure policies can only discard or replace active runs.
        return new FactoryRunSet(next, pendingOutputs, rejectedEntries);
    }
}
