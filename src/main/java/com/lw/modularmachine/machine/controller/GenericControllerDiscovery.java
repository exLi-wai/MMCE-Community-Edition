package com.lw.modularmachine.machine.controller;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.machine.controller.lifecycle.MachineComponent;
import com.lw.modularmachine.machine.structure.AsyncStructureWork;
import com.lw.modularmachine.machine.structure.CompiledStructure;
import com.lw.modularmachine.machine.structure.DynamicStructureMatcher;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.structure.StructureSnapshot;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/**
 * Selection hints only. Production always needs a current StructureService
 * proof.
 */
public final class GenericControllerDiscovery implements MachineComponent {

    private static MinecraftServer budgetServer;
    private static int tick;
    private static long deadline;
    private long epoch = -1, revision = -1;
    private MachineOrientation orientation;
    private ResourceLocation blueprint, dedicated;
    private boolean factory;
    private List<MachineDefinition> candidates = List.of();
    private CompletableFuture<CompiledStructure> layout;
    private CompletableFuture<DynamicStructureMatcher> dynamicPreparation;
    private DynamicStructureMatcher dynamicMatcher;
    private CompiledStructure pattern;
    private StructureSnapshot.Capture capture;
    private AsyncStructureWork.Permit permit;
    private CompletableFuture<StructureSnapshot.Result> matching;
    private int candidateIndex;

    public ResourceLocation advance(ServerLevel level, BlockPos origin, MachineOrientation pose, ResourceLocation target, ResourceLocation fixed, boolean factoryController) {
        ServerThreadGuard.require(level, "Controller discovery");
        var selected = target == null ? null : StructureService.definition(target);
        if (selected != null && selected.allows(pose)) {
            clear();
            return target;
        }
        if (fixed != null) {
            clear();
            var definition = StructureService.definition(fixed);
            return definition != null && definition.allows(pose) && (!definition.requiresBlueprint() || fixed.equals(target)) ? fixed : null;
        }
        if (!refresh(
                StructureService.definitionEpoch(),
                StructureService.worldRevision(level),
                pose,
                target,
                fixed,
                factoryController,
                () -> StructureService.definitionsSnapshot().values().stream()
                        .filter(definition -> !definition.requiresBlueprint() && (factoryController || !definition.factoryOnly()))
                        .sorted(Comparator.comparing(MachineDefinition::id)).toList())) {
            return null;
        }
        if (budgetServer != level.getServer() || tick != level.getServer().getTickCount()) {
            budgetServer = level.getServer();
            tick = budgetServer.getTickCount();
            deadline = System.nanoTime() + 1_000_000L;
        }
        try {
            if (matching != null) {
                if (!matching.isDone()) {
                    return null;
                }
                boolean matched = matching.join().matched();
                var id = pattern.definition.id();
                next();
                return matched ? id : null;
            }
            var definition = candidates.get(candidateIndex);
            if (!definition.allows(pose)) {
                next();
                return null;
            }
            if (definition.hasDynamicPatterns()) {
                if (!prepareDynamic(
                        () -> AsyncStructureWork.submit(() -> new DynamicStructureMatcher(definition, origin, pose)))) {
                    return null;
                }
                while (!dynamicMatcher.complete() && System.nanoTime() < deadline) {
                    dynamicMatcher.advance(level, 128, (position, contents) -> {});
                }
                if (!dynamicMatcher.complete()) {
                    return null;
                }
                if (!dynamicMatcher.matched()) {
                    next();
                    return null;
                }
            }
            if (layout == null) {
                if (definition.hasDynamicPatterns()) {
                    var lengths = dynamicMatcher.lengths();
                    layout = AsyncStructureWork.prepare(definition, lengths, origin, pose);
                } else {
                    layout = AsyncStructureWork.prepare(definition, origin, pose);
                }
            }
            if (layout == null || !layout.isDone()) {
                return null;
            }
            if (pattern == null) {
                pattern = layout.join();
            }
            if (!beginCapture(pattern)) {
                return null;
            }
            while (!capture.complete() && System.nanoTime() < deadline) {
                capture.advance(level, 256);
            }
            if (capture.complete()) {
                var detached = capture.finish();
                matching = AsyncStructureWork.submit(detached::match);
                if (matching != null) {
                    var ownedPermit = permit;
                    matching.whenComplete((result, failure) -> ownedPermit.close());
                    permit = null;
                    capture = null;
                }
            }
        } catch (RuntimeException invalid) {
            next();
        }
        return null;
    }

    /**
     * Detached selection state; unrelated world changes wait for the current pass.
     */
    boolean refresh(long currentEpoch, long currentRevision, MachineOrientation pose, ResourceLocation target, ResourceLocation fixed, boolean factoryController, Supplier<List<MachineDefinition>> definitions) {
        if (epoch != currentEpoch || orientation != pose || !Objects.equals(blueprint, target) || !Objects.equals(dedicated, fixed) || factory != factoryController) {
            clear();
            epoch = currentEpoch;
            revision = currentRevision;
            orientation = pose;
            blueprint = target;
            dedicated = fixed;
            factory = factoryController;
            candidates = List.copyOf(definitions.get());
        } else if (candidateIndex >= candidates.size() && revision != currentRevision) {
            // Coalesce world changes until this pass has completed. Detached preparation
            // and partial captures must not restart every changing server tick.
            candidateIndex = 0;
            revision = currentRevision;
        }

        return candidateIndex < candidates.size();
    }

    boolean prepareDynamic(Supplier<CompletableFuture<DynamicStructureMatcher>> prepare) {
        if (dynamicMatcher != null) {
            return true;
        }
        if (dynamicPreparation == null) {
            dynamicPreparation = prepare.get();
        }
        if (dynamicPreparation == null || !dynamicPreparation.isDone()) {
            return false;
        }
        dynamicMatcher = dynamicPreparation.join();

        return true;
    }

    boolean beginCapture(CompiledStructure layout) {
        if (capture != null) {
            return true;
        }
        permit = AsyncStructureWork.acquireSnapshot();
        if (permit == null) {
            return false;
        }
        capture = new StructureSnapshot.Capture(layout, IntStream.range(0, layout.definition.parts().size()).toArray());
        return true;
    }

    /**
     * Formal verification shares the same permits and can displace an unfinished
     * capture.
     */
    @Override
    public void onContextInvalidated() {
        pauseCapture();
    }

    @Override
    public void onStructureFormed() {
        clear();
    }

    public void pauseCapture() {
        // Submitted matches own their permit until completion. Preserve the search
        // position and preparation across a pending proof of the current selection.
        if (permit != null) {
            permit.close();
            permit = null;
            capture = null;
        }
    }

    void next() {
        candidateIndex++;
        pauseCapture();
        matching = null;
        layout = null;
        dynamicPreparation = null;
        dynamicMatcher = null;
        pattern = null;
    }

    @Override
    public void onMachineUnload() {
        clear();
    }

    public void clear() {
        next();
        candidateIndex = 0;
        epoch = -1;
        revision = -1;
        orientation = null;
        blueprint = null;
        dedicated = null;
        candidates = List.of();
    }
}
