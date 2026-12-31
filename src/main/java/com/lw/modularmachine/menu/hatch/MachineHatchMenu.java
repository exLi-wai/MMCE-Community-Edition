package com.lw.modularmachine.menu.hatch;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.ItemStorageComponent.MenuInventory;
import com.lw.modularmachine.menu.MenuBlockEntities;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.PlayerInventorySlots.Position;
import com.lw.modularmachine.menu.module.MenuModuleSession;
import com.lw.modularmachine.menu.module.MenuModuleSync;
import com.lw.modularmachine.menu.module.MenuModuleView;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.SlotSemantic;
import com.lw.modularmachine.network.gui.MenuModuleNetwork;
import com.lw.modularmachine.registry.MachineMenu;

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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;

public final class MachineHatchMenu extends AbstractContainerMenu implements HatchAutoIoMenu, MenuModuleNetwork.Host {

    public static final int OPEN_VERSION = 1;
    public static final int COMBINED_VERSION = 2;
    private final Opening opening;
    private final PlayerInventorySlots.Layout layout = new PlayerInventorySlots.Layout();

    public static final int GRID_COLUMNS = 8;
    public static final int VISIBLE_ROWS = 4;
    public static final int VISIBLE_SLOTS = GRID_COLUMNS * VISIBLE_ROWS;
    private static final int SCROLL_BUTTON_BASE = 1000;
    private final MachineHatchBlockEntity hatch;
    private final ResourceLocation hatchId;
    private final int hatchSlots;
    private final boolean clientSide;
    private final FaceSettings faceSettings;
    private final boolean legacyLayout;
    private final Player viewer;
    private final SlotPlan slotPlan;
    private final MenuModuleView moduleView;
    private final MenuModuleSync moduleSync = new MenuModuleSync();
    private int scrollRow;

    private sealed interface Opening {

        MachineHatchBlockEntity hatch();

        boolean currentLayout();

        record Single(MachineHatchBlockEntity hatch, IItemHandler items, int writableSlots) implements Opening {

            static Single client(MachineHatchBlockEntity hatch, int slots, int writable) {
                if (slots <= 0 || slots > MachineConfig.MAX_RETAINED_ITEM_BUS_SLOTS || writable <= 0 || writable > MachineConfig.MAX_ITEM_BUS_SLOTS || writable > slots) {
                    throw new IllegalStateException("Invalid machine port menu slot count");
                }
                int limit = hatch.resources().spec().itemSlotLimit();
                return new Single(hatch, clientInventory(slots, writable, limit), writable);
            }

            static Single fromInventory(Inventory inventory, MachineHatchBlockEntity hatch, MenuInventory items) {
                Objects.requireNonNull(items);
                int writable = hatch.resources().inventory().writableSlots();
                if (inventory.player.level().isClientSide) {
                    return client(hatch, items.getSlots(), writable);
                }
                return new Single(hatch, items, writable);
            }

            @Override
            public boolean currentLayout() {
                return !(items instanceof MenuInventory inventory) || inventory.currentLayout();
            }
        }

        record Combined(MachineHatchBlockEntity hatch, HatchItemSlots slots, Map<SlotPlan.Segment, IItemHandler> handlers) implements Opening {

            static Combined client(MachineHatchBlockEntity hatch, HatchItemSlots slots) {
                return bind(hatch, slots, (name, segment) -> clientInventory(segment.end() - segment.start(),
                        segment.writableEnd() - segment.start(), hatch.resources(name).spec().itemSlotLimit()));
            }

            static Combined server(MachineHatchBlockEntity hatch, HatchItemSlots slots, MachineHatchBlockEntity.ItemMenuAccess access) {
                Objects.requireNonNull(access);
                return bind(hatch, slots, (name, segment) -> hatch.resources(name).menuInventory(access));
            }

            private static Combined bind(MachineHatchBlockEntity hatch, HatchItemSlots slots, BiFunction<String, SlotPlan.Segment, IItemHandler> inventory) {
                var handlers = new LinkedHashMap<SlotPlan.Segment, IItemHandler>();
                slots.channels().forEach((name, segment) -> handlers.put(segment, inventory.apply(name, segment)));
                return new Combined(hatch, slots, Collections.unmodifiableMap(handlers));
            }

            @Override
            public boolean currentLayout() {
                for (var handler : handlers.values()) {
                    if (handler instanceof MenuInventory inventory && !inventory.currentLayout()) {
                        return false;
                    }
                }
                return true;
            }
        }
    }

    public static void writeCombined(FriendlyByteBuf buffer, MachineHatchBlockEntity hatch) {
        writeCombined(buffer, hatch, HatchItemSlots.capture(hatch));
    }

    public static void writeCombined(FriendlyByteBuf buffer, MachineHatchBlockEntity hatch, HatchItemSlots slots) {
        buffer.writeVarInt(COMBINED_VERSION);
        buffer.writeBlockPos(hatch.getBlockPos());
        slots.write(buffer);
    }

    public static MachineHatchMenu combined(int id, Inventory inventory, MachineHatchBlockEntity hatch, MachineHatchBlockEntity.ItemMenuAccess access) {
        var slots = HatchItemSlots.tryCapture(hatch);
        if (slots.isEmpty()) {
            return null;
        }
        if (inventory.player.level().isClientSide) {
            return new MachineHatchMenu(id, inventory, Opening.Combined.client(hatch, slots.get()));
        }
        return new MachineHatchMenu(id, inventory, Opening.Combined.server(hatch, slots.get(), access));
    }

    public MachineHatchMenu(int id, Inventory inventory, FriendlyByteBuf data) {
        this(id, inventory, readOpenData(inventory, data));
    }

