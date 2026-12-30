package com.lw.modularmachine.menu.hatch;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.ItemStorageComponent.MenuInventory;
import com.lw.modularmachine.menu.MenuBlockEntities;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
import com.lw.modularmachine.menu.module.MenuModuleSession;
import com.lw.modularmachine.menu.module.MenuModuleView;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.SlotSemantic;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.gui.MenuModuleNetwork;
import com.lw.modularmachine.network.gui.MenuModulePayloads;
import com.lw.modularmachine.registry.MachineRegistries;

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

import java.util.LinkedHashMap;
import java.util.Map;

public final class MachineHatchMenu extends AbstractContainerMenu implements HatchAutoIoMenu, MenuModuleNetwork.Host {

    public static final int OPEN_VERSION = 1;
    public static final int COMBINED_VERSION = 2;
    private final HatchItemSlots combined;
    private final Map<SlotPlan.Segment, IItemHandler> handlers = new LinkedHashMap<>();
    private final PlayerInventorySlots.Layout layout = new PlayerInventorySlots.Layout();

    public static final int GRID_COLUMNS = 8;
    public static final int VISIBLE_ROWS = 4;
    public static final int VISIBLE_SLOTS = GRID_COLUMNS * VISIBLE_ROWS;
    private static final int SCROLL_BUTTON_BASE = 1000;
    private final MachineHatchBlockEntity hatch;
    private final ResourceLocation hatchId;
    private final IItemHandler items;
    private final int hatchSlots;
    private final int writableSlots;
    private final boolean clientSide;
    private final FaceSettings faceSettings;
    private final boolean legacyLayout;
    private final Player viewer;
    private final SlotPlan slotPlan;
    private final MenuModuleView moduleView;
    private MenuModuleSession session;
    private boolean checkedChannel;
    private int scrollRow;

    private record OpenData(MachineHatchBlockEntity hatch, int slots, int writableSlots, HatchItemSlots combined) {}

    public static void writeCombined(FriendlyByteBuf buffer, MachineHatchBlockEntity hatch) {
        writeCombined(buffer, hatch, HatchItemSlots.capture(hatch));
    }

    public static void writeCombined(FriendlyByteBuf buffer, MachineHatchBlockEntity hatch, HatchItemSlots slots) {
        buffer.writeVarInt(COMBINED_VERSION);
        buffer.writeBlockPos(hatch.getBlockPos());
        slots.write(buffer);
    }

    public static MachineHatchMenu combined(int id, Inventory inventory, MachineHatchBlockEntity hatch, MachineHatchBlockEntity.ItemMenuAccess access) {
        var slots = HatchItemSlots.tryCapture(hatch).orElse(null);
        return slots == null ? null : new MachineHatchMenu(id, inventory, hatch, null, 0, slots, access);
    }

