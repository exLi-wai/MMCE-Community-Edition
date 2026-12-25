package com.lw.modularmachine.machine.network;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.blockentity.ae2.NetworkHatchBlockEntity;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Shared bounded main-thread work; no external storage callback enters recipe
 * planning.
 */
public final class NetworkHatchService {

    private static final ArrayDeque<Work> READY = new ArrayDeque<>();
    private static final Set<Work> MEMBERS = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Map<NetworkHatchBlockEntity, Work> HATCHES = new IdentityHashMap<>();

    /**
     * One bounded visit in the shared network budget, including order observation.
     */
    public interface Work {

        MinecraftServer server();

        boolean current();

        void networkStep();
    }

    private NetworkHatchService() {}

    public static void add(NetworkHatchBlockEntity hatch) {
        if (hatch.getLevel() instanceof ServerLevel && !HATCHES.containsKey(hatch)) {
            var work = new HatchWork(hatch);
            HATCHES.put(hatch, work);
            add(work);
        }
    }

    public static void remove(NetworkHatchBlockEntity hatch) {
        var work = HATCHES.remove(hatch);
        if (work != null) {
            remove(work);
        }
    }

    public static void add(Work work) {
        if (MEMBERS.add(work)) {
            READY.addLast(work);
        }
    }

    public static void remove(Work work) {
        if (MEMBERS.remove(work)) {
            READY.remove(work);
        }
        if (work instanceof HatchWork hatch) {
            HATCHES.remove(hatch.hatch());
        }
    }

    private record HatchWork(NetworkHatchBlockEntity hatch) implements Work {

        @Override
        public MinecraftServer server() {
            return hatch.getLevel() instanceof ServerLevel level ? level.getServer() : null;
        }

        @Override
        public boolean current() {
            return hatch.getLevel() instanceof ServerLevel level && !hatch.isRemoved() && level.hasChunkAt(hatch.getBlockPos()) && level.getBlockEntity(hatch.getBlockPos()) == hatch;
        }

        @Override
        public void networkStep() {
            hatch.networkStep();
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        long deadline = System.nanoTime() + 2_000_000L;
        int visits = Math.min(64, READY.size());
        for (int work = 0; work < visits && !READY.isEmpty() && System.nanoTime() < deadline; work++) {
            var workItem = READY.removeFirst();
            if (workItem.server() != event.getServer() || !workItem.current()) {
                remove(workItem);
                continue;
            }
            try {
                workItem.networkStep();
            } catch (RuntimeException failure) {
                remove(workItem);
                ModularMachine.LOGGER.error("Network work stopped for {}", workItem, failure);
            }
            if (MEMBERS.contains(workItem)) {
                READY.addLast(workItem);
            }
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        PatternProductionService.stopped();
        READY.clear();
        MEMBERS.clear();
        HATCHES.clear();
    }
}
