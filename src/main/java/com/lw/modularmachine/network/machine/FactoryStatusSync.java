package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration.Change;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration.ConfigurationResult;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.network.SnapshotPages;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryAction;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryActionRequest;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryStatusPayload;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryStatusThread;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryThreadActionPayload;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryThreadResultPayload;

import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Internal ordered stream owned by one open factory menu. */
public final class FactoryStatusSync {

    static final int PAGE_BYTES = 64 * 1024;
    private static final int SCAN_LIMIT = 1024;
    private static final int ROW_LIMIT = 512;

    private FactoryStatusSync() {}

    public static final class Sender {

        private final ArrayDeque<SnapshotPages.Part> pending = new ArrayDeque<>();
        private final List<FactoryStatusThread> sent = new ArrayList<>();
        private FactoryStatusPayload header;
        private long directory = Long.MIN_VALUE;
        private long definitions;
        private long recipes;
        private long generation;
        private long lastRequest;
        private long lastTick = Long.MIN_VALUE;
        private long sequence;
        private int cursor;

        public long generation() {
            return header == null ? 0 : generation;
        }

        public SnapshotPages.Part poll(FactoryControllerBlockEntity factory, long tick, RegistryAccess registries) {
            if (lastTick == tick) {
                return null;
            }
            lastTick = tick;
            long currentDirectory = factory.threadConfiguration().directoryGeneration();
            boolean reset = directory != currentDirectory || header == null || !header.machineId().equals(factory.machineId());
            if (reset) {
                directory = currentDirectory;
                sent.clear();
                pending.clear();
                cursor = 0;
            } else if (!pending.isEmpty()) {
                return pending.removeFirst();
            }
            long currentDefinitions = StructureService.definitionEpoch();
            long currentRecipes = MachineRecipeService.publicationRevision(factory.getLevel().getServer());
            if (reset || currentDefinitions != definitions || currentRecipes != recipes) {
                generation++;
                definitions = currentDefinitions;
                recipes = currentRecipes;
            }
            var allowance = MachineStatusSnapshots.allowance(factory);
            var current = MachineStatusSnapshots.factoryStatus(factory, generation, allowance, -1, List.of());
            var channels = factory.scheduler().channels();
            var changes = new ArrayList<FactoryStatusThread>();
            int scans = Math.min(SCAN_LIMIT, channels.size());
            for (int i = 0; i < scans && changes.size() < ROW_LIMIT; i++) {
                var state = channels.get(cursor);
                String id = state.threadId();
                var runs = factory.runState().view().get(id);
                var run = firstRun(runs);
                var previous = cursor < sent.size() ? sent.get(cursor) : null;
                if (changed(previous, state, run)) {
                    var row = MachineStatusSnapshots.threadStatus(state, run);
                    if (previous == null) {
                        sent.add(row);
                    } else {
                        sent.set(cursor, row);
                    }
                    changes.add(row);
                }
                if (++cursor == channels.size()) {
                    cursor = 0;
                    break;
                }
            }
            if (!reset && changes.isEmpty() && current.equals(header)) {
                return null;
            }
            header = current;
            var payload = MachineStatusSnapshots
                    .factoryStatus(factory, generation, allowance, reset ? channels.size() : -1, changes);
            SnapshotPages
                    .send(payload, MachinePayloads.FACTORY_STATUS_CODEC, ++sequence, registries, PAGE_BYTES, pending::add);
            return pending.removeFirst();
        }

        /**
         * One server-side response, independent of the position of the background scan.
         */
        public FactoryThreadResultPayload apply(FactoryControllerBlockEntity factory, FactoryThreadActionPayload payload) {
            var request = payload.request();
            if (header == null || request.sequence() <= lastRequest || !request.machineId().equals(factory.machineId()) || !request.position().equals(factory.getBlockPos())) {
                return null;
            }
            lastRequest = request.sequence();
            var configuration = factory.threadConfiguration();
            if (!current(factory, request)) {
                return stale(request);
            }
            var change = switch (request.action()) {
                case SET_LOCKED_RECIPE -> Change.lockedRecipe(payload.lockedRecipe());
                case SET_ENABLED -> Change.enabled(payload.enabled());
                case SET_PARALLEL_LIMIT -> Change.parallelLimit(payload.parallelLimit(), payload.upgradeRevision());
            };
            var result = configuration.updateResult(request.threadId(), request.expectedRevision(), change);
            if (!current(factory, request)) {
                return stale(request);
            }
            var state = factory.scheduler().channel(request.threadId());
            FactoryStatusThread row = null;
            if (state == null) {
                result = ConfigurationResult.THREAD_NOT_FOUND;
            } else {
                var runs = factory.runState().view().get(request.threadId());
                var run = firstRun(runs);
                row = MachineStatusSnapshots.threadStatus(state, run);
            }
            return new FactoryThreadResultPayload(MachinePayloads.FACTORY_STATUS_VERSION, request, result, sequence, row);
        }

        private boolean current(FactoryControllerBlockEntity factory, FactoryActionRequest request) {
            return request.generation() == generation && directory == factory.threadConfiguration().directoryGeneration() && header.machineId().equals(factory.machineId()) && definitions == StructureService.definitionEpoch() && recipes == MachineRecipeService.publicationRevision(factory.getLevel().getServer());
        }

