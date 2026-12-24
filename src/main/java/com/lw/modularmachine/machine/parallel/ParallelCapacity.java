package com.lw.modularmachine.machine.parallel;

import com.lw.modularmachine.block.mmcece.controller.ParallelControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.controller.ParallelControllerBlockEntity;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

/**
 * Indexed, immutable admission proof. Paid runs never consult component
 * settings again.
 */
public final class ParallelCapacity {

    private record Source(
                          BlockPos position,
                          BlockState state,
                          ParallelControllerBlockEntity identity,
                          long revision,
                          int value,
                          int maximum) {

        boolean current(ServerLevel level) {
            return level.hasChunkAt(position) && level.getBlockState(position) == state && (identity == null || level.getBlockEntity(position) == identity && !identity.isRemoved() && identity.schemaSupported() && identity.revision() == revision && identity.parallelism() == value && identity.maximum() == maximum);
        }
    }

    public static final class Snapshot {

        private final ServerLevel level;
        private final List<Source> sources;
        private final int limit;

        private Snapshot(ServerLevel level, List<Source> sources, int limit) {
            this.level = level;
            this.sources = List.copyOf(sources);
            this.limit = limit;
        }

        public int limit() {
            return limit;
        }

        public boolean current() {
            ServerThreadGuard.require(level, "Parallel capacity proof");

            return sources.stream().allMatch(source -> source.current(level));
        }
    }

    /** Remaining shared hardware and machine ceiling for one new logical batch. */
    public record Allowance(int extraHardware, int maximum) {

        public static final Allowance SINGLE = new Allowance(0, 1);
        public static final Allowance UNAVAILABLE = new Allowance(0, 0);

        public Allowance {
            if (extraHardware < 0 || maximum < 0) {
                throw new IllegalArgumentException("Invalid parallel allowance");
            }
        }

        public int limit(int base, int threadCeiling) {
            return Math.min(threadCeiling, limit(base));
        }

        public int limit(int base) {
            return base <= 0 ? 0 : (int) Math.min(maximum, (long) base + extraHardware);
        }
    }

    public static Allowance remaining(MachineDefinition definition, int hardware, long usedHardware, long usedExtra) {
        if (!definition.parallelizable()) {
            return Allowance.SINGLE;
        }
        // A factory's other paid batches consume extras, never its independent
        // business threads' first instance. Use each run's frozen base for hardware.
        int available = (int) Math.max(0L, hardware - 1L - usedHardware);
        int maximum = (int) Math.max(1L, definition.maxParallelism() - usedExtra);

        return new Allowance(available, maximum);
    }

    private ParallelCapacity() {}

    public static Snapshot capture(StructureService.Registration registration, ServerLevel level) {
        ServerThreadGuard.require(level, "Parallel capacity capture");
        if (!registration.pattern.definition.parallelizable()) {
            return new Snapshot(level, List.of(), 1);
        }
        long total = registration.pattern.definition.internalParallelism();
        int maximum = registration.pattern.definition.maxParallelism();
        var sources = new ArrayList<Source>();
        for (int index : registration.parallelParts()) {
            var position = registration.pattern.position(index);
            if (!level.hasChunkAt(position)) {
                throw new IllegalStateException("Unloaded parallel controller position");
            }
            var state = level.getBlockState(position);
            if (!registration.roles().permits(index, state.getBlock())) {
                throw new IllegalStateException("Parallel controller proof changed");
            }
            ParallelControllerBlockEntity parallel = null;
            if (state.getBlock() instanceof ParallelControllerBlock) {
                if (!(level.getBlockEntity(position) instanceof ParallelControllerBlockEntity found) || !found.schemaSupported()) {
                    throw new IllegalStateException("Unavailable parallel controller");
                }
                parallel = found;
                total = Math.min(maximum, total + parallel.parallelism());
            }
            sources.add(
                    new Source(
                            position,
                            state,
                            parallel,
                            parallel == null ? 0 : parallel.revision(),
                            parallel == null ? 0 : parallel.parallelism(),
                            parallel == null ? 0 : parallel.maximum()));
        }

        return new Snapshot(level, sources, (int) Math.max(1, Math.min(maximum, total)));
    }
}
