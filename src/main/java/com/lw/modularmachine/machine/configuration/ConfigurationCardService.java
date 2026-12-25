package com.lw.modularmachine.machine.configuration;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.blockentity.ae2.PatternMirrorBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.ParallelControllerBlockEntity;
import com.lw.modularmachine.item.ConfigurationCardItem;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.machine.configuration.ConfigurationCardData.Kind;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.network.pattern.PatternProviderReference;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.registry.MachineDataComponents;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.network.CompressionDecoder;
import net.minecraft.network.HandlerNames;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForgeConfig;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.network.filters.GenericPacketSplitter;

import io.netty.buffer.Unpooled;
import io.netty.buffer.UnpooledByteBufAllocator;

import java.util.List;

/**
 * Internal normal-interaction configuration transfer; never copies a block
 * entity's saved state.
 */
@EventBusSubscriber(modid = ModularMachine.MODID)
public final class ConfigurationCardService {

    private ConfigurationCardService() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void rightClick(PlayerInteractEvent.RightClickBlock event) {
        if (event.isCanceled() || !(event.getItemStack().getItem() instanceof ConfigurationCardItem)) {
            return;
        }
        if (event.getUseBlock().isFalse() || event.getUseItem().isFalse()) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
            return;
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.sidedSuccess(event.getLevel().isClientSide));
        if (event.getEntity() instanceof ServerPlayer player) {
            interact(player, event.getHand(), event.getPos());
        }
    }

    private static boolean editable(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && player.mayBuild() && !UpgradeLifecyclePublisher.isDispatchingAny() && !RecipeLifecyclePublisher.isDispatching();
    }

    private static void interact(ServerPlayer player, InteractionHand hand, BlockPos position) {
        var level = player.serverLevel();
        ServerThreadGuard.require(level, "Configuration card interaction");
        if (hand != InteractionHand.MAIN_HAND) {
            message(player, "main_hand");
            return;
        }
        if (!(player.getMainHandItem().getItem() instanceof ConfigurationCardItem) || !editable(player) || !level.hasChunkAt(position) || !level.mayInteract(player, position) || !player.canInteractWithBlock(position, 0)) {
            message(player, "unavailable");
            return;
        }
        var target = level.getBlockEntity(position);
        if (target == null || target.isRemoved() || target.getLevel() != level) {
            message(player, "unsupported");
            return;
        }
        var saved = player.getMainHandItem().get(MachineDataComponents.CONFIGURATION_CARD.get());
        if (player.isShiftKeyDown()) {
            copy(player, target);
        } else if (saved == null) {
            message(player, "empty");
        } else {
            paste(player, target, saved);
        }
    }

    private static void copy(ServerPlayer player, BlockEntity target) {
        ConfigurationCardData copied;
        if (target instanceof FactoryControllerBlockEntity factory) {
            var preset = factory.threadConfiguration().copyPreset();
            if (preset.isEmpty() || factory.machineId().toString().length() > ConfigurationCardData.MAX_MACHINE_ID) {
                message(player, "unavailable");
                return;
            }
            copied = ConfigurationCardData.factory(factory.machineId(), preset.get());
            if (!canSyncFactoryCard(player, copied)) {
                message(player, "factory_too_large");
                return;
            }
        } else if (target instanceof PatternProviderBlockEntity provider && provider.canMutate()) {
            copied = ConfigurationCardData.pattern(
                    new PatternProviderReference(
                            player.serverLevel().dimension().location(),
                            provider.getBlockPos(),
                            provider.providerId()));
        } else if (target instanceof ParallelControllerBlockEntity parallel && parallel.schemaSupported()) {
            copied = ConfigurationCardData.number(Kind.PARALLEL, parallel.parallelism());
        } else if (target instanceof ResourceHatchHost hatch && hatch.resources().schemaSupported() && (hatch.resources().configuration().canConfigureAutoIo() || hatch.resources().configuration().canGroupInput())) {
            var settings = hatch.resources().configuration();
            Kind kind = settings.canGroupInput() ? groupKind(hatch) : Kind.HATCH_FACES;
            int group = settings.canGroupInput() ? settings.inputGroup() : 0;
            copied = settings.canConfigureAutoIo() ? ConfigurationCardData
                    .hatch(kind, group, settings.autoIoMask()) : ConfigurationCardData.number(kind, group);
        } else {
            message(player, "unsupported");
            return;
        }
        player.getMainHandItem().set(MachineDataComponents.CONFIGURATION_CARD.get(), copied);
        syncCard(player);
        message(player, "saved", typeName(copied.kind()));
    }

    private static boolean canSyncFactoryCard(ServerPlayer player, ConfigurationCardData copied) {
        var channel = player.connection.getConnection().channel();
        // Fake players have no channel. Only assume direct delivery in that case.
        var pipeline = channel == null ? null : channel.pipeline();
        boolean compressed = pipeline != null && pipeline.get(HandlerNames.COMPRESS) != null;
        boolean canSplit = pipeline != null && pipeline.get(GenericPacketSplitter.CHANNEL_HANDLER_NAME) != null;
        int splitLimitMb = canSplit ? NeoForgeConfig.COMMON.splitPacketMaxSizeLimitMb.getAsInt() : 0;

        var menu = player.inventoryMenu;
        var items = menu.getItems();
        items.add(menu.getCarried());
        int hand = InventoryMenu.USE_ROW_SLOT_START + player.getInventory().selected;
        var type = MachineDataComponents.CONFIGURATION_CARD.get();
        var empty = ConfigurationCardData
                .factory(copied.compatibilityMachine().orElseThrow(), new FactoryThreadPreset(List.of()));
        long emptyBytes = empty.factoryWireBytes();
        long handDelta = 0;
        long extraBytes = 0;
        // Encode the real component patches, substituting a small value for each
        // factory preset. Its stream has no enclosing component length prefix.
        for (int index = 0; index < items.size(); index++) {
            var stack = items.get(index);
            var data = index == hand ? copied : stack.get(type);
            if (data != null && data.kind() == Kind.FACTORY) {
                var sample = stack.copy();
                sample.set(type, empty);
                items.set(index, sample);
                long delta = data.factoryWireBytes() - emptyBytes;
                extraBytes += delta;
                if (index == hand) {
                    handDelta = delta;
                }
            }
        }
        var carried = items.removeLast();
        var packet = new ClientboundContainerSetContentPacket(menu.containerId, 0, items, carried);
        var buffer = new RegistryFriendlyByteBuf(
                Unpooled.buffer(),
                player.registryAccess(),
                player.connection.getConnectionType());
        try {
            ClientboundContainerSetContentPacket.STREAM_CODEC.encode(buffer, packet);
            long inventoryBytes = extraBytes + buffer.readableBytes();
            buffer.clear();
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buffer, items.get(hand));
            return fitsInventory(inventoryBytes, handDelta + buffer.readableBytes(), compressed, splitLimitMb);
        } finally {
            buffer.release();
        }
    }

    static boolean fitsInventory(long inventoryBytes, long stackBytes, boolean compressed, int splitLimitMb) {
        // The sample has a one-byte state ID and excludes the protocol's packet ID.
        int maxStateBytes = VarInt.getByteSize(Short.MAX_VALUE);
        int maxIdBytes = VarInt.getByteSize(Integer.MAX_VALUE);
        long bytes = inventoryBytes + maxStateBytes - 1 + maxIdBytes;
        int directLimit = compressed ? CompressionDecoder.MAXIMUM_UNCOMPRESSED_LENGTH : CompressionDecoder.MAXIMUM_COMPRESSED_LENGTH;
        // At exactly 2 MiB the splitter passes the frame through, but its length
        // needs four VarInt bytes. Check the smaller slot packets independently:
        // creative writes add a short, slot updates also add container and state IDs.
        if (!compressed && bytes >= directLimit) {
            long minCreativeBytes = stackBytes + Short.BYTES + 1;
            long maxSlotBytes = stackBytes + Short.BYTES + 1 + maxStateBytes + maxIdBytes;
            if (inventoryBytes + 1 <= directLimit || minCreativeBytes <= directLimit && maxSlotBytes >= directLimit) {
                return false;
            }
        }
        if (bytes <= directLimit) {
            return true;
        }
        long reassemblyLimit = (long) splitLimitMb << 20;
        if (bytes > reassemblyLimit || bytes > Integer.MAX_VALUE) {
            return false;
        }
        // NeoForge 21.1.264 slices the last part from the backing array, which
        // can include unused Netty capacity beyond the packet's writer index.
        int part = GenericPacketSplitter.determineMaxPayloadSize(directLimit);
        long partsBytes = Math.ceilDiv(bytes, part) * part;
        int capacity = UnpooledByteBufAllocator.DEFAULT.calculateNewCapacity((int) bytes, Integer.MAX_VALUE);
        return Math.min(partsBytes, capacity) <= reassemblyLimit;
    }

    private static void paste(ServerPlayer player, BlockEntity target, ConfigurationCardData saved) {
        boolean applied;
        if (saved.kind() == Kind.FACTORY && target instanceof FactoryControllerBlockEntity factory) {
            var result = factory.threadConfiguration().pastePreset(
                    saved.compatibilityMachine().orElseThrow(),
                    factory.threadConfiguration().revision(),
                    saved.factoryPreset());
            if (result == FactoryThreadConfiguration.ConfigurationResult.BUSY) {
                message(player, "busy");
                return;
            }
            if (!result.accepted()) {
                player.displayClientMessage(
                        Component
                                .translatable("commands.mmcece.factory.result." + result.name().toLowerCase(java.util.Locale.ROOT)),
                        true);
                return;
            }
            applied = true;
        } else if (saved.kind() == Kind.PATTERN_PROVIDER && target instanceof PatternMirrorBlockEntity mirror) {
            var reference = saved.patternTarget().orElseThrow();
            if (!reference.dimension().equals(player.serverLevel().dimension().location())) {
                message(player, "cross_dimension");
                return;
            }
            applied = mirror.bind(player, mirror.bindingRevision(), reference);
        } else if (saved.kind() == Kind.PARALLEL && target instanceof ParallelControllerBlockEntity parallel) {
            if (saved.number() > parallel.maximum()) {
                message(player, "out_of_range");
                return;
            }
            applied = parallel.update(player, parallel.revision(), saved.number());
        } else if (target instanceof ResourceHatchHost hatch) {
            pasteHatch(player, hatch, saved);
            return;
        } else {
            message(player, "incompatible");
            return;
        }
        message(player, applied ? "applied" : "incompatible", typeName(saved.kind()));
    }

    private static Kind groupKind(ResourceHatchHost hatch) {
        return hatch.resources().kind().resource() == ResourceType.ITEM ? Kind.ITEM_GROUP : Kind.FLUID_GROUP;
    }

    private static void pasteHatch(ServerPlayer player, ResourceHatchHost hatch, ConfigurationCardData saved) {
        var settings = hatch.resources().configuration();
        Integer faces = settings.canConfigureAutoIo() && saved.autoIoFaces() >= 0 ? saved.autoIoFaces() : null;
        Integer group = settings.canGroupInput() && saved.kind() == groupKind(hatch) ? saved.number() : null;
        if (!settings.configure(faces, group, settings.groupRevision())) {
            message(player, "incompatible");
        } else if (faces == null) {
            message(player, "applied", typeName(saved.kind()));
        } else {
            message(player, group == null ? "applied_faces" : "applied_group_faces");
        }
    }

    public static void clear(ServerPlayer player, InteractionHand hand) {
        ServerThreadGuard.require(player.serverLevel(), "Configuration card clear");
        if (hand != InteractionHand.MAIN_HAND || !editable(player) || !(player.getMainHandItem().getItem() instanceof ConfigurationCardItem)) {
            return;
        }
        player.getMainHandItem().remove(MachineDataComponents.CONFIGURATION_CARD.get());
        syncCard(player);
        message(player, "cleared");
    }

    public static Component typeName(Kind kind) {
        return Component.translatable("tooltip.mmcece.configuration_card.type." + kind.getSerializedName());
    }

    private static void syncCard(ServerPlayer player) {
        player.getInventory().setChanged();
        player.inventoryMenu.broadcastChanges();
    }

    private static void message(ServerPlayer player, String key, Object... arguments) {
        player.displayClientMessage(Component.translatable("message.mmcece.configuration_card." + key, arguments), true);
    }
}
