package com.lw.modularmachine.network;

import com.lw.modularmachine.machine.network.NetworkHatchRecipePlan.Target;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.menu.controller.ParallelControllerMenu;
import com.lw.modularmachine.menu.hatch.GroupInputMenu;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;
import com.lw.modularmachine.menu.module.MenuModule;
import com.lw.modularmachine.menu.module.MenuModuleSession;
import com.lw.modularmachine.menu.module.MenuModuleSync;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.network.NetworkHatchMenu;
import com.lw.modularmachine.menu.network.PatternProviderMenu;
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

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.lw.modularmachine.network.MachineNetwork.Direction.CLIENTBOUND;
import static com.lw.modularmachine.network.MachineNetwork.Direction.SERVERBOUND;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.*;

final class MachineNetworkTest {

    private static final MachineNetwork.Message<Probe> MESSAGE = MachineNetwork.message(Probe.class,
            ResourceLocation.fromNamespaceAndPath("mmcece", "machine_network_test"));

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        MachinePayloadRegistration.entries();
    }

    @AfterEach
    void clearReceiver() {
        MachineNetwork.unbindClient(MESSAGE);
    }

    @Test
    void menuProbesTransportOnceAndDoesNotAssumeClientAcknowledgement() {
        var player = mock(ServerPlayer.class);
        var missing = new MenuModuleSync();
        missing.broadcast(player, 1, ignored -> fail("Unexpected module session creation"));
        try (var network = mockStatic(MachineNetwork.class)) {
            network.when(() -> MachineNetwork.hasTransport(player)).thenReturn(true);
            missing.broadcast(player, 2, ignored -> fail("Unexpected module session creation"));
            var connected = new MenuModuleSync();
            var group = new AtomicReference<>(new MenuModule.Snapshot<>(1, new HatchMenuModules.Group(7)));
            var module = HatchMenuModules.GROUP.bind("input_group", 0, group::get,
                    () -> false, (revision, action) -> false);
            var session = new MenuModuleSession(1, 1, List.of(module), SlotPlan.itemHatch(1, 1, true));
            var sent = new ArrayList<MenuModulePayloads.Message>();
            network.when(() -> MachineNetwork.sendToPlayer(eq(player), eq(MenuModulePayloads.OPEN), any(MenuModulePayloads.MenuOpenData.class))).thenAnswer(call -> {
                sent.add(call.getArgument(2));
                return null;
            });
            network.when(() -> MachineNetwork.sendToPlayer(eq(player), eq(MenuModulePayloads.STATE), any(MenuModulePayloads.ModuleStateUpdate.class))).thenAnswer(call -> {
                sent.add(call.getArgument(2));
                return null;
            });
            connected.broadcast(player, 2, ignored -> session);
            assertEquals(2, sent.size());
            assertEquals(session.open(), sent.getFirst());
            assertGroupUpdate(session, sent.get(1), group.get());
            group.set(new MenuModule.Snapshot<>(2, new HatchMenuModules.Group(8)));
            connected.broadcast(player, 3, ignored -> fail("Unexpected module session creation"));
            assertEquals(3, sent.size());
            assertGroupUpdate(session, sent.getLast(), group.get());
            network.verify(() -> MachineNetwork.hasTransport(player), times(1));
            network.verify(() -> MachineNetwork.sendToPlayer(player, MenuModulePayloads.OPEN, session.open()), times(1));
            assertEquals(session, connected.session());
            connected.close();
            group.set(new MenuModule.Snapshot<>(3, new HatchMenuModules.Group(9)));
            connected.broadcast(player, 4, ignored -> fail("Unexpected module session creation"));
            assertEquals(3, sent.size());
            assertNull(connected.session());
        }
    }

    private static void assertGroupUpdate(MenuModuleSession session, MenuModulePayloads.Message message, MenuModule.Snapshot<HatchMenuModules.Group> expected) {
        var update = assertInstanceOf(MenuModulePayloads.ModuleStateUpdate.class, message);
        assertTrue(session.open().matches(update));
        assertEquals(0, update.moduleIndex());
        assertEquals(expected.revision(), update.revision());
        assertTrue(update.fullSnapshot());
        assertEquals(expected.value(), HatchMenuModules.GROUP.decodeState(update.payload()));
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
    void menuActionsKeepTheirProtocolAndRegistrationOrder() {
        var entries = MachinePayloadRegistration.entries().subList(22, 33);
        assertEquals(List.of("parallel_status", "parallel_action", "input_group_status", "input_group_action",
                "network_port_status", "network_port_action", "network_port_ghost_action", "network_port_recipe_action",
                "network_port_recipe_result", "pattern_provider_status", "pattern_provider_action"),
                entries.stream().map(entry -> entry.id().getPath()).toList());
        for (var entry : entries) {
            assertFalse(entry.optional());
            assertEquals(1, entry.protocolVersion());
        }
        assertEquals(List.of(CLIENTBOUND, SERVERBOUND, CLIENTBOUND, SERVERBOUND, CLIENTBOUND, SERVERBOUND, SERVERBOUND, SERVERBOUND, CLIENTBOUND, CLIENTBOUND, SERVERBOUND), entries.stream().map(MachineNetwork.Entry::direction).toList());
    }

    @Test
    void eachMenuActionQueuesOnceAndUsesTheMenuAtExecutionTime() throws ReflectiveOperationException {
        var session = UUID.randomUUID();
        verifyMenuAction(ParallelControllerPayloads.ACTION,
                new ParallelControllerPayloads.Action(2, BlockPos.ZERO, session, 0, 4, 3),
                ParallelControllerMenu.class, ParallelControllerMenu::apply);
        verifyMenuAction(GroupInputPayloads.ACTION,
                new GroupInputPayloads.Action(2, BlockPos.ZERO, session, 0, 1),
                GroupInputMenu.class, GroupInputMenu::apply);
        verifyMenuAction(NetworkHatchPayloads.ACTION,
                new NetworkHatchPayloads.Action(2, BlockPos.ZERO, session, 0, NetworkHatchPayloads.Operation.CLEAR, 0, 0),
                NetworkHatchMenu.class, NetworkHatchMenu::apply);
        verifyMenuAction(NetworkHatchPayloads.GHOST_ACTION,
                new NetworkHatchPayloads.GhostAction(2, BlockPos.ZERO, session, 0, 0, new NetworkHatchResource.Item(new ItemStack(Items.DIRT))),
                NetworkHatchMenu.class, NetworkHatchMenu::apply);
        verifyMenuAction(PatternProviderPayloads.ACTION,
                new PatternProviderPayloads.Action(2, BlockPos.ZERO, session, 0, 0, 1, PatternProviderPayloads.Operation.SELECT_SLOT, 0),
                PatternProviderMenu.class, PatternProviderMenu::apply);
    }

    @FunctionalInterface
    private interface Apply<M, P> {

        void invoke(M menu, ServerPlayer player, P payload);
    }

    private static <M extends AbstractContainerMenu, P> void verifyMenuAction(MachineNetwork.Message<P> message,
                                                                              P payload, Class<M> type, Apply<M, P> apply) throws ReflectiveOperationException {
        var player = mock(ServerPlayer.class);
        var menu = mock(type);
        var other = mock(AbstractContainerMenu.class);
        player.containerMenu = menu;
        var queued = enqueue(message, payload, player);
        player.containerMenu = other;
        queued.run();
        var client = mock(Player.class);
        client.containerMenu = menu;
        enqueue(message, payload, client).run();
        verifyNoInteractions(menu, other);
        player.containerMenu = menu;
        var current = enqueue(message, payload, player);
        verifyNoInteractions(menu);
        current.run();
        apply.invoke(verify(menu), player, payload);
        verifyNoMoreInteractions(menu);
    }

    private static <P> Runnable enqueue(MachineNetwork.Message<P> message, P payload, Player player)
                                                                                                     throws ReflectiveOperationException {
        var envelope = MachineNetwork.class.getDeclaredMethod("envelope", MachineNetwork.Message.class, Object.class);
        envelope.setAccessible(true);
        var packet = envelope.invoke(null, message, payload);
        var dispatch = MachineNetwork.class.getDeclaredMethod("dispatch", packet.getClass(), MachineNetwork.Direction.class, IPayloadContext.class);
        dispatch.setAccessible(true);
        var context = mock(IPayloadContext.class);
        when(context.player()).thenReturn(player);
        dispatch.invoke(null, packet, MachineNetwork.Direction.SERVERBOUND, context);
        var work = ArgumentCaptor.forClass(Runnable.class);
        verify(context).enqueueWork(work.capture());
        verify(context, never()).player();
        return () -> {
            work.getValue().run();
            verify(context).enqueueWork(any(Runnable.class));
        };
    }

    @Test
    void switchedMenuStillGetsOneNegativeTransferReceiptOnlyForNonzeroIds() throws ReflectiveOperationException {
        var player = mock(ServerPlayer.class);
        var menu = mock(NetworkHatchMenu.class);
        var session = UUID.randomUUID();
        var targets = List.of(new Target(new NetworkHatchResource.Item(new ItemStack(Items.DIRT)), 1));
        for (int id : List.of(7, 0)) {
            player.containerMenu = menu;
            var payload = new NetworkHatchPayloads.RecipeAction(2, BlockPos.ZERO, session, 0, ResourceLocation.parse("test:recipe"), id, targets);
            var queued = enqueue(NetworkHatchPayloads.RECIPE_ACTION, payload, player);
            player.containerMenu = mock(GroupInputMenu.class);
            try (var network = mockStatic(MachineNetwork.class)) {
                queued.run();
                if (id != 0) {
                    network.verify(() -> MachineNetwork.sendToPlayer(player, NetworkHatchPayloads.RECIPE_RESULT,
                            new NetworkHatchPayloads.RecipeResult(session, id, false)));
                }
                network.verifyNoMoreInteractions();
            }
        }
        verifyNoInteractions(menu);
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
