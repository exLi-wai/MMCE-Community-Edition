package com.lw.modularmachine.blockentity.neovitae;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.ServerTicking;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.recipe.resource.buffered.RecipeBufferComponent;
import com.lw.modularmachine.menu.hatch.LegacyHatchMenu;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.storage.energy.LongEnergyBuffer;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.state.BlockState;

import com.breakinblocks.neovitae.api.soul.AnimaTicket;
import com.breakinblocks.neovitae.api.soul.IAnima;
import com.breakinblocks.neovitae.common.item.BloodOrbItem;
import com.breakinblocks.neovitae.util.helper.AnimaHelper;

public final class LifeEssenceHatchBlockEntity extends MMBaseBlockEntity implements MachineColorable, RecipeBufferComponent.Host, ServerTicking {

    private final RecipeBufferComponent buffer;
    private final MachineColorState colorState = addComponent(new MachineColorState(this));

    @Override
    public MachineColorable.Tint machineTint() {
        return colorState.tint();
    }

    @Override
    public RecipeBufferComponent recipeBuffer() {
        return buffer;
    }

    private static final String CARRIED_ESSENCE = "mmcece:carried_life_essence";
    private final boolean input;
    private final SimpleContainer inventory = new SimpleContainer(1);

    public LifeEssenceHatchBlockEntity(BlockPos position, BlockState state) {
        super(MachineRegistries.LIFE_ESSENCE_ENTITY.get(), position, state, ClientSync.VISUAL);
        buffer = addComponent(
                new RecipeBufferComponent(
                        this,
                        Integer.MAX_VALUE,
                        "life_essence",
                        state.is(MachineRegistries.LIFE_ESSENCE_INPUT.get()),
                        Integer.MAX_VALUE,
                        this::storageLimit));
        input = state.is(MachineRegistries.LIFE_ESSENCE_INPUT.get());
        inventory.addListener(ignored -> setChanged());
    }

    @Override
    public void setChanged() {
        super.setChanged();
        if (buffer != null) {
            buffer.checkStorageLimit();
        }
    }

    private long storageLimit() {
        var orb = inventory.getItem(0);
        int capacity = orbCapacity(orb);
        return carriedEssence(orb) > 0 ? Math.min(capacity, buffer.stored()) : capacity;
    }

    private int orbCapacity(ItemStack orb) {
        if (!(orb.getItem() instanceof BloodOrbItem item)) {
            return 0;
        }
        var binding = item.getBinding(orb);
        if (binding == null || binding.isEmpty()) {
            return 0;
        }
        int capacity = item.getAnimaCapacity(orb);
        return input ? capacity / 10 : capacity;
    }

    /** Internal block interaction entry point. */
    public void openMenu(Player player) {
        var kind = LegacyHatchMenu.Kind.LIFE_ESSENCE;
        LegacyHatchMenu.open(player, kind, this, index -> new Slot(inventory, index, kind.slotX(index), kind.slotY()) {

            @Override
            public boolean mayPlace(ItemStack stack) {
                return buffer.live() && buffer.stored() == 0 && orbCapacity(stack) > 0;
            }

            @Override
            public boolean mayPickup(Player viewer) {
                return returnCachedEssence();
            }

            @Override
            public int getMaxStackSize() {
                return 1;
            }
        }, () -> (int) buffer.stored(), () -> (int) storageLimit());
    }

    /** Internal block removal entry point. */
    public ItemStack removeForDrop() {
        buffer.requireMutation();
        returnCachedEssence();
        int remaining = (int) buffer.stored();
        var orb = inventory.removeItem(0, 1);
        if (remaining > 0 && !orb.isEmpty()) {
            setCarriedEssence(orb, carriedEssence(orb) + remaining);
        }
        return orb;
    }

    private static long carriedEssence(ItemStack orb) {
        var data = orb.get(DataComponents.CUSTOM_DATA);
        if (data == null || !data.contains(CARRIED_ESSENCE)) {
            return 0;
        }
        var tag = data.copyTag();
        return tag.contains(CARRIED_ESSENCE, Tag.TAG_LONG) ? Math.max(0, tag.getLong(CARRIED_ESSENCE)) : 0;
    }

