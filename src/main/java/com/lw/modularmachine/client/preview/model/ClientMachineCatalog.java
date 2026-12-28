package com.lw.modularmachine.client.preview.model;

import com.lw.modularmachine.client.preview.render.PreviewSceneCache;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One atomic server-authored display generation, separate from StructureService
 * authority.
 */
public final class ClientMachineCatalog {

    public record Machine(
                          ResourceLocation id,
                          String translation,
                          int color,
                          MachinePreviewDefinition preview,
                          String prefix,
                          List<MachineJeiPayloads.ModifierDisplay> modifiers) {

        public Machine(ResourceLocation id, String translation, int color, MachinePreviewDefinition preview) {
            this(id, translation, color, preview, "", List.of());
        }

        public Machine {
            MachineDefinition.requireTranslationKey(id, translation);
            modifiers = List.copyOf(modifiers);
        }

        public List<MachineJeiPayloads.Part> parts() {
            return preview.minimum();
        }
    }

    private static final class Pending {

        final MachineJeiPayloads.Snapshot header;
        final List<MachineJeiPayloads.Part> parts = new ArrayList<>();

        Pending(MachineJeiPayloads.Snapshot header) {
            this.header = header;
        }

        Machine finish() {
            if (parts.size() != header.total()) {
                throw new IllegalArgumentException("Incomplete display template stream");
            }

            return new Machine(
                    header.machine(),
                    header.translation(),
                    header.color(),
                    new MachinePreviewDefinition(parts, header.fixed(), header.segments()),
                    header.prefix(),
                    header.modifiers());
        }
    }

    private static volatile Map<ResourceLocation, Machine> active = Map.of();
    private static final Map<ResourceLocation, Pending> pending = new LinkedHashMap<>();
    private static boolean receiving, published;
    private static long epoch = -1;
    private static long generation;
    private static int expected;
    private static long positions;

    private ClientMachineCatalog() {}

    /** Render workers only see complete immutable display generations. */
    public static int color(ResourceLocation id) {
        return color(active, id);
    }

    private static int color(Map<ResourceLocation, Machine> catalog, ResourceLocation id) {
        var machine = catalog.get(id);
        return machine == null ? DedicatedControllerCatalog.color(id) : machine.color();
    }

    public static String translation(ResourceLocation machine) {
        var value = active.get(machine);
        return value == null ? MachineDefinition.defaultTranslationKey(machine) : value.translation();
    }

    public static Map<ResourceLocation, Machine> machines() {
        return active;
    }

    /** An empty, completely received generation is still a published catalog. */
    public static boolean hasPublishedGeneration() {
        return published;
    }

    /** Local publication identity. A partial stream never advances it, even on a server epoch change. */
    public static long generation() {
        return generation;
    }

    private static void generationChanged() {
        generation++;
        PreviewSceneCache.catalogChanged();
    }

    public static void receive(MachineJeiPayloads.Snapshot packet) {
        try {
            receiveChunk(packet);
        } catch (RuntimeException invalid) {
            pending.clear();
            receiving = false;
            throw invalid;
        }
    }

    private static void receiveChunk(MachineJeiPayloads.Snapshot packet) {
        if (packet.start() == -1) {
            pending.clear();
            receiving = true;
            epoch = packet.epoch();
            expected = packet.machines();
            positions = 0;
            return;
        }
        if (!receiving || epoch != packet.epoch() || expected != packet.machines()) {
            throw new IllegalArgumentException("Unpaired preview generation");
        }
        if (packet.start() == -2) {
            if (pending.size() != expected) {
                throw new IllegalArgumentException("Incomplete preview generation");
            }
            var complete = new LinkedHashMap<ResourceLocation, Machine>();
            pending.forEach((id, value) -> complete.put(id, value.finish()));
            var previousCatalog = active;
            active = Map.copyOf(complete);
            published = true;
            receiving = false;
            pending.clear();
            generationChanged();
            // A controller may keep the same block state when its baked tint changes.
            var client = Minecraft.getInstance();
            if (client != null && client.level != null && (complete.values().stream()
                    .anyMatch(machine -> color(previousCatalog, machine.id()) != machine.color()) || previousCatalog.values().stream().anyMatch(machine -> !complete.containsKey(machine.id()) && machine.color() != DedicatedControllerCatalog.color(machine.id())))) {
                client.levelRenderer.allChanged();
            }
            return;
        }
        if (packet.parts().isEmpty()) {
            throw new IllegalArgumentException("Invalid preview total");
        }
        var previous = pending.get(packet.machine());
        if (previous == null) {
            if (packet.start() != 0 || pending.size() >= expected) {
                throw new IllegalArgumentException("Missing preview header");
            }
            previous = new Pending(packet);
            pending.put(packet.machine(), previous);
        } else if (packet.start() == 0 || !packet.segments().isEmpty() || !packet.modifiers().isEmpty() || previous.header.total() != packet.total() || previous.header.fixed() != packet.fixed() || previous.header.color() != packet.color() || !previous.header.prefix().equals(packet.prefix()) || !previous.header.translation().equals(packet.translation())) {
            throw new IllegalArgumentException("Changed preview metadata");
        }
        if (previous.parts.size() != packet.start() || (positions += packet.parts().size()) > (long) MachineJeiPayloads.MAX_PARTS - 1 + expected) {
            throw new IllegalArgumentException("Invalid preview chunk ordering/size");
        }
        previous.parts.addAll(packet.parts());
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        active = Map.of();
        pending.clear();
        receiving = false;
        published = false;
        epoch = -1;
        generationChanged();
    }
}
