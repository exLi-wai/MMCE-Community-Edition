package com.lw.modularmachine.network;

import com.lw.modularmachine.network.appearance.MachineColorPayloads;
import com.lw.modularmachine.network.appearance.MachineVisibilityPayloads;
import com.lw.modularmachine.network.assembly.ProjectionLengthPayloads;
import com.lw.modularmachine.network.assembly.ProjectionPayloads;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads;
import com.lw.modularmachine.network.gui.MenuModulePayloads;
import com.lw.modularmachine.network.hatch.GroupInputPayloads;
import com.lw.modularmachine.network.hatch.NetworkHatchPayloads;
import com.lw.modularmachine.network.hatch.PatternProviderPayloads;
import com.lw.modularmachine.network.machine.ControllerGuiDataPayloads;
import com.lw.modularmachine.network.machine.CreativeFactoryDestroy;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.network.machine.ParallelControllerPayloads;
import com.lw.modularmachine.network.selection.RangedSelectionExportPayloads;
import com.lw.modularmachine.network.upgrade.UpgradeBusPayloads;
import com.lw.modularmachine.network.upgrade.UpgradeDescriptionPayloads;

import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class MachineNetworkTest {

    private static final MachineNetwork.Message<Probe> MESSAGE = MachineNetwork.message(Probe.class,
            ResourceLocation.fromNamespaceAndPath("mmcece", "machine_network_test"));

    @AfterEach
    void clearReceiver() {
        MachineNetwork.unbindClient(MESSAGE);
    }

    @Test
    void activeManifestHasUniqueIdsAndExpectedOptionalChannels() {
        var entries = MachinePayloadRegistration.entries();
        assertEquals(37, entries.size(), "Unexpected number of active payload registrations");
        var ids = new HashSet<ResourceLocation>();
        for (var entry : entries) {
            assertTrue(ids.add(entry.id()), "Duplicate payload ID: " + entry.id());
            assertEquals(1, entry.protocolVersion(), "Unexpected endpoint protocol version for " + entry.id());
        }
        for (var message : new MachineNetwork.Message<?>[] { MenuModulePayloads.OPEN, MenuModulePayloads.STATE,
                MenuModulePayloads.ACTION, MenuModulePayloads.RESULT, MenuModulePayloads.RESYNC }) {
            var entry = entries.stream().filter(candidate -> candidate.id().equals(message.id())).findFirst().orElse(null);
            assertNotNull(entry, "Missing menu module payload " + message.id());
            assertTrue(entry.optional(), "Menu module payload is required: " + message.id());
            assertEquals(1, entry.protocolVersion());
        }
        assertTrue(entries.stream().anyMatch(entry -> entry.id().equals(UpgradeDescriptionPayloads.REQUEST.id())));
        assertTrue(entries.stream().anyMatch(entry -> entry.id().equals(UpgradeDescriptionPayloads.RESPONSE.id())));
        assertFalse(entries.stream().anyMatch(entry -> entry.id().getPath().equals("ranged_selection_action") || entry.id().getPath().equals("ranged_selection_state") || entry.id().getPath().equals("ranged_selection_preview")));
        assertEntry(entries, "controller_status", MachineNetwork.Direction.CLIENTBOUND);
        assertEntry(entries, "factory_status", MachineNetwork.Direction.CLIENTBOUND);
        assertEntry(entries, "upgrade_bus_status", MachineNetwork.Direction.CLIENTBOUND);
        assertEntry(entries, "network_port_action", MachineNetwork.Direction.SERVERBOUND);
        assertEntry(entries, "upgrade_tooltip_request", MachineNetwork.Direction.SERVERBOUND);
        assertEntry(entries, "upgrade_tooltip_response", MachineNetwork.Direction.CLIENTBOUND);
        assertEntry(entries, "projection_length", MachineNetwork.Direction.SERVERBOUND);
    }

    @Test
    void activePayloadFamiliesDoNotDeclareDistributedRegistrations() {
        Class<?>[] payloadFamilies = {
                MachineColorPayloads.class,
                MachineVisibilityPayloads.class,
                ProjectionLengthPayloads.class,
                ProjectionPayloads.class,
                MachineJeiPayloads.class,
                MenuModulePayloads.class,
                GroupInputPayloads.class,
                NetworkHatchPayloads.class,
                PatternProviderPayloads.class,
                ControllerGuiDataPayloads.class,
                CreativeFactoryDestroy.class,
                MachinePayloads.class,
                ParallelControllerPayloads.class,
                RangedSelectionExportPayloads.class,
                UpgradeBusPayloads.class,
                UpgradeDescriptionPayloads.class
        };

        for (var payloadFamily : payloadFamilies) {
            for (var method : payloadFamily.getDeclaredMethods()) {
                assertFalse(method.getName().equals("register") && Arrays.equals(method.getParameterTypes(), new Class<?>[] { MachineNetwork.Registrar.class }),
                        "Distributed payload registration remains in " + payloadFamily.getName());
            }
        }
    }

    @Test
    void clientBindingsCanBeReplacedDispatchedAndRemoved() {
        var calls = new AtomicInteger();
        var payload = new Probe();
        MachineNetwork.dispatchClient(MESSAGE, payload);
        MachineNetwork.bindClient(MESSAGE, ignored -> calls.addAndGet(1));
        MachineNetwork.bindClient(MESSAGE, ignored -> calls.addAndGet(10));
        MachineNetwork.dispatchClient(MESSAGE, payload);
        assertEquals(10, calls.get());
        MachineNetwork.unbindClient(MESSAGE);
        MachineNetwork.dispatchClient(MESSAGE, payload);
        assertEquals(10, calls.get());
    }

    @Test
    void clientBindingRejectsNull() {
        assertThrows(NullPointerException.class, () -> MachineNetwork.bindClient(MESSAGE, null));
        assertThrows(NullPointerException.class, () -> MachineNetwork.bindClient(null, ignored -> {}));
    }

    @Test
    void incompatibleOptionalEndpointSkipsRequiredPeerMessage() throws ReflectiveOperationException {
        var message = MachineNetwork.message(Probe.class,
                ResourceLocation.fromNamespaceAndPath("mmcece", "machine_network_optional_version_test"));
        StreamCodec<RegistryFriendlyByteBuf, Probe> codec = StreamCodec.of(
                (buffer, payload) -> {},
                buffer -> {
                    throw new DecoderException("Incompatible message body must be skipped");
                });
        new MachineNetwork.Registrar(null).add(MachineNetwork.endpoint(
                2, MachineNetwork.Direction.CLIENTBOUND, true, message, codec, (payload, context) -> {}));

        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            buffer.writeResourceLocation(message.id());
            buffer.writeUtf("1", 32);
            buffer.writeBoolean(false);
            buffer.writeInt(1);
            buffer.writeByte(7);

            var codecField = MachineNetwork.class.getDeclaredField("ENVELOPE_CODEC");
            codecField.setAccessible(true);
            @SuppressWarnings("unchecked")
            StreamCodec<RegistryFriendlyByteBuf, CustomPacketPayload> envelopeCodec = (StreamCodec<RegistryFriendlyByteBuf, CustomPacketPayload>) codecField.get(null);
            var envelope = envelopeCodec.decode(buffer);

            Method dispatch = MachineNetwork.class.getDeclaredMethod(
                    "dispatch", envelope.getClass(), MachineNetwork.Direction.class, IPayloadContext.class);
            dispatch.setAccessible(true);
            assertDoesNotThrow(() -> dispatch.invoke(null, envelope, MachineNetwork.Direction.CLIENTBOUND, null));
        } finally {
            buffer.release();
        }
    }

    private static void assertEntry(List<MachineNetwork.Entry> entries, String path,
                                    MachineNetwork.Direction direction) {
        var entry = entries.stream().filter(candidate -> candidate.id().getPath().equals(path)).findFirst().orElseThrow();
        assertEquals(direction, entry.direction());
        assertEquals(1, entry.protocolVersion());
        assertFalse(entry.optional());
    }

    private record Probe() {}
}
