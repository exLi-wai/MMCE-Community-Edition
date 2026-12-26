package com.lw.modularmachine.menu.upgrade;

import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.machine.upgrade.UpgradeBusTier;
import com.lw.modularmachine.menu.AuxiliaryMenu;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.SlotSemantic;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.upgrade.UpgradeBusPages;
import com.lw.modularmachine.network.upgrade.UpgradeBusPayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.items.SlotItemHandler;

import java.util.Map;

public final class UpgradeBusMenu extends AbstractContainerMenu implements AuxiliaryMenu {

    public static final int OPEN_VERSION = 1;
    public static final ResourceLocation DEFAULT_TEMPLATE = ResourceLocation.fromNamespaceAndPath("mmcece", "upgrade_bus");
    private final ResourceLocation templateId;
    private final PlayerInventorySlots.Layout positions = new PlayerInventorySlots.Layout();
    private final IItemHandler items;
    private final UpgradeBusBlockEntity bus;
    private final Player viewer;
    private final OpenData layout;
    private final boolean clientSide;
    private UpgradeBusPayloads.Status status;
    private UpgradeBusPayloads.Status lastSentStatus;
    private final UpgradeBusPages.Receiver pages = new UpgradeBusPages.Receiver();
    private long sequence;

    record OpenData(BlockPos position, int slots, int writableSlots) {

        OpenData {
            if (writableSlots < 1 || writableSlots > slots || slots > UpgradeBusTier.MAX_SLOTS) {
                throw new IllegalArgumentException("Invalid upgrade bus menu slot count");
            }
        }

        static OpenData capture(UpgradeBusBlockEntity bus) {
            return new OpenData(bus.getBlockPos(), bus.slotCount(), bus.writableSlots());
        }

        void write(FriendlyByteBuf data) {
            data.writeByte(OPEN_VERSION);
            data.writeBlockPos(position);
            data.writeByte(slots);
            data.writeByte(writableSlots);
        }

        static OpenData read(FriendlyByteBuf data) {
            if (data == null || data.readableBytes() != Long.BYTES + 3 || data.readUnsignedByte() != OPEN_VERSION) {
                throw new IllegalArgumentException("Invalid upgrade bus menu opening data");
            }

            return new OpenData(data.readBlockPos(), data.readUnsignedByte(), data.readUnsignedByte());
        }

        UpgradeBusBlockEntity resolve(Inventory inventory) {
            if (inventory.player.level().getBlockEntity(position) instanceof UpgradeBusBlockEntity bus) {
                return bus;
            }
            throw new IllegalStateException("Missing upgrade bus while opening menu");
        }

        ItemStackHandler clientInventory() {
            return new ItemStackHandler(slots) {

                @Override
                public boolean isItemValid(int slot, ItemStack stack) {
                    return slot < writableSlots;
                }

                @Override
                public int getSlotLimit(int slot) {
                    return slot < writableSlots ? 64 : getStackInSlot(slot).getCount();
                }
            };
        }
    }

    public static void writeOpenData(FriendlyByteBuf data, UpgradeBusBlockEntity bus) {
        OpenData.capture(bus).write(data);
    }

