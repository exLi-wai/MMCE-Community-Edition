package com.lw.modularmachine.machine.factory;

import com.lw.modularmachine.registry.MachineDataComponents;

import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.Optional;
import java.util.UUID;

/**
 * Internal immutable item-owned overflow. Inventory packets identify the stack;
 * only a persistent server stack contains the data authorizing placement.
 */
public final class FactoryDropState {

    public static final Codec<FactoryDropState> CODEC = RecordCodecBuilder.create(
            instance -> instance
                    .group(
                            UUIDUtil.CODEC.fieldOf("id").forGetter(value -> value.id),
                            CompoundTag.CODEC.optionalFieldOf("factory").forGetter(value -> Optional.ofNullable(value.data)))
                    .apply(instance, (id, data) -> new FactoryDropState(id, data.orElse(null))));
    public static final StreamCodec<RegistryFriendlyByteBuf, FactoryDropState> STREAM_CODEC = StreamCodec
            .of((buffer, value) -> buffer.writeUUID(value.id), buffer -> new FactoryDropState(buffer.readUUID(), null));

    private final UUID id;
    private final CompoundTag data;

    FactoryDropState(UUID id, CompoundTag data) {
        this.id = id;
        this.data = data;
    }

    CompoundTag resolve(UUID expected) {
        return data != null && id.equals(expected) ? data.copy() : null;
    }

    public UUID id() {
        return id;
    }

    /**
     * Creative clicks send independent slot writes. Keep a picked-up factory on the
     * vanilla server cursor until the destination arrives. A hotbar swap can arrive
     * destination first, so also accept a live inventory source. Move the
     * component, never mint it from a client UUID.
     */
    public static boolean prepareCreativeWrite(InventoryMenu menu, int destination, ItemStack incoming) {
        var type = MachineDataComponents.FACTORY_DROP.get();
        var previous = destination < 0 ? ItemStack.EMPTY : menu.getSlot(destination).getItem();
        var carried = menu.getCarried();
        var requested = incoming.get(type);
        if (requested == null && !previous.has(type)) {
            return !FactoryPortableData.requiresServerStack(incoming);
        }
        int source = -1;
        if (requested != null) {
            FactoryDropState authority = null;
            if (ItemStack.matches(incoming, carried)) {
                authority = carried.get(type);
            } else {
                for (int slot = 1; slot < menu.slots.size(); slot++) {
                    var candidate = menu.getSlot(slot).getItem();
                    if (ItemStack.matches(incoming, candidate)) {
                        source = slot;
                        authority = candidate.get(type);
                        break;
                    }
                }
            }
            if (authority == null || authority.data == null) {
                return false;
            }
            incoming.set(type, authority);
            if (source >= 0 && source == destination) {
                return true;
            }
        } else if (FactoryPortableData.requiresServerStack(incoming)) {
            return false;
        }
        boolean fromCursor = requested != null && source < 0;
        if (previous.has(type) && !fromCursor && !carried.isEmpty()) {
            return false;
        }
        if (source >= 0) {
            menu.getSlot(source).setByPlayer(ItemStack.EMPTY);
        }
        if (previous.has(type) || fromCursor) {
            menu.setCarried(previous.has(type) ? previous : ItemStack.EMPTY);
            // Creative inventory manages its own client cursor.
            menu.setRemoteCarried(menu.getCarried());
        }
        return true;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof FactoryDropState state && id.equals(state.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }
}
