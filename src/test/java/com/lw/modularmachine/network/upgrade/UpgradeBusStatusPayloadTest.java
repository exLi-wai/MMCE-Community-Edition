package com.lw.modularmachine.network.upgrade;

import com.lw.modularmachine.api.upgrade.UpgradeDescriptions;
import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeRatio.Display;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.machine.upgrade.UpgradeBusBinding;
import com.lw.modularmachine.machine.upgrade.UpgradeBusContext;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalog;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeRestrictions;
import com.lw.modularmachine.network.SnapshotPages;
import com.lw.modularmachine.network.upgrade.UpgradeBusPayloads.EntryView;

import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UpgradeBusStatusPayloadTest {

    @Test
    void invalidBusKeepsMachineAndOnlyPublishesReadableBindingEffects() {
        var bus = mock(UpgradeBusBlockEntity.class);
        var machine = ResourceLocation.parse("test:machine");
        var readable = new UpgradeBusBinding(BlockPos.ZERO.above(), machine);
        var unreadable = new UpgradeBusBinding(BlockPos.ZERO.below(), machine);
        var restrictions = new UpgradeRestrictions.Result(0, List.of());
        var description = mock(UpgradeBusContext.class);
        var entry = new UpgradeEntry(effect().id(), 2, 1, 1, 1, 1, 1, 1);
        var rejected = List.of(ResourceLocation.parse("test:other"));
        when(bus.getBlockPos()).thenReturn(BlockPos.ZERO);
        when(bus.schemaSupported()).thenReturn(false);
        when(bus.boundMachine()).thenReturn(Optional.of(machine));
        when(bus.bindings()).thenReturn(List.of(readable, unreadable));
        when(bus.upgradeRestrictionStatus()).thenReturn(restrictions);
        when(bus.upgradeRestrictionStatus(readable)).thenReturn(restrictions);
        when(bus.upgradeRestrictionStatus(unreadable)).thenReturn(restrictions);
        when(bus.description(readable)).thenReturn(description);
        when(bus.descriptionValid(readable)).thenReturn(true);
        when(bus.bindingActive(readable)).thenReturn(true);
        when(description.catalog()).thenReturn(UpgradeCatalog.compile(List.of(entry), 0));
        when(description.incompatible()).thenReturn(rejected);

        var status = UpgradeBusPayloads.capture(1, bus);
        assertFalse(status.valid());
        assertEquals(machine, status.machine());
        assertTrue(status.entries().isEmpty());
        assertTrue(status.incompatible().isEmpty());
        assertTrue(status.descriptions().isEmpty());
        var first = status.bindings().getFirst();
        assertTrue(first.valid());
        assertTrue(first.active());
        assertEquals(List.of(EntryView.of(entry)), first.entries());
        assertEquals(rejected, first.incompatible());
        var last = status.bindings().getLast();
        assertFalse(last.valid());
        assertFalse(last.active());
        assertTrue(last.entries().isEmpty());
        assertTrue(last.incompatible().isEmpty());
        verify(bus, never()).bindingActive(unreadable);
        verify(bus, never()).upgradeCatalogValid();
        verify(bus, never()).upgradeCatalog();
        verify(bus, never()).incompatibleUpgrades();
    }

    @Test
    void descriptionsAndConflictsReachEveryOwnerWithoutTruncation() {
        var policy = new UpgradeRestrictions(Set.of(), Optional.of(ResourceLocation.parse("test:group")), 1);
        var installed = IntStream.range(0, 80)
                .mapToObj(i -> new UpgradeRestrictions.Installed(ResourceLocation.parse("test:type_" + i), 2, policy)).toList();
        var result = UpgradeRestrictions.evaluate(installed);
        assertEquals(81, result.totalViolations());
        assertEquals(81, result.violations().size());
        assertEquals(80, result.violations().getLast().upgrades().size());
        assertEquals(80, result.upgradeIds().size());
        var owners = IntStream.range(1, 3)
                .mapToObj(
                        i -> new UpgradeBusPayloads.BindingView(
                                new BlockPos(i, 0, 0),
                                effect().id(),
                                true,
                                true,
                                List.of(),
                                List.of(),
                                result.totalViolations(),
                                result.upgradeIds()))
                .toList();
        var lines = UpgradeDescriptions.validate(Collections.nCopies(129, "提示".repeat(300)));
        var status = new UpgradeBusPayloads.Status(
                2,
                BlockPos.ZERO,
                1,
                true,
                List.of(),
                null,
                List.of(),
                result.totalViolations(),
                result.upgradeIds(),
                1,
                owners,
                lines);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            UpgradeBusPayloads.CODEC.encode(buffer, status);
            assertEquals(status, UpgradeBusPayloads.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void itemTooltipReassemblesAcrossUtf8BoundariesAndRejectsStalePages() {
        var lines = List.of("升级🚀".repeat(140000), "最后一条");
        var pages = new ArrayList<SnapshotPages.Part>();
        SnapshotPages.send(lines, UpgradeDescriptionPayloads.LINES, 2, RegistryAccess.EMPTY, pages::add);
        assertTrue(pages.size() > 2);
        var receiver = new SnapshotPages.Receiver<>(UpgradeDescriptionPayloads.LINES);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            for (int i = 0; i < pages.size(); i++) {
                buffer.clear();
                UpgradeDescriptionPayloads.PAGE.encode(buffer, new UpgradeDescriptionPayloads.Response(pages.get(i)));
                var response = UpgradeDescriptionPayloads.PAGE.decode(buffer);
                var result = receiver.accept(response.part(), RegistryAccess.EMPTY);
                if (i == pages.size() - 1) {
                    assertEquals(lines, result);
                } else {
                    assertNull(result);
                }
            }
            assertNull(receiver.accept(pages.getFirst(), RegistryAccess.EMPTY));
            buffer.clear();
            buffer.writeVarInt(1);
            buffer.writeVarInt(Integer.MAX_VALUE);
            assertThrows(IllegalArgumentException.class, () -> UpgradeDescriptionPayloads.LINES.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    private static EntryView effect() {
        return EntryView
                .of(new UpgradeEntry(ResourceLocation.fromNamespaceAndPath("test", "upgrade"), 2, 3, 2, 1, 2, 1, 1));
    }

    @Test
    void publishesOnlyTheEffectiveStackFractions() {
        var entry = new UpgradeEntry(effect().id(), 0, 11, 10, 9, 10, 1, 3).multipliedBy(6);
        var status = new UpgradeBusPayloads.Status(3, BlockPos.ZERO, 7, true, List.of(EntryView.of(entry)));
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            UpgradeBusPayloads.CODEC.encode(buffer, status);
            var decoded = UpgradeBusPayloads.CODEC.decode(buffer);
            assertEquals(status, decoded);
            var shown = decoded.entries().getFirst();
            assertEquals("1.77", shown.speed().toString());
            assertEquals("0.53", shown.energy().toString());
            assertEquals("0.01", shown.fluid().toString());
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }

    @Test
    void oversizedSlotDisplayRoundTripsWithoutBecomingAProductionFactor() {
        var effect = new UpgradeEntry(effect().id(), 0, 2, 1, 1, 2, 3, 1).multipliedBy(32);
        var status = new UpgradeBusPayloads.Status(3, BlockPos.ZERO, 7, true, List.of(EntryView.of(effect)));
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            UpgradeBusPayloads.CODEC.encode(buffer, status);
            var decoded = UpgradeBusPayloads.CODEC.decode(buffer);
            assertEquals(status, decoded);
            var shown = decoded.entries().getFirst();
            assertEquals("4294967296.00", shown.speed().toString());
            assertEquals("0.01", shown.energy().toString());
            assertEquals("1853020188851841.00", shown.fluid().toString());
            assertEquals(0, buffer.readableBytes());
            assertEquals("1.85E15", shown.fluid().compact());
        } finally {
            buffer.release();
        }
    }

    @Test
    void roundTripsManyEffectsPerSlotAcrossSharedOwners() {
        var machine = ResourceLocation.parse("test:machine");
        var entries = Collections.nCopies(1000, effect());
        var rejected = List.of(ResourceLocation.parse("test:other"));
        var owners = new ArrayList<UpgradeBusPayloads.BindingView>();
        for (int index = 0; index < 100; index++) {
            owners.add(
                    new UpgradeBusPayloads.BindingView(
                            new BlockPos(index, 0, 0),
                            machine,
                            true,
                            true,
                            index == 50 ? List.of(effect()) : entries,
                            index == 51 ? List.of() : rejected,
                            0,
                            List.of()));
        }
        var status = new UpgradeBusPayloads.Status(
                3,
                BlockPos.ZERO,
                1,
                true,
                entries,
                machine,
                rejected,
                0,
                List.of(),
                2,
                owners);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            UpgradeBusPayloads.CODEC.encode(buffer, status);
            assertTrue(buffer.readableBytes() < 32 * 1024);
            var decoded = UpgradeBusPayloads.CODEC.decode(buffer);
            assertEquals(status, decoded);
            assertSame(decoded.entries(), decoded.bindings().getLast().entries());
            assertSame(decoded.incompatible(), decoded.bindings().getLast().incompatible());
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }

    @Test
    void differentMachineEffectsRoundTrip() {
        var status = distinctMachineEffects();
        var pages = new ArrayList<UpgradeBusPages.Page>();
        UpgradeBusPages.send(status, 1, RegistryAccess.EMPTY, pages::add);
        assertTrue(pages.size() > 2);
        var receiver = new UpgradeBusPages.Receiver();
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            for (int index = 0; index < pages.size(); index++) {
                buffer.clear();
                UpgradeBusPages.CODEC.encode(buffer, pages.get(index));
                assertTrue(buffer.readableBytes() <= 1_048_576);
                var page = UpgradeBusPages.CODEC.decode(buffer);
                assertEquals(0, buffer.readableBytes());
                var result = receiver.accept(page, status.containerId(), status.position(), RegistryAccess.EMPTY);
                if (index == pages.size() - 1) {
                    assertEquals(status, result);
                } else {
                    assertNull(result);
                }
            }
        } finally {
            buffer.release();
        }
    }

    @Test
    void missingOrSupersededPagesCannotPublishPartialStatus() {
        var status = distinctMachineEffects();
        var first = new ArrayList<UpgradeBusPages.Page>();
        var next = new ArrayList<UpgradeBusPages.Page>();
        UpgradeBusPages.send(status, 1, RegistryAccess.EMPTY, first::add);
        UpgradeBusPages.send(status, 2, RegistryAccess.EMPTY, next::add);
        var receiver = new UpgradeBusPages.Receiver();
        assertNull(receiver.accept(first.getFirst(), 3, BlockPos.ZERO, RegistryAccess.EMPTY));
        assertNull(receiver.accept(first.getLast(), 3, BlockPos.ZERO, RegistryAccess.EMPTY));
        assertNull(receiver.accept(next.getFirst(), 4, BlockPos.ZERO, RegistryAccess.EMPTY));
        assertNull(receiver.accept(next.getFirst(), 3, BlockPos.ZERO.above(), RegistryAccess.EMPTY));
        assertNull(receiver.accept(next.getFirst(), 3, BlockPos.ZERO, RegistryAccess.EMPTY));
        assertNull(receiver.accept(first.get(1), 3, BlockPos.ZERO, RegistryAccess.EMPTY));
        for (int index = 1; index < next.size() - 1; index++) {
            assertNull(receiver.accept(next.get(index), 3, BlockPos.ZERO, RegistryAccess.EMPTY));
        }
        assertEquals(status, receiver.accept(next.getLast(), 3, BlockPos.ZERO, RegistryAccess.EMPTY));
        assertNull(receiver.accept(next.getLast(), 3, BlockPos.ZERO, RegistryAccess.EMPTY));
    }

    private static UpgradeBusPayloads.Status distinctMachineEffects() {
        var owners = new ArrayList<UpgradeBusPayloads.BindingView>();
        var base = effect();
        for (int machine = 0; machine < 100; machine++) {
            var entries = new ArrayList<EntryView>();
            for (int row = 0; row < 1000; row++) {
                entries.add(
                        new EntryView(
                                ResourceLocation.parse("test:upgrade_" + row),
                                machine * 1000 + row,
                                base.speed(),
                                base.energy(),
                                base.fluid()));
            }
            owners.add(
                    new UpgradeBusPayloads.BindingView(
                            new BlockPos(machine, 0, 0),
                            ResourceLocation.parse("test:machine_" + machine),
                            true,
                            true,
                            entries,
                            List.of(ResourceLocation.parse("test:rejected_" + machine)),
                            0,
                            List.of()));
        }
        return new UpgradeBusPayloads.Status(
                3,
                BlockPos.ZERO,
                7,
                true,
                owners.getFirst().entries(),
                owners.getFirst().machine(),
                List.of(),
                0,
                List.of(),
                8,
                owners,
                List.of("test.description"));
    }

    @Test
    void snapshotOwnsImmutableEntryAndPositionViews() {
        var position = new BlockPos.MutableBlockPos(1, 2, 3);
        var entries = new ArrayList<>(List.of(effect()));
        var status = new UpgradeBusPayloads.Status(7, position, Long.MAX_VALUE, true, entries);
        position.set(4, 5, 6);
        entries.clear();

        assertEquals(new BlockPos(1, 2, 3), status.position());
        assertEquals(1, status.entries().size());
        assertEquals(Long.MAX_VALUE, status.revision());
        assertThrows(UnsupportedOperationException.class, () -> status.entries().clear());
    }

    @Test
    void ownsMachineDiagnosticsSeparatelyFromPhysicalSlots() {
        var machine = ResourceLocation.fromNamespaceAndPath("pack", "machine");
        var rejected = new ArrayList<>(List.of(effect().id()));
        var status = new UpgradeBusPayloads.Status(1, BlockPos.ZERO, 2, true, List.of(), machine, rejected);
        rejected.clear();
        assertEquals(machine, status.machine());
        assertEquals(List.of(effect().id()), status.incompatible());
        assertThrows(UnsupportedOperationException.class, () -> status.incompatible().clear());
        var expanded = new UpgradeBusPayloads.Status(
                1,
                BlockPos.ZERO,
                2,
                true,
                List.of(effect()),
                machine,
                Collections.nCopies(257, effect().id()));
        assertEquals(257, expanded.incompatible().size());
        assertThrows(
                IllegalArgumentException.class,
                () -> new UpgradeBusPayloads.Status(1, BlockPos.ZERO, 2, false, List.of(), machine, List.of(effect().id())));
    }

    @Test
    void acceptsExpandedBindingsAndRejectsInconsistentSnapshots() {
        assertEquals(
                257,
                new UpgradeBusPayloads.Status(1, BlockPos.ZERO, 0, true, Collections.nCopies(257, effect())).entries().size());
        assertThrows(
                IllegalArgumentException.class,
                () -> new UpgradeBusPayloads.Status(1, BlockPos.ZERO, 0, false, List.of(effect())));
        assertThrows(
                IllegalArgumentException.class,
                () -> new UpgradeBusPayloads.Status(-1, BlockPos.ZERO, 0, true, List.of()));
        assertThrows(
                IllegalArgumentException.class,
                () -> new UpgradeBusPayloads.Status(1, BlockPos.ZERO, -1, true, List.of()));
    }

    @Test
    void displayWireRejectsInvalidTagsAndOutOfRangeValues() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            for (var value : List.of(
                    new Display(21474836, 49, 0),
                    new Display(Long.MAX_VALUE, 0, 0),
                    new Display(1, 7, 301),
                    new Display(3, 5, 646456992))) {
                UpgradeRatioCodec.write(buffer, value);
                assertEquals(value, UpgradeRatioCodec.read(buffer));
            }
            for (byte[] bytes : List.of(
                    new byte[] { 2 },
                    new byte[] { 0, 0, 0 },
                    new byte[] { 0, 1, 100 },
                    new byte[] { 1, 0, 2, 0 },
                    new byte[] { 1, 18, 8, 99 },
                    new byte[] { 1, 20, 10, 0 })) {
                buffer.clear();
                buffer.writeBytes(bytes);
                assertThrows(IllegalArgumentException.class, () -> UpgradeRatioCodec.read(buffer));
            }
            buffer.clear();
            buffer.writeByte(0).writeByte(1);
            assertThrows(IndexOutOfBoundsException.class, () -> UpgradeRatioCodec.read(buffer));
            buffer.clear();
            buffer.writeByte(0);
            buffer.writeVarLong(Long.MAX_VALUE);
            buffer.writeByte(1);
            assertThrows(IllegalArgumentException.class, () -> UpgradeRatioCodec.read(buffer));
            buffer.clear();
            buffer.writeZero(1_048_577);
            assertThrows(IllegalArgumentException.class, () -> UpgradeBusPages.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void roundTripsScientificSlotAndWideOrdinaryValueWithoutSourcePowers() {
        var large = new UpgradeEntry(effect().id(), 0, 1, 1, 2, 1, 1, 2).multipliedBy(1000);
        var status = new UpgradeBusPayloads.Status(
                3,
                BlockPos.ZERO,
                7,
                true,
                List.of(
                        EntryView.of(large),
                        new EntryView(
                                effect().id(),
                                0,
                                new Display(1, 0, 0),
                                new Display(21474836, 49, 0),
                                new Display(21474836, 49, 0))));
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            UpgradeBusPayloads.CODEC.encode(buffer, status);
            var decoded = UpgradeBusPayloads.CODEC.decode(buffer);
            assertEquals(status, decoded);
            assertEquals("1.07E301", decoded.entries().getFirst().energy().toString());
            assertEquals("21474836.49", decoded.entries().getLast().energy().toString());
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }
}