    public UpgradeBusMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        this(id, inventory, OpenData.read(data));
    }

    private UpgradeBusMenu(int id, Inventory inventory, OpenData layout) {
        this(id, inventory, layout.resolve(inventory), layout, layout.clientInventory(), true);
    }

    public UpgradeBusMenu(int id, Inventory inventory, UpgradeBusBlockEntity bus) {
        this(id, inventory, bus, OpenData.capture(bus), bus.inventory(), false);
    }

    private UpgradeBusMenu(int id, Inventory inventory, UpgradeBusBlockEntity bus, OpenData layout, IItemHandler items, boolean clientSide) {
        super(MachineRegistries.UPGRADE_BUS_MENU.get(), id);
        this.bus = bus;
        this.layout = layout;
        this.clientSide = clientSide;
        this.items = items;
        templateId = BuiltInRegistries.BLOCK.getKey(bus.getBlockState().getBlock());
        viewer = inventory.player;
        for (int i = 0; i < layout.slots(); i++) {
            addSlot(upgradeSlot(i, new Position(8 + i % 3 * 18, 17 + i / 3 * 18)));
        }
        PlayerInventorySlots.add(inventory, this::addSlot, 8, 131, 189);
    }

    @Override
    public ResourceLocation templateId() {
        return templateId;
    }

    @Override
    public SlotPlan slotPlan() {
        return SlotPlan.machineFirst(upgradeSlots(), writableSlots(), SlotSemantic.UPGRADE);
    }

    @Override
    public boolean positionSlots(Map<Integer, Position> visible) {
        if (!clientSide || !positions.publish(slots, visible, this::upgradeSlot)) {
            return false;
        }
        resetQuickCraft();
        return true;
    }

    private Slot upgradeSlot(int slot, Position point) {
        return new SlotItemHandler(items, slot, point.x(), point.y()) {

            @Override
            public boolean isActive() {
                return !point.equals(PlayerInventorySlots.Layout.HIDDEN);
            }

            @Override
            public void setChanged() {
                super.setChanged();
                if (!clientSide && currentLayout()) {
                    bus.menuSlotChanged(slot);
                }
            }
        };
    }

    public UpgradeBusBlockEntity bus() {
        return bus;
    }

    public int upgradeSlots() {
        return layout.slots();
    }

    public int writableSlots() {
        return layout.writableSlots();
    }

    public UpgradeBusPayloads.Status status() {
        return status;
    }

    public void acceptPage(UpgradeBusPages.Page page) {
        var next = pages.accept(page, containerId, bus.getBlockPos(), viewer.registryAccess());
        if (next != null) {
            acceptStatus(next);
        }
    }

    @Override
    public void removed(Player player) {
        pages.clear();
        super.removed(player);
    }

    public void acceptStatus(UpgradeBusPayloads.Status next) {
        if (next.containerId() == containerId && next.position().equals(bus.getBlockPos()) && (status == null || next.revision() >= status.revision() && next.bindingRevision() >= status.bindingRevision())) {
            status = next;
        }
    }

    @Override
    public void broadcastChanges() {
        if (!currentLayout()) {
            return;
        }
        super.broadcastChanges();
        if (!(viewer instanceof ServerPlayer serverPlayer) || serverPlayer.containerMenu != this || !stillValid(viewer)) {
            return;
        }
        var current = UpgradeBusPayloads.capture(containerId, bus);
        if (!current.equals(lastSentStatus)) {
            UpgradeBusPages.send(
                    current,
                    ++sequence,
                    serverPlayer.registryAccess(),
                    page -> MachineNetwork.sendToPlayer(serverPlayer, UpgradeBusPayloads.TYPE, page));
            lastSentStatus = current;
        }
    }

    @Override
    public void broadcastFullState() {
        if (currentLayout()) {
            super.broadcastFullState();
        }
    }

    private boolean currentLayout() {
        return clientSide || bus.schemaSupported() && layout.slots() == bus.slotCount() && layout.writableSlots() == bus.writableSlots();
    }

    @Override
    public boolean stillValid(Player player) {
        return currentLayout() && !bus.isRemoved() && PlayerInventorySlots.withinReach(player, bus);
    }

    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player) {
        if (!stillValid(player)) {
            resetQuickCraft();
            return;
        }
        super.clicked(slotId, button, clickType, player);
    }

    @Override
    public boolean canDragTo(Slot slot) {
        return (slot.index < writableSlots() || slot.index >= upgradeSlots()) && super.canDragTo(slot);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (!stillValid(player) || index < 0 || index >= slots.size()) {
            return ItemStack.EMPTY;
        }
        var slot = slots.get(index);
        if (!slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        var stack = slot.getItem();
        var original = stack.copy();
        // Vanilla merges occupied slots without consulting mayPlace().
        boolean fromBus = index < upgradeSlots();
        int start = fromBus ? upgradeSlots() : 0;
        int end = fromBus ? slots.size() : writableSlots();
        if (!moveItemStackTo(stack, start, end, fromBus)) {
            return ItemStack.EMPTY;
        }
        if (fromBus) {
            slot.setByPlayer(stack.isEmpty() ? ItemStack.EMPTY : stack);
        } else {
            slot.setChanged();
        }
        slot.onTake(player, stack);

        return original;
    }
}
