package com.lw.modularmachine.network.upgrade;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.upgrade.UpgradeDescriptions;
import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeRatio.Display;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.machine.upgrade.UpgradeDescriptionService;
import com.lw.modularmachine.network.MachineNetwork;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Server-authored descriptions. Owner rows are interpretations, never extra
 * inventories.
 */
public final class UpgradeBusPayloads {

    public static final MachineNetwork.Message<UpgradeBusPages.Page> TYPE = MachineNetwork.message(UpgradeBusPages.Page.class,
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "upgrade_bus_status"));
    /**
     * Complete snapshot codec. Only UpgradeBusPages.CODEC is registered on the
     * wire.
     */
    public static final StreamCodec<RegistryFriendlyByteBuf, Status> CODEC = StreamCodec
            .of(UpgradeBusPayloads::write, UpgradeBusPayloads::read);

    private UpgradeBusPayloads() {}

    public record BindingView(
                              BlockPos controller,
                              ResourceLocation machine,
                              boolean valid,
                              boolean active,
                              List<EntryView> entries,
                              List<ResourceLocation> incompatible,
                              int conflictCount,
                              List<ResourceLocation> conflicts) {

        public BindingView {
            controller = controller.immutable();
            if (machine == null || machine.getPath().isEmpty() || machine.toString().length() > 256 || !valid && (!entries.isEmpty() || !incompatible.isEmpty()) || active && !valid || conflictCount < 0) {
                throw new IllegalArgumentException("Invalid bound upgrade description");
            }
            entries = List.copyOf(entries);
            incompatible = List.copyOf(incompatible);
            conflicts = List.copyOf(conflicts);
            validateIdentifiers(incompatible, conflicts);
            if ((conflictCount == 0) != conflicts.isEmpty()) {
                throw new IllegalArgumentException("Invalid bound upgrade conflicts");
            }
        }
    }

    public record Status(
                         int containerId,
                         BlockPos position,
                         long revision,
                         boolean valid,
                         List<EntryView> entries,
                         ResourceLocation machine,
                         List<ResourceLocation> incompatible,
                         int conflictCount,
                         List<ResourceLocation> conflicts,
                         long bindingRevision,
                         List<BindingView> bindings,
                         List<String> descriptions) {

        public Status(int containerId, BlockPos position, long revision, boolean valid, List<EntryView> entries, ResourceLocation machine, List<ResourceLocation> incompatible, int conflictCount, List<ResourceLocation> conflicts, long bindingRevision, List<BindingView> bindings) {
            this(containerId, position, revision, valid, entries, machine, incompatible, conflictCount, conflicts,
                    bindingRevision, bindings, List.of());
        }

        public Status(int containerId, BlockPos position, long revision, boolean valid, List<EntryView> entries, ResourceLocation machine, List<ResourceLocation> incompatible, int conflictCount, List<ResourceLocation> conflicts) {
            this(containerId, position, revision, valid, entries, machine, incompatible, conflictCount, conflicts, 0,
                    List.of());
        }

        public Status(int containerId, BlockPos position, long revision, boolean valid, List<EntryView> entries, ResourceLocation machine, List<ResourceLocation> incompatible) {
            this(containerId, position, revision, valid, entries, machine, incompatible, 0, List.of());
        }

        public Status(int containerId, BlockPos position, long revision, boolean valid, List<EntryView> entries) {
            this(containerId, position, revision, valid, entries, null, List.of());
        }

        public Status {
            if (containerId < 0 || revision < 0 || bindingRevision < 0 || !valid && (!entries.isEmpty() || !incompatible.isEmpty()) || machine != null && (machine.getPath().isEmpty() || machine.toString().length() > 256)) {
                throw new IllegalArgumentException("Invalid upgrade bus status");
            }
            position = position.immutable();
            entries = List.copyOf(entries);
            incompatible = List.copyOf(incompatible);
            conflicts = List.copyOf(conflicts);
            bindings = List.copyOf(bindings);
            descriptions = UpgradeDescriptions.validate(descriptions);
            validateIdentifiers(incompatible, conflicts);
            if (conflictCount < 0 || (conflictCount == 0) != conflicts.isEmpty()) {
                throw new IllegalArgumentException("Invalid upgrade conflicts");
            }
            var owners = new HashSet<BlockPos>();
            if (bindings.stream().anyMatch(view -> !owners.add(view.controller()))) {
                throw new IllegalArgumentException("Duplicate upgrade owner description");
            }
        }
    }

    public record EntryView(ResourceLocation id, int parallelAdd, Display speed, Display energy, Display fluid) {

        public EntryView {
            if (id == null || id.toString().length() > 256 || parallelAdd < 0 || speed == null || energy == null || fluid == null) {
                throw new IllegalArgumentException("Invalid upgrade slot description");
            }
        }

        public static EntryView of(UpgradeEntry entry) {
            return new EntryView(
                    entry.id(),
                    entry.parallelAdd(),
                    entry.speed().display(),
                    entry.energy().display(),
                    entry.fluid().display());
        }
    }

    private static void validateIdentifiers(List<ResourceLocation> incompatible, List<ResourceLocation> conflicts) {
        if (incompatible.stream().anyMatch(id -> id.toString().length() > 256) || conflicts.stream().anyMatch(id -> id.toString().length() > 256) || conflicts.stream().distinct().count() != conflicts.size()) {
            throw new IllegalArgumentException("Invalid upgrade description identifiers");
        }
    }

    public static Status capture(int containerId, UpgradeBusBlockEntity bus) {
        bus.refreshUpgradeDefinitions();
        bus.refreshBinding();
        boolean valid = bus.schemaSupported() && bus.upgradeCatalogValid();
        var restrictions = bus.upgradeRestrictionStatus();
        var bindings = new ArrayList<BindingView>();
        for (var binding : bus.bindings()) {
            var description = bus.description(binding);
            boolean readable = bus.descriptionValid(binding);
            var conflicts = bus.upgradeRestrictionStatus(binding);
            var ids = conflicts.upgradeIds();
            var controller = binding.controller();
            var machine = binding.machine();
            boolean active = false;
            List<EntryView> entries;
            List<ResourceLocation> incompatible;
            if (readable) {
                active = bus.bindingActive(binding);
                entries = description.catalog().entries().stream().map(EntryView::of).toList();
                incompatible = description.incompatible();
            } else {
                entries = List.of();
                incompatible = List.of();
            }
            bindings.add(new BindingView(
                    controller,
                    machine,
                    readable,
                    active,
                    entries,
                    incompatible,
                    conflicts.totalViolations(),
                    ids));
        }
        var position = bus.getBlockPos();
        long revision = bus.upgradeRevision();
        List<EntryView> entries;
        ResourceLocation machine;
        List<ResourceLocation> incompatible;
        if (valid) {
            entries = bus.upgradeCatalog().entries().stream().map(EntryView::of).toList();
            machine = bus.boundMachine().orElse(null);
            incompatible = bus.incompatibleUpgrades();
        } else {
            entries = List.of();
            machine = bus.boundMachine().orElse(null);
            incompatible = List.of();
        }
        int conflictCount = restrictions.totalViolations();
        var conflicts = restrictions.upgradeIds();
        long bindingRevision = bus.bindingRevision();
        List<String> descriptions;
        if (valid) {
            descriptions = UpgradeDescriptionService.bus(bus);
        } else {
            descriptions = List.of();
        }

        return new Status(
                containerId,
                position,
                revision,
                valid,
                entries,
                machine,
                incompatible,
                conflictCount,
                conflicts,
                bindingRevision,
                bindings,
                descriptions);
    }

    // Each snapshot defines ordered lists on first use. Zero introduces a list,
    // positive references can only point to previously decoded immutable lists.
    private static void writeEntries(RegistryFriendlyByteBuf buffer, List<EntryView> entries, Map<ResourceLocation, Integer> ids, Map<List<EntryView>, Integer> effects) {
        var reference = effects.putIfAbsent(entries, effects.size() + 1);
        if (reference != null) {
            buffer.writeVarInt(reference);
            return;
        }
        buffer.writeVarInt(0);
        buffer.writeVarInt(entries.size());
        for (var entry : entries) {
            buffer.writeVarInt(ids.get(entry.id()));
            buffer.writeVarInt(entry.parallelAdd());
            UpgradeRatioCodec.write(buffer, entry.speed());
            UpgradeRatioCodec.write(buffer, entry.energy());
            UpgradeRatioCodec.write(buffer, entry.fluid());
        }
    }

    private static List<EntryView> readEntries(RegistryFriendlyByteBuf buffer, List<ResourceLocation> ids, List<List<EntryView>> effects) {
        int reference = readSize(buffer, effects.size());
        if (reference != 0) {
            return effects.get(reference - 1);
        }
        int size = readSize(buffer, buffer.readableBytes() / 11);
        var entries = new ArrayList<EntryView>();
        for (int index = 0; index < size; index++) {
            entries.add(
                    new EntryView(
                            ids.get(readSize(buffer, ids.size() - 1)),
                            buffer.readVarInt(),
                            UpgradeRatioCodec.read(buffer),
                            UpgradeRatioCodec.read(buffer),
                            UpgradeRatioCodec.read(buffer)));
        }
        var immutable = List.copyOf(entries);
        effects.add(immutable);
        return immutable;
    }

    private static void writeIds(RegistryFriendlyByteBuf buffer, List<ResourceLocation> ids) {
        buffer.writeVarInt(ids.size());
        for (var id : ids) {
            buffer.writeUtf(id.toString(), 256);
        }
    }

    private static List<ResourceLocation> readIds(RegistryFriendlyByteBuf buffer, int limit) {
        int size = readSize(buffer, limit);
        var ids = new ArrayList<ResourceLocation>();
        for (int index = 0; index < size; index++) {
            ids.add(ResourceLocation.parse(buffer.readUtf(256)));
        }
        return ids;
    }

    private static int readSize(RegistryFriendlyByteBuf buffer, int limit) {
        int size = buffer.readVarInt();
        if (size < 0 || size > limit) {
            throw new IllegalArgumentException("Upgrade description exceeds its resource budget");
        }
        return size;
    }

    private static void indexRows(Map<ResourceLocation, Integer> ids, List<EntryView> entries, List<ResourceLocation> incompatible) {
        for (var entry : entries) {
            ids.computeIfAbsent(entry.id(), ignored -> ids.size());
        }
        for (var id : incompatible) {
            ids.computeIfAbsent(id, ignored -> ids.size());
        }
    }

    private static void writeReferences(RegistryFriendlyByteBuf buffer, List<ResourceLocation> values, Map<ResourceLocation, Integer> ids, Map<List<ResourceLocation>, Integer> rejected) {
        var reference = rejected.putIfAbsent(values, rejected.size() + 1);
        if (reference != null) {
            buffer.writeVarInt(reference);
            return;
        }
        buffer.writeVarInt(0);
        buffer.writeVarInt(values.size());
        values.forEach(id -> buffer.writeVarInt(ids.get(id)));
    }

    private static List<ResourceLocation> readReferences(RegistryFriendlyByteBuf buffer, List<ResourceLocation> ids, List<List<ResourceLocation>> rejected) {
        int reference = readSize(buffer, rejected.size());
        if (reference != 0) {
            return rejected.get(reference - 1);
        }
        int count = readSize(buffer, buffer.readableBytes());
        var result = new ArrayList<ResourceLocation>();
        for (int i = 0; i < count; i++) {
            result.add(ids.get(readSize(buffer, ids.size() - 1)));
        }
        var immutable = List.copyOf(result);
        rejected.add(immutable);
        return immutable;
    }

    private static void write(RegistryFriendlyByteBuf buffer, Status status) {
        buffer.writeVarInt(status.containerId());
        buffer.writeBlockPos(status.position());
        buffer.writeVarLong(status.revision());
        buffer.writeBoolean(status.valid());
        // The same installed types can appear in every owner's interpretation.
        var ids = new LinkedHashMap<ResourceLocation, Integer>();
        indexRows(ids, status.entries(), status.incompatible());
        for (var binding : status.bindings()) {
            indexRows(ids, binding.entries(), binding.incompatible());
        }
        writeIds(buffer, List.copyOf(ids.keySet()));
        var effects = new LinkedHashMap<List<EntryView>, Integer>();
        var rejected = new LinkedHashMap<List<ResourceLocation>, Integer>();
        writeEntries(buffer, status.entries(), ids, effects);
        buffer.writeBoolean(status.machine() != null);
        if (status.machine() != null) {
            buffer.writeUtf(status.machine().toString(), 256);
        }
        writeReferences(buffer, status.incompatible(), ids, rejected);
        buffer.writeVarInt(status.conflictCount());
        writeIds(buffer, status.conflicts());
        buffer.writeVarLong(status.bindingRevision());
        buffer.writeVarInt(status.bindings().size());
        for (var binding : status.bindings()) {
            buffer.writeBlockPos(binding.controller());
            buffer.writeUtf(binding.machine().toString(), 256);
            buffer.writeBoolean(binding.valid());
            buffer.writeBoolean(binding.active());
            writeEntries(buffer, binding.entries(), ids, effects);
            writeReferences(buffer, binding.incompatible(), ids, rejected);
            buffer.writeVarInt(binding.conflictCount());
            writeIds(buffer, binding.conflicts());
        }
        UpgradeTextCodec.write(buffer, status.descriptions());
    }

    private static Status read(RegistryFriendlyByteBuf buffer) {
        int container = buffer.readVarInt();
        var position = buffer.readBlockPos();
        long revision = buffer.readVarLong();
        boolean valid = buffer.readBoolean();
        var ids = readIds(buffer, buffer.readableBytes());
        var effects = new ArrayList<List<EntryView>>();
        var rejected = new ArrayList<List<ResourceLocation>>();
        var entries = readEntries(buffer, ids, effects);
        ResourceLocation machine = null;
        if (buffer.readBoolean()) {
            machine = ResourceLocation.parse(buffer.readUtf(256));
        }
        var incompatible = readReferences(buffer, ids, rejected);
        int conflictCount = buffer.readVarInt();
        var conflicts = readIds(buffer, buffer.readableBytes());
        long bindingRevision = buffer.readVarLong();
        int count = readSize(buffer, buffer.readableBytes() / 15);
        var bindings = new ArrayList<BindingView>();
        for (int index = 0; index < count; index++) {
            var owner = buffer.readBlockPos();
            var ownerMachine = ResourceLocation.parse(buffer.readUtf(256));
            boolean ownerValid = buffer.readBoolean();
            boolean active = buffer.readBoolean();
            var ownerEntries = readEntries(buffer, ids, effects);
            var ownerIncompatible = readReferences(buffer, ids, rejected);
            int ownerConflictCount = buffer.readVarInt();
            var ownerConflicts = readIds(buffer, buffer.readableBytes());
            bindings.add(
                    new BindingView(
                            owner,
                            ownerMachine,
                            ownerValid,
                            active,
                            ownerEntries,
                            ownerIncompatible,
                            ownerConflictCount,
                            ownerConflicts));
        }
        var descriptions = UpgradeTextCodec.read(buffer);
        if (buffer.isReadable()) {
            throw new IllegalArgumentException("Trailing upgrade status bytes");
        }
        return new Status(
                container,
                position,
                revision,
                valid,
                entries,
                machine,
                incompatible,
                conflictCount,
                conflicts,
                bindingRevision,
                bindings,
                descriptions);
    }
}