    public MachineHatchMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        this(id, inventory, readOpenData(inventory, data));
    }

    private static OpenData readOpenData(Inventory inventory, FriendlyByteBuf data) {
        if (data == null) {
            throw new IllegalStateException("Missing opening data for machine port menu");
        }
        int version = data.readVarInt();
        if (version != OPEN_VERSION && version != COMBINED_VERSION) {
            throw new IllegalStateException("Unsupported machine port menu version");
        }
        var hatch = MenuBlockEntities.read(inventory, data, MachineHatchBlockEntity.class, "machine port");
        if ((version == OPEN_VERSION) != hatch.definition().hasSingleChannel()) {
            throw new IllegalStateException("Port menu does not match host");
        }
        if (version == COMBINED_VERSION) {
            return new OpenData(hatch, 0, 0, HatchItemSlots.read(hatch.definition(), data));
        }
        int slots = data.readVarInt();
        int writable = data.readVarInt();
        if (slots <= 0 || slots > MachineConfig.MAX_RETAINED_ITEM_BUS_SLOTS || writable <= 0 || writable > MachineConfig.MAX_ITEM_BUS_SLOTS || writable > slots) {
            throw new IllegalStateException("Invalid machine port menu slot count");
        }
        return new OpenData(hatch, slots, writable, null);
    }

    private MachineHatchMenu(int id, Inventory inventory, OpenData data) {
        this(id, inventory, data.hatch(), data.combined() == null ? clientInventory(data.slots(), data.writableSlots(), data.hatch().resources().spec().itemSlotLimit()) : null, data.writableSlots(), data.combined(), null);
    }

    public MachineHatchMenu(int id, Inventory inventory, MachineHatchBlockEntity hatch, MenuInventory items) {
        this(id, inventory, hatch, items, hatch.resources().inventory().writableSlots(), null, null);
    }

    private MachineHatchMenu(int id, Inventory inventory, MachineHatchBlockEntity hatch, IItemHandler items, int writableSlots, HatchItemSlots combined, MachineHatchBlockEntity.ItemMenuAccess access) {
        super(MachineRegistries.HATCH_MENU.get(), id);
        this.hatch = hatch;
        hatchId = BuiltInRegistries.BLOCK.getKey(hatch.getBlockState().getBlock());
        this.items = items;
        this.writableSlots = writableSlots;
        clientSide = inventory.player.level().isClientSide;
        this.combined = combined;
        viewer = inventory.player;
        faceSettings = new FaceSettings(hatch, viewer);
        if (combined == null) {
            addDataSlot(faceSettings);
            hatchSlots = items.getSlots();
            slotPlan = SlotPlan.itemHatch(hatchSlots, writableSlots, inputHatch());
            moduleView = clientSide ? HatchMenuModules.view(slotPlan) : null;
            legacyLayout = hatch.resources().spec().classicItemLayout(hatchSlots, writableSlots);
        } else {
            hatchSlots = combined.count();
            slotPlan = combined.plan();
            moduleView = clientSide ? HatchMenuModules.view(slotPlan, hatch.definition(), viewer.level().registryAccess()) : null;
            legacyLayout = false;
            combined.channels().forEach((name, segment) -> {
                var handler = clientSide ? clientInventory(segment.end() - segment.start(), segment.writableEnd() - segment.start(), hatch.resources(name).spec().itemSlotLimit()) : hatch.resources(name).menuInventory(access);
                handlers.put(segment, handler);
            });
        }
        for (int i = 0; i < hatchSlots; i++) {
            addSlot(hatchSlot(i));
        }
        PlayerInventorySlots.add(inventory, this::addSlot, 8, 84, 142);
    }

    private static ItemStackHandler clientInventory(int slots, int writableSlots, int limit) {
        return new ItemStackHandler(slots) {

            @Override
            public boolean isItemValid(int slot, ItemStack stack) {
                return slot < writableSlots && super.isItemValid(slot, stack);
            }

            @Override
            public int getSlotLimit(int slot) {
                return slot < writableSlots ? limit : getStackInSlot(slot).getCount();
            }
        };
    }

    public HatchDefinition definition() {
        return hatch.definition();
    }

    public HatchItemSlots combinedSlots() {
        return combined;
    }

    public SlotPlan slotPlan() {
        return slotPlan;
    }

    /** Replace only the client view. Network indices, backing inventories and server routes stay fixed. */
    @Override
    public boolean positionSlots(Map<Integer, Position> visible) {
        if (!clientSide || !layout.publish(slots, visible, this::hatchSlot)) {
            return false;
        }
        resetQuickCraft();
        return true;
    }

    @Override
    public boolean canGroupInput() {
        return combined == null && HatchAutoIoMenu.super.canGroupInput();
    }

    @Override
    public boolean canConfigureAutoIo() {
        return combined == null && HatchAutoIoMenu.super.canConfigureAutoIo();
    }

    public int rows() {
        return legacyLayout ? (hatchSlots + 8) / 9 : (hatchSlots + GRID_COLUMNS - 1) / GRID_COLUMNS;
    }

    @Override
    public MenuModuleView moduleView() {
        return moduleView;
    }

    @Override
    public MenuModuleSession serverModules(ServerPlayer player) {
        return player == viewer ? session : null;
    }

    private void broadcastModules() {
        if (!(viewer instanceof ServerPlayer player) || player.containerMenu != this || !stillValid(player)) {
            return;
        }
        if (!checkedChannel) {
            checkedChannel = true;
            if (MenuModuleNetwork.supported(player)) {
                session = combined == null ? HatchMenuModules.server(containerId, slotPlan, hatch, player) : HatchMenuModules.combined(containerId, slotPlan, hatch, player);
                MachineNetwork.sendToPlayer(player, MenuModulePayloads.OPEN, session.open());
            }
        }
        if (session != null) {
            session.broadcast(player.level().getGameTime(), update -> MachineNetwork.sendToPlayer(player, MenuModulePayloads.STATE, update));
        }
    }

    @Override
    public ResourceLocation hatchId() {
        return hatchId;
    }

    @Override
    public FaceSettings faceSettings() {
        return faceSettings;
    }

    @Override
    public boolean clickMenuButton(Player player, int button) {
        if (combined != null || !stillValid(player)) {
            return false;
        }
        if (button >= SCROLL_BUTTON_BASE && button < FIRST_FACE_BUTTON) {
            int requested = button - SCROLL_BUTTON_BASE;
            if (requested > maximumScrollRow()) {
                return false;
            }
            scrollTo(requested);
            return true;
        }
        return handleAutoIoButton(player, button) || GroupInputMenu.open(player, hatch, button);
    }

    public int hatchSlots() {
        return hatchSlots;
    }

    public int writableSlots() {
        return writableSlots;
    }

    public boolean legacyLayout() {
        return legacyLayout;
    }

    public int scrollRow() {
        return scrollRow;
    }

    public int maximumScrollRow() {
        return legacyLayout ? 0 : Math.max(0, rows() - VISIBLE_ROWS);
    }

    /** A visual row may start partway through a server row. Check every possible alignment of the two grids. */
    public static int maximumViewRows(int columns) {
        if (columns < 1 || columns > VISIBLE_SLOTS) {
            return 0;
        }
        int rows = VISIBLE_SLOTS / columns;
        for (int row = 1; row < GRID_COLUMNS; row++) {
            int offset = row * columns % GRID_COLUMNS;
            rows = Math.min(rows, (VISIBLE_SLOTS - offset) / columns);
        }
        return rows;
    }

    /** Pick an existing v1 window covering the visible physical range, excluding the player's inventory. */
    public static int windowRow(Iterable<Integer> visible, int count) {
        int first = count, last = -1;
        for (int index : visible) {
            if (index < count) {
                first = Math.min(first, index);
                last = Math.max(last, index);
            }
        }
        if (last < 0) {
            return -1;
        }
        int maximum = Math.max(0, Math.ceilDiv(count, GRID_COLUMNS) - VISIBLE_ROWS);
        int row = Math.min(first / GRID_COLUMNS, maximum);
        if (last >= row * GRID_COLUMNS + VISIBLE_SLOTS) {
            throw new IllegalArgumentException("Visual slots exceed the server window");
        }
        return row;
    }

    public int scrollButton(int row) {
        if (row < 0 || row > maximumScrollRow()) {
            throw new IllegalArgumentException("Invalid machine port scroll row");
        }

        return SCROLL_BUTTON_BASE + row;
    }

    /**
     * Moves only the viewport; each menu and handler slot keeps its physical index.
     */
    public boolean scrollTo(int row) {
        if (row < 0 || row > maximumScrollRow() || row == scrollRow) {
            return false;
        }
        int previousFirst = scrollRow * GRID_COLUMNS;
        scrollRow = row;
        resetQuickCraft();
        if (clientSide && !layout.mapped()) {
            // Slot coordinates are final. Replace at most the old and new visible windows,
            // keeping the full menu order and vanilla sync arrays unchanged.
            replaceWindow(previousFirst);
            replaceWindow(scrollRow * GRID_COLUMNS);
        }

        return true;
    }

    private void replaceWindow(int first) {
        for (int index = first; index < Math.min(hatchSlots, first + VISIBLE_SLOTS); index++) {
            Slot replacement = hatchSlot(index);
            replacement.index = index;
            slots.set(index, replacement);
        }
    }

    private Slot hatchSlot(int index) {
        if (combined != null || !visibleHatchSlot(index)) {
            return hatchSlot(index, PlayerInventorySlots.Layout.HIDDEN);
        }
        if (legacyLayout) {
            var point = itemPosition(hatch.resources().tier().name(), index);
            return hatchSlot(index, new Position(point[0], point[1]));
        }
        return hatchSlot(index, new Position(17 + index % GRID_COLUMNS * 18, 8 + (index / GRID_COLUMNS - scrollRow) * 18));
    }

    private Slot hatchSlot(int index, Position position) {
        var segment = slotPlan.segment(index);
        var backing = combined == null ? items : handlers.get(segment);
        int local = index - segment.start();
        return new SlotItemHandler(backing, local, position.x(), position.y()) {

            @Override
            public boolean mayPlace(ItemStack stack) {
                return (combined == null || slotPlan.writable(index)) && super.mayPlace(stack);
            }

            @Override
            public void setChanged() {
                super.setChanged();
                if (backing instanceof MenuInventory inventory) {
                    inventory.menuSlotChanged(local);
                }
            }

            @Override
            public boolean isActive() {
                return visibleHatchSlot(index);
            }

            @Override
            public boolean mayPickup(Player player) {
                return isActive() && super.mayPickup(player);
            }
        };
    }

    private boolean visibleHatchSlot(int index) {
        if (combined != null || layout.mapped()) {
            return !clientSide || layout.active(index);
        }
        int first = scrollRow * GRID_COLUMNS;

        return legacyLayout || index >= first && index < first + VISIBLE_SLOTS;
    }

    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player) {
        if (!stillValid(player) || slotId >= 0 && slotId < hatchSlots && !visibleHatchSlot(slotId)) {
            resetQuickCraft();
            return;
        }
        super.clicked(slotId, button, clickType, player);
    }

    @Override
    public boolean canDragTo(Slot slot) {
        return slot.isActive() && super.canDragTo(slot);
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return slot.isActive() && super.canTakeItemForPickAll(stack, slot);
    }

    public String tierName() {
        return hatch.resources().tier().name();
    }

    public static int[] itemPosition(String tier, int index) {
        return switch (tier) {
            case "tiny" -> new int[] { 81, 30 };
            case "small" -> new int[] { 70 + index % 2 * 18, 18 + index / 2 * 18 };
            case "normal" -> new int[] { 61 + index % 3 * 18, 18 + index / 3 * 18 };
            case "reinforced" -> new int[] { 61 + index % 3 * 18, 13 + index / 3 * 18 };
            case "big" -> new int[] { 52 + index % 4 * 18, 18 + index / 4 * 18 };
            case "huge" -> new int[] { 53 + index % 4 * 18, 8 + index / 4 * 18 };
            case "ludicrous" -> new int[] { 17 + index % 8 * 18, 8 + index / 8 * 18 };
            default -> new int[] { 8 + index % 9 * 18, 18 + index / 9 * 18 };
        };
    }

    private boolean currentLayout() {
        for (var handler : handlers.values()) {
            if (handler instanceof MenuInventory menu && !menu.currentLayout()) {
                return false;
            }
        }
        return !(items instanceof MenuInventory inventory) || inventory.currentLayout();
    }

    @Override
    public void broadcastChanges() {
        if (currentLayout()) {
            super.broadcastChanges();
            broadcastModules();
        }
    }

    @Override
    public void broadcastFullState() {
        if (currentLayout()) {
            super.broadcastFullState();
            broadcastModules();
        }
    }

    @Override
    public boolean stillValid(Player player) {
        return currentLayout() && (combined == null ? hatch.menuValid(player) : hatch.hostValid(player) && combined.channels().keySet().stream().allMatch(id -> hatch.menuValid(player, id)));
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (!stillValid(player) || index < 0 || index >= slots.size()) {
            return ItemStack.EMPTY;
        }
        Slot slot = slots.get(index);
        if (!slot.isActive() || !slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        ItemStack original = stack.copy();
        var route = slotPlan.segment(index).quickMove();
        if (combined != null && index >= hatchSlots) {
            boolean moved = false;
            for (var segment : combined.channels().values()) {
                if (segment.semantic() == SlotSemantic.INPUT && !stack.isEmpty()) {
                    moved |= moveItemStackTo(stack, segment.start(), segment.writableEnd(), false);
                }
            }
            if (!moved) {
                return ItemStack.EMPTY;
            }
        } else if (!moveItemStackTo(stack, route.start(), route.end(), route.reverse())) {
            return ItemStack.EMPTY;
        }
        PlayerInventorySlots.finishMove(player, slot, stack);
        return original;
    }
}