    private static void setCarriedEssence(ItemStack orb, long amount) {
        var tag = orb.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (amount == 0) {
            tag.remove(CARRIED_ESSENCE);
        } else {
            tag.putLong(CARRIED_ESSENCE, amount);
        }
        if (tag.isEmpty()) {
            orb.remove(DataComponents.CUSTOM_DATA);
        } else {
            orb.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        }
    }

    private void restoreCarriedEssence(ItemStack orb, long carried) {
        long restore = Math.min(carried, Math.max(0, orbCapacity(orb) - buffer.stored()));
        if (restore == 0) {
            return;
        }
        try (var lease = buffer.acquire()) {
            if (input ? lease.receiveExternalExact(restore) : lease.insertExact(restore)) {
                setCarriedEssence(orb, carried - restore);
                lease.resolve(true);
                setChanged();
            }
        }
    }

    private boolean returnCachedEssence() {
        buffer.requireMutation();
        if (!buffer.live()) {
            return false;
        }
        int balance = (int) buffer.stored();
        if (balance == 0) {
            return true;
        }
        var orb = inventory.getItem(0);
        if (!(orb.getItem() instanceof BloodOrbItem item)) {
            return false;
        }
        var binding = item.getBinding(orb);
        var anima = binding == null || binding.isEmpty() ? null : AnimaHelper.getAnima(binding);
        if (anima == null) {
            return false;
        }
        int amount = (int) Math.min(balance, buffer.available());
        return transferEssence(anima, amount, item.getAnimaCapacity(orb), false) == balance;
    }

    @Override
    public void serverTick() {
        var orb = inventory.getItem(0);
        if (!buffer.live() || RecipeLifecyclePublisher.isDispatching() || !(orb.getItem() instanceof BloodOrbItem item) || Math.floorMod(level.getGameTime() + worldPosition.asLong(), 10) != 0) {
            return;
        }
        var binding = item.getBinding(orb);
        if (binding == null || binding.isEmpty()) {
            return;
        }
        long carried = carriedEssence(orb);
        if (carried > 0) {
            restoreCarriedEssence(orb, carried);
        }
        int amount = (int) Math.min(Math.max(0, item.getFillRate(orb)), input ? buffer.space() : buffer.available());
        if (amount == 0 || input && carried > 0) {
            return;
        }
        var anima = AnimaHelper.getAnima(binding);
        if (anima == null) {
            return;
        }
        transferEssence(anima, amount, item.getAnimaCapacity(orb), input);
    }

    private int transferEssence(IAnima anima, int amount, int networkCapacity, boolean drawFromNetwork) {
        if (amount == 0) {
            return 0;
        }
        try (var lease = buffer.acquire()) {
            int moved = drawFromNetwork ? pullFromNetwork(
                    anima,
                    amount,
                    lease) : pushToNetwork(anima, amount, networkCapacity, input, lease);
            lease.resolve(true);
            if (moved > 0) {
                setChanged();
            }
            return moved;
        }
    }

    static int pullFromNetwork(IAnima anima, int amount, LongEnergyBuffer.Lease lease) {
        int request = Math.min(amount, anima.getCurrentEV());
        if (request <= 0) {
            return 0;
        }
        int moved = anima.syphon(AnimaTicket.create(request));
        if (moved < 0 || moved > request || (moved > 0 && !lease.receiveExternalExact(moved))) {
            throw new IllegalStateException("Neo Vitae reported an invalid life essence withdrawal");
        }
        return moved;
    }

    static int pushToNetwork(IAnima anima, int amount, int networkCapacity, boolean inputHatch, LongEnergyBuffer.Lease lease) {
        int moved = anima.add(AnimaTicket.create(amount), networkCapacity);
        if (moved < 0 || moved > amount || (moved > 0 && !(inputHatch ? lease.extractExact(moved) : lease.extractExternalExact(moved)))) {
            throw new IllegalStateException("Neo Vitae reported an invalid life essence deposit");
        }
        return moved;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        var orb = inventory.getItem(0);
        if (!orb.isEmpty()) {
            tag.put("blood_orb", orb.save(registries));
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        inventory.setItem(0, ItemStack.parseOptional(registries, tag.getCompound("blood_orb")));
    }
}