        private FactoryThreadResultPayload stale(FactoryActionRequest request) {
            return new FactoryThreadResultPayload(
                    MachinePayloads.FACTORY_STATUS_VERSION,
                    request,
                    ConfigurationResult.STALE,
                    sequence,
                    null);
        }

        private static FrozenRecipeRun firstRun(FactoryRunSet runs) {
            if (runs == null || runs.runs().isEmpty()) {
                return null;
            }

            return runs.runs().getFirst();
        }

        private static boolean changed(FactoryStatusThread previous, FactoryThreadState state, FrozenRecipeRun run) {
            if (previous == null || previous.revision() != state.revision()) {
                return true;
            }
            if (run == null) {
                return !previous.runState().isEmpty();
            }
            return !previous.runId().equals(run.runId()) || !previous.runState().equals(run.state().name()) || previous.progress() != run.progress() || previous.duration() != run.duration();
        }

        public void clear() {
            pending.clear();
            sent.clear();
            header = null;
        }
    }

    public static final class Receiver {

        private final SnapshotPages.Receiver<FactoryStatusPayload> pages = new SnapshotPages.Receiver<>(
                MachinePayloads.FACTORY_STATUS_CODEC);
        private final List<FactoryStatusThread> rows = new ArrayList<>();
        private final List<FactoryStatusThread> view = Collections.unmodifiableList(rows);
        private final Map<String, Integer> positions = new HashMap<>();
        private final Map<String, Long> acknowledged = new HashMap<>();
        private long nextRequest;
        private FactoryActionRequest pending;
        private FactoryThreadResultPayload result;
        private int expected = -1;
        private FactoryStatusPayload status;
        private long sequence;

        public void accept(SnapshotPages.Part part, BlockPos position, RegistryAccess registries) {
            if (part.sequence() <= sequence) {
                return;
            }
            var update = pages.accept(part, registries);
            if (update == null || !update.position().equals(position)) {
                return;
            }
            if (status != null && update.generation() < status.generation()) {
                return;
            }
            if (update.initialSize() >= 0) {
                clear();
                expected = update.initialSize();
            } else if (part.sequence() != sequence + 1 || expected < 0 || status != null && !status.machineId().equals(update.machineId())) {
                clear();
                return;
            } else if (status != null && status.generation() != update.generation()) {
                clearActions();
            }
            sequence = part.sequence();
            boolean loading = rows.size() < expected;
            for (var row : update.threads()) {
                if (!row.machineId().equals(update.machineId())) {
                    clear();
                    return;
                }
                if (loading) {
                    if (rows.size() >= expected || positions.putIfAbsent(row.threadId(), rows.size()) != null) {
                        clear();
                        return;
                    }
                    rows.add(row);
                } else {
                    var index = positions.get(row.threadId());
                    if (index == null) {
                        clear();
                        return;
                    }
                    // An older snapshot may finish after the edit, even at the same row revision.
                    if (sequence > acknowledged.getOrDefault(row.threadId(), 0L) && row.revision() >= rows.get(index).revision()) {
                        rows.set(index, row);
                    }
                }
            }
            if (!acknowledged.isEmpty()) {
                acknowledged.values().removeIf(through -> through <= sequence);
            }
            if (rows.size() == expected) {
                status = update;
            }
        }

        public FactoryActionRequest request(int containerId, UUID session, String threadId, FactoryAction action) {
            var row = thread(threadId);
            if (row == null || !status.persistentStateValid()) {
                return null;
            }
            pending = new FactoryActionRequest(
                    containerId,
                    session,
                    status.generation(),
                    status.position(),
                    status.machineId(),
                    threadId,
                    ++nextRequest,
                    row.revision(),
                    action);
            result = null;
            return pending;
        }

        public void acceptResult(FactoryThreadResultPayload reply) {
            var key = reply.request();
            if (!key.equals(pending) || status == null || status.generation() != key.generation()) {
                return;
            }
            pending = null;
            result = reply;
            var row = reply.thread();
            var index = positions.get(key.threadId());
            if (index == null || row == null) {
                return;
            }
            var previous = rows.get(index);
            if (row.revision() > previous.revision() || row.revision() == previous.revision() && reply.throughSequence() >= sequence) {
                rows.set(index, row);
                if (reply.throughSequence() > sequence) {
                    acknowledged.put(row.threadId(), reply.throughSequence());
                }
            }
        }

        public FactoryThreadResultPayload result(FactoryActionRequest request) {
            if (result != null && result.request().equals(request)) {
                return result;
            }

            return null;
        }

        private void clearActions() {
            pending = null;
            result = null;
            acknowledged.clear();
        }

        /**
         * Most recent update for the status header. The complete live list is exposed
         * by threads().
         */
        public FactoryStatusPayload status() {
            return status;
        }

        public List<FactoryStatusThread> threads() {
            return status == null ? List.of() : view;
        }

        public FactoryStatusThread thread(String id) {
            var index = positions.get(id);
            if (status == null || index == null) {
                return null;
            }

            return rows.get(index);
        }

        public void clear() {
            pages.clear();
            rows.clear();
            positions.clear();
            clearActions();
            expected = -1;
            status = null;
        }
    }
}
