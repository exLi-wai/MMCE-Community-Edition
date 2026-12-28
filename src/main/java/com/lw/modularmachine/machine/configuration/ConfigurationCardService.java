package com.lw.modularmachine.machine.configuration;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.item.ConfigurationCardItem;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.registry.ConfigurationTypes;
import com.lw.modularmachine.registry.MachineDataComponents;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.core.BlockPos;
import net.minecraft.network.CompressionDecoder;
import net.minecraft.network.HandlerNames;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForgeConfig;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.network.filters.GenericPacketSplitter;

import io.netty.buffer.Unpooled;
import io.netty.buffer.UnpooledByteBufAllocator;

/**
 * Internal normal-interaction configuration transfer; never copies a block
 * entity's saved state.
 */
public final class ConfigurationCardService {

    // Keep the inventory probe small even if a new large type omits its sample.
    private static final int MAX_SAMPLE_BYTES = 1 << 16;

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
        if (!(target instanceof MMBaseBlockEntity host) || target.isRemoved() || target.getLevel() != level) {
            message(player, "unsupported");
            return;
        }
        var saved = player.getMainHandItem().get(MachineDataComponents.CONFIGURATION_CARD.get());
        if (player.isShiftKeyDown()) {
            host.copyConfiguration(player).ifLeft(data -> save(player, data))
                    .ifRight(reason -> player.displayClientMessage(reason, true));
        } else if (saved == null) {
            message(player, "empty");
        } else {
            player.displayClientMessage(host.pasteConfiguration(player, saved), true);
        }
    }

    private static void save(ServerPlayer player, ConfigurationSnapshot copied) {
        if (!canSync(player, copied)) {
            player.displayClientMessage(copied.syncFailure(), true);
            return;
        }
        player.getMainHandItem().set(MachineDataComponents.CONFIGURATION_CARD.get(), copied);
        syncCard(player);
        message(player, "saved", copied.typeName());
    }

    private static boolean canSync(ServerPlayer player, ConfigurationSnapshot copied) {
        try {
            return checkInventory(player, copied);
        } catch (RuntimeException invalid) {
            ModularMachine.LOGGER.warn("Could not preflight configuration card inventory sync", invalid);
            return false;
        }
    }

    private static boolean checkInventory(ServerPlayer player, ConfigurationSnapshot copied) {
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
        long handDelta = 0;
        long extraBytes = 0;
        // Only encode small samples. Preserve all other component patches and the carried stack.
        for (int index = 0; index < items.size(); index++) {
            var stack = items.get(index);
            var data = index == hand ? copied : stack.get(type);
            if (data == null) {
                continue;
            }
            var sample = data.syncSample();
            long sampleBytes = ConfigurationTypes.CARD.wireBytes(sample);
            long delta = ConfigurationTypes.CARD.wireBytes(data) - sampleBytes;
            if (sampleBytes > MAX_SAMPLE_BYTES || delta < 0 || delta > Integer.MAX_VALUE - extraBytes) {
                return false;
            }
            var replacement = stack.copy();
            replacement.set(type, sample);
            items.set(index, replacement);
            extraBytes += delta;
            if (index == hand) {
                handDelta = delta;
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
        if (inventoryBytes < 0 || inventoryBytes > Integer.MAX_VALUE || stackBytes < 0 || stackBytes > inventoryBytes) {
            return false;
        }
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

    public static void clear(ServerPlayer player, InteractionHand hand) {
        ServerThreadGuard.require(player.serverLevel(), "Configuration card clear");
        if (hand != InteractionHand.MAIN_HAND || !editable(player) || !(player.getMainHandItem().getItem() instanceof ConfigurationCardItem)) {
            return;
        }
        player.getMainHandItem().remove(MachineDataComponents.CONFIGURATION_CARD.get());
        syncCard(player);
        message(player, "cleared");
    }

    private static void syncCard(ServerPlayer player) {
        player.getInventory().setChanged();
        player.inventoryMenu.broadcastChanges();
    }

    private static void message(ServerPlayer player, String key, Object... arguments) {
        player.displayClientMessage(ConfigurationData.feedback(key, arguments), true);
    }
}
