package com.lw.modularmachine.menu.hatch;

import com.lw.modularmachine.menu.AuxiliaryMenu;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.SlotSemantic;
import com.lw.modularmachine.registry.MachineMenu;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.Locale;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;

public final class LegacyHatchMenu extends AbstractContainerMenu implements AuxiliaryMenu {

    public static final ResourceLocation DEFAULT_TEMPLATE = ResourceLocation.fromNamespaceAndPath("mmcece", "legacy_hatch");

    public enum Kind {

        LIFE_ESSENCE(1),
        COMPRESSED_AIR(4),
        STARLIGHT(0);

        private final int machineSlots;
        private final ResourceLocation template;

        Kind(int machineSlots) {
            this.machineSlots = machineSlots;
            template = ResourceLocation.fromNamespaceAndPath("mmcece", name().toLowerCase(Locale.ROOT) + "_hatch");
        }

        /** Vanilla opens these menus without a position. Match the original block name key, never localized text. */
        public ResourceLocation blockId(Component title) {
            if (title.getContents() instanceof TranslatableContents text) {
                String prefix = "block.mmcece." + name().toLowerCase(Locale.ROOT) + "_";
                if (text.getKey().startsWith(prefix)) {
                    var block = MachineRegistries.TICKING_RECIPE_HATCHES.get(text.getKey().substring("block.mmcece.".length()));
                    if (block != null && block.isBound() && block.get().getDescriptionId().equals(text.getKey())) {
                        return block.id();
                    }
                }
            }
            return null;
        }

        public int machineSlots() {
            return machineSlots;
        }

        MenuType<LegacyHatchMenu> type() {
            return switch (this) {
                case LIFE_ESSENCE -> MachineMenu.LIFE_ESSENCE.get();
                case COMPRESSED_AIR -> MachineMenu.COMPRESSED_AIR.get();
                case STARLIGHT -> MachineMenu.STARLIGHT.get();
            };
        }

        public LegacyHatchMenu clientMenu(int id, Inventory inventory) {
            return clientMenu(type(), id, inventory);
        }

        LegacyHatchMenu clientMenu(MenuType<LegacyHatchMenu> menuType, int id, Inventory inventory) {
            var slots = new SimpleContainer(machineSlots);
            return new LegacyHatchMenu(menuType, id, inventory, this, null, index -> new Slot(slots, index, slotX(index), slotY()));
        }

        public int slotX(int index) {
            return this == LIFE_ESSENCE ? 81 : 48 + 18 * index;
        }

        public int slotY() {
            return this == LIFE_ESSENCE ? 30 : 29;
        }
    }

    private final Kind kind;
    private final BlockEntity hatch;
    private final PlayerInventorySlots.Layout positions = new PlayerInventorySlots.Layout();
    private final int[] values = new int[4];

    private LegacyHatchMenu(int id, Inventory inventory, Kind kind, BlockEntity hatch, IntFunction<Slot> slots, IntSupplier... data) {
        this(kind.type(), id, inventory, kind, hatch, slots, data);
    }

    LegacyHatchMenu(MenuType<LegacyHatchMenu> menuType, int id, Inventory inventory, Kind kind, BlockEntity hatch, IntFunction<Slot> slots, IntSupplier... data) {
        super(menuType, id);
        this.kind = kind;
        this.hatch = hatch;
        for (int index = 0; index < kind.machineSlots; index++) {
            addSlot(slots.apply(index));
        }
        PlayerInventorySlots.add(inventory, this::addSlot, 8, 84, 142);
        addDataSlots(new ContainerData() {

            @Override
            public int get(int index) {
                int value = hatch != null && index / 2 < data.length ? data[index / 2].getAsInt() : values[index / 2];
                return (value >>> ((index % 2) * 16)) & 0xFFFF;
            }

            @Override
            public void set(int index, int value) {
                int shift = (index % 2) * 16;
                values[index / 2] = (values[index / 2] & ~(0xFFFF << shift)) | ((value & 0xFFFF) << shift);
            }

            @Override
            public int getCount() {
                return values.length * 2;
            }
        });
    }

    public static void open(Player player, Kind kind, BlockEntity hatch, IntFunction<Slot> slots, IntSupplier... data) {
        if (player.level().isClientSide || player.isSpectator() || !player.mayBuild() || !player.level().mayInteract(player, hatch.getBlockPos()) || !PlayerInventorySlots.withinReach(player, hatch)) {
            return;
        }
        player.openMenu(
                new SimpleMenuProvider(
                        (id, inventory, viewer) -> new LegacyHatchMenu(id, inventory, kind, hatch, slots, data),
                        hatch.getBlockState().getBlock().getName()));
    }

    public Kind kind() {
        return kind;
    }

    @Override
    public ResourceLocation templateId() {
        return hatch == null ? kind.template : BuiltInRegistries.BLOCK.getKey(hatch.getBlockState().getBlock());
    }

    @Override
    public SlotPlan slotPlan() {
        if (kind.machineSlots == 0) {
            return PlayerInventorySlots.PLAYER_ONLY;
        }
        return SlotPlan.machineFirst(kind.machineSlots, kind.machineSlots,
                kind == Kind.COMPRESSED_AIR ? SlotSemantic.UPGRADE : SlotSemantic.CUSTOM);
    }

    @Override
    public boolean positionSlots(Map<Integer, PlayerInventorySlots.Position> visible) {
        // Only Kind.clientMenu constructs a SimpleContainer replica without a live hatch.
        if (hatch != null || !positions.publishContainers(slots, visible)) {
            return false;
        }
        resetQuickCraft();
        return true;
    }

    public int value(int index) {
        return values[index];
    }

    @Override
    public boolean stillValid(Player player) {
        return hatch == null || !hatch.isRemoved() && player.mayBuild() && player.level().mayInteract(player, hatch.getBlockPos()) && PlayerInventorySlots.withinReach(player, hatch);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (!stillValid(player) || index < 0 || index >= slots.size()) {
            return ItemStack.EMPTY;
        }
        int start = kind.machineSlots;
        var slot = slots.get(index);
        if (!slot.hasItem() || !slot.mayPickup(player)) {
            return ItemStack.EMPTY;
        }
        var stack = slot.getItem();
        var original = stack.copy();
        if (!PlayerInventorySlots.moveBetweenMachineAndPlayer(stack, index, start, slots.size(), this::moveItemStackTo)) {
            if (index < start || !PlayerInventorySlots
                    .moveBetweenInventoryAndHotbar(stack, index, start, slots.size(), this::moveItemStackTo)) {
                return ItemStack.EMPTY;
            }
        }
        PlayerInventorySlots.finishMove(player, slot, stack);
        return original;
    }
}