    private static Opening readOpenData(Inventory inventory, FriendlyByteBuf data) {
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
            return Opening.Combined.client(hatch, HatchItemSlots.read(hatch.definition(), data));
        }
        if (hatch.definition().singleChannel().resource() != ResourceType.ITEM) {
            throw new IllegalStateException("Item menu requires an item port");
        }
        return Opening.Single.client(hatch, data.readVarInt(), data.readVarInt());
    }

    public MachineHatchMenu(int id, Inventory inventory, MachineHatchBlockEntity hatch, MenuInventory items) {
        this(id, inventory, Opening.Single.fromInventory(inventory, hatch, items));
    }

    private MachineHatchMenu(int id, Inventory inventory, Opening opening) {
        super(MachineMenu.HATCH.get(), id);
        this.opening = opening;
        hatch = opening.hatch();
        hatchId = BuiltInRegistries.BLOCK.getKey(hatch.getBlockState().getBlock());
        viewer = inventory.player;
        clientSide = viewer.level().isClientSide;
        faceSettings = new FaceSettings(hatch, viewer);
        switch (opening) {
            case Opening.Single single -> {
                addDataSlot(faceSettings);
                hatchSlots = single.items().getSlots();
                slotPlan = SlotPlan.itemHatch(hatchSlots, single.writableSlots(), inputHatch());
                moduleView = clientSide ? HatchMenuModules.view(slotPlan) : null;
                legacyLayout = hatch.resources().spec().classicItemLayout(hatchSlots, single.writableSlots());
            }
            case Opening.Combined combined -> {
                hatchSlots = combined.slots().count();
                slotPlan = combined.slots().plan();
                moduleView = clientSide ? HatchMenuModules.view(slotPlan, hatch.definition(), viewer.level().registryAccess()) : null;
                legacyLayout = false;
            }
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
        return opening instanceof Opening.Combined combined ? combined.slots() : null;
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
        return opening instanceof Opening.Single && HatchAutoIoMenu.super.canGroupInput();
    }

    @Override
    public boolean canConfigureAutoIo() {
        return opening instanceof Opening.Single && HatchAutoIoMenu.super.canConfigureAutoIo();
    }

    public int rows() {
        int columns = legacyLayout ? ClassicItemLayout.forTier(tierName()).columns() : GRID_COLUMNS;

        return Math.ceilDiv(hatchSlots, columns);
    }

    @Override
    public MenuModuleView moduleView() {
        return moduleView;
    }

    @Override
    public MenuModuleSession serverModules(ServerPlayer player) {
        return player == viewer && player.containerMenu == this ? moduleSync.session() : null;
    }

    private void broadcastModules() {
        if (!(viewer instanceof ServerPlayer player) || player.containerMenu != this || !stillValid(player)) {
            return;
        }
        moduleSync.broadcast(player, player.level().getGameTime(), this::createModules);
    }

    private MenuModuleSession createModules(ServerPlayer player) {
        if (opening instanceof Opening.Single) {
            return HatchMenuModules.server(containerId, slotPlan, hatch, player);
        }
        return HatchMenuModules.combined(containerId, slotPlan, hatch, player);
    }

    @Override
    public void removed(Player player) {
        moduleSync.close();
        super.removed(player);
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
        if (opening instanceof Opening.Combined || !stillValid(player)) {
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
        return opening instanceof Opening.Single single ? single.writableSlots() : 0;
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
        if (opening instanceof Opening.Combined || !visibleHatchSlot(index)) {
            return hatchSlot(index, PlayerInventorySlots.Layout.HIDDEN);
        }
        if (legacyLayout) {
            return hatchSlot(index, ClassicItemLayout.forTier(tierName()).position(index));
        }
        return hatchSlot(index, new Position(17 + index % GRID_COLUMNS * 18, 8 + (index / GRID_COLUMNS - scrollRow) * 18));
    }

    private Slot hatchSlot(int menuIndex, Position position) {
        var segment = slotPlan.segment(menuIndex);
        var backing = switch (opening) {
            case Opening.Single single -> single.items();
            case Opening.Combined combined -> combined.handlers().get(segment);
        };
        // SlotItemHandler.index is local to the handler. Permissions and visibility use the menu index.
        int local = menuIndex - segment.start();
        return new SlotItemHandler(backing, local, position.x(), position.y()) {

            @Override
            public boolean mayPlace(ItemStack stack) {
                return slotPlan.writable(menuIndex) && super.mayPlace(stack);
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
                return visibleHatchSlot(menuIndex);
            }

            @Override
            public boolean mayPickup(Player player) {
                return isActive() && super.mayPickup(player);
            }
        };
    }

    private boolean visibleHatchSlot(int index) {
        if (opening instanceof Opening.Combined || layout.mapped()) {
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
        var point = ClassicItemLayout.forTier(tier).position(index);
        return new int[] { point.x(), point.y() };
    }

    @Override
    public void broadcastChanges() {
        if (opening.currentLayout()) {
            super.broadcastChanges();
            broadcastModules();
        }
    }

    @Override
    public void broadcastFullState() {
        if (opening.currentLayout()) {
            super.broadcastFullState();
            broadcastModules();
        }
    }

    @Override
    public boolean stillValid(Player player) {
        if (!opening.currentLayout()) {
            return false;
        }
        return switch (opening) {
            case Opening.Single single -> hatch.menuValid(player);
            case Opening.Combined combined -> hatch.hostValid(player) && combined.slots().channels().keySet().stream().allMatch(id -> hatch.menuValid(player, id));
        };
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
        if (opening instanceof Opening.Combined combined && index >= hatchSlots) {
            boolean moved = false;
            for (var segment : combined.slots().channels().values()) {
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
