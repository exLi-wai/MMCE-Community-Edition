package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.registry.MachineDataComponents;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.Optional;
import java.util.UUID;

/**
 * Empty ID means Shift-trash, which vanilla follows with empty slot packets.
 */
public record CreativeFactoryDestroy(Optional<UUID> cursor) implements CustomPacketPayload {

    static final Type<CreativeFactoryDestroy> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "creative_factory_destroy"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CreativeFactoryDestroy> CODEC = StreamCodec.of(
            (buffer, payload) -> buffer.writeOptional(payload.cursor, (out, id) -> out.writeUUID(id)),
            buffer -> new CreativeFactoryDestroy(buffer.readOptional(in -> in.readUUID())));

    @Override
    public Type<CreativeFactoryDestroy> type() {
        return TYPE;
    }

    public void handle(ServerPlayer player) {
        var menu = player.inventoryMenu;
        if (!player.gameMode.isCreative() || player.containerMenu != menu) {
            return;
        }
        var type = MachineDataComponents.FACTORY_DROP.get();
        if (cursor.isPresent()) {
            var state = menu.getCarried().get(type);
            if (state == null || !cursor.get().equals(state.id())) {
                menu.sendAllDataToRemote();
                return;
            }
            menu.setCarried(ItemStack.EMPTY);
            menu.setRemoteCarried(ItemStack.EMPTY);
        } else {
            for (int slot = 1; slot <= 45; slot++) {
                var target = menu.getSlot(slot);
                if (target.getItem().has(type)) {
                    target.setByPlayer(ItemStack.EMPTY);
                }
            }
        }
        menu.broadcastChanges();
    }
}
