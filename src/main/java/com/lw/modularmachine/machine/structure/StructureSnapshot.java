package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import java.util.Arrays;
import java.util.BitSet;
import java.util.concurrent.CancellationException;

/**
 * Server-owned capture builder; only its detached immutable result reaches
 * workers.
 */
public final class StructureSnapshot {

    private StructureSnapshot() {}

    /**
     * Checks are sorted and include every modifier dependency, including on a
     * partial capture.
     */
    private static int slot(int[] checks, int index) {
        return index < checks.length && checks[index] == index ? index : Arrays.binarySearch(checks, index);
    }

    public record Result(
                         VerificationFailure failure,
                         int failedIndex,
                         StructureModifierTracker.Reference modifiers,
                         StructureRoles roles) {

        public boolean matched() {
            return failure == VerificationFailure.NONE;
        }
    }

    public static final class Capture {

        private final CompiledStructure pattern;
        private final StructureRoles previous;
        private final int[] checks;
        private final BlockState[] states;
        private final BlockState[] baseStates;
        private final CheckResult[] details;
        private final boolean[] modifierScripts;
        private final Long2ObjectMap<LevelChunk> chunks = new Long2ObjectOpenHashMap<>();
        private int cursor;
        private int modifierCursor;

        public Capture(CompiledStructure pattern, int[] checks) {
            this(pattern, checks, null);
        }

        Capture(CompiledStructure pattern, int[] checks, StructureRoles previous) {
            this.previous = previous;
            this.pattern = pattern;
            var required = new BitSet();
            for (int index : checks) {
                required.set(index);
            }
            for (var condition : pattern.modifierPlan().conditions) {
                required.set(condition.part());
            }
            this.checks = required.stream().toArray();
            states = new BlockState[this.checks.length];
            baseStates = new BlockState[states.length];
            details = new CheckResult[states.length];
            modifierScripts = new boolean[pattern.modifierPlan().conditions.size()];
        }

        public boolean complete() {
            return cursor == checks.length && modifierCursor == modifierScripts.length;
        }

        public int advance(ServerLevel level, int batch) {
            ServerThreadGuard.require(level, "Structure snapshot captured");
            // Cached chunks are scoped to this main-thread slice; unloaded chunks cannot
            // remain reachable through a capture spanning multiple server ticks.
            chunks.clear();
            int used = 0;
            while (used < batch && cursor < checks.length) {
                int slot = cursor++;
                int index = checks[slot];
                var pos = pattern.position(index);
                long key = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
                LevelChunk chunk = null;
                if (!level.isOutsideBuildHeight(pos)) {
                    if (chunks.containsKey(key)) {
                        chunk = chunks.get(key);
                    } else {
                        chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
                        chunks.put(key, chunk);
                    }
                }
                if (chunk != null) {
                    var capturedChunk = chunk;
                    var state = chunk.getBlockState(pos);
                    states[slot] = state;
                    baseStates[slot] = pattern.snapshotState(index, state);
                    var part = pattern.definition.parts().get(index);
                    details[slot] = CompiledStructure.checkDetails(state, part, () -> capturedChunk.getBlockEntity(pos));
                    if (details[slot] == CheckResult.MATCH && part.scriptCondition() != null && !part.scriptCondition().matches(level, pos, state)) {
                        details[slot] = CheckResult.MISMATCH;
                    }
                }
                used++;
            }
            while (used < batch && modifierCursor < modifierScripts.length) {
                var condition = pattern.modifierPlan().conditions.get(modifierCursor);
                int slot = slot(checks, condition.part());
                var pos = pattern.position(condition.part());
                var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
                if (chunk == null) {
                    states[slot] = null;
                    details[slot] = CheckResult.UNAVAILABLE;
                }
                var state = states[slot];
                modifierScripts[modifierCursor++] = state != null && (condition.script() == null || condition.script().matches(level, pos, state));
                used++;
            }
            chunks.clear();

            return used;
        }

        public Detached finish() {
            if (!complete()) {
                throw new IllegalStateException("Structure snapshot is incomplete");
            }
            return new Detached(pattern, checks, states, baseStates, details, modifierScripts, previous);
        }
    }

    /** Owns completed arrays. The capture cannot modify them after finish. */
    public static final class Detached {

        private final CompiledStructure pattern;
        private final int[] checks;
        private final BlockState[] states;
        private final BlockState[] baseStates;
        private final CheckResult[] details;
        private final boolean[] modifierScripts;

        private final StructureRoles previous;

        private Detached(CompiledStructure pattern, int[] checks, BlockState[] states, BlockState[] baseStates, CheckResult[] details, boolean[] modifierScripts, StructureRoles previous) {
            this.previous = previous;
            this.pattern = pattern;
            this.checks = checks;
            this.states = states;
            this.baseStates = baseStates;
            this.details = details;
            this.modifierScripts = modifierScripts;
        }

        public Result match() {
            var plan = pattern.modifierPlan();
            var modifiers = plan.referenceSnapshot(
                    pattern,
                    previous,
                    checks,
                    index -> states[slot(checks, index)],
                    index -> modifierScripts[index]);
            if (modifiers.failure() != VerificationFailure.NONE) {
                return new Result(modifiers.failure(), modifiers.failedPart(), modifiers, null);
            }
            for (int slot = 0; slot < checks.length; slot++) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new CancellationException();
                }
                int index = checks[slot];
                var result = pattern.matchSnapshot(index, baseStates[slot], details[slot]);
                if (result == CheckResult.MISMATCH && plan.allows(index, modifiers)) {
                    result = details[slot] == CheckResult.MISMATCH ? CheckResult.MATCH : details[slot];
                }
                if (result != CheckResult.MATCH) {
                    var failure = switch (result) {
                        case UNAVAILABLE -> VerificationFailure.CHUNK_UNAVAILABLE;
                        case UNSUPPORTED -> VerificationFailure.UNSUPPORTED_SCHEMA;
                        default -> VerificationFailure.MISMATCH;
                    };
                    return new Result(failure, index, modifiers, null);
                }
            }

            var roles = previous == null ? null : modifiers.roles;
            return new Result(VerificationFailure.NONE, -1, modifiers, roles);
        }
    }
}
