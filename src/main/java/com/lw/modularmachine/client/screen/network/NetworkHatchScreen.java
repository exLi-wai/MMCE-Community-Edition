package com.lw.modularmachine.client.screen.network;

import com.lw.modularmachine.client.screen.AuxiliaryScreen;
import com.lw.modularmachine.client.screen.InputGroupWidgets;
import com.lw.modularmachine.client.ui.ContainerUiAssembler;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.NativeWidgetElement;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiEvent;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.machine.component.HatchSpec;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.menu.hatch.GroupInputMenu;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.UiBindingPredicate;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.menu.network.NetworkHatchMenu;
import com.lw.modularmachine.network.hatch.NetworkHatchPayloads;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;

import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** A configuration grid and a read-only buffer share the existing network menu and its revision. */
public final class NetworkHatchScreen extends AuxiliaryScreen<NetworkHatchMenu> {

    private static final ResourceLocation INPUT_TEXTURE = ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/interface.png");
    private static final ResourceLocation OUTPUT_TEXTURE = ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/me_output.png");
    private final boolean input;
    private final boolean group;
    private final int rows;
    private List<NativeWidgetElement> widgets = List.of();
    private UiBounds panel;
    private NetworkResourceGrid ghosts;
    private UiBindingPredicate ghostVisible;
    private NetworkHatchAmountScreen amountScreen;
    private NetworkHatchGhostPicker ghostPicker;

    public NetworkHatchScreen(NetworkHatchMenu menu, Inventory inventory, Component title) {
        this(menu, inventory, title, menu.hatch().resources().kind().isInput());
    }

    private NetworkHatchScreen(NetworkHatchMenu menu, Inventory inventory, Component title, boolean input) {
        super(menu, inventory, title, input ? INPUT_TEXTURE : OUTPUT_TEXTURE, input ? 207 : 195, NetworkHatchMenu.DEFAULT_TEMPLATE);
        this.input = input;
        group = input && menu.hatch().resources().configuration().canGroupInput();
        rows = HatchSpec.networkRows(input);
        titleLabelY = 8;
        inventoryLabelY = input ? 112 : 101;
    }

    public static void receive(NetworkHatchPayloads.Status status) {
        var player = Minecraft.getInstance().player;
        if (player != null && player.containerMenu instanceof NetworkHatchMenu menu) {
            menu.acceptStatus(status);
        }
    }

    @Override
    protected Set<String> controls() {
        var ids = new HashSet<>(Set.of("title", "inventory_title", "network.buffer"));
        if (input) {
            ids.addAll(Set.of("network.ghost", "network.amount", "network.status"));
        }
        if (group) {
            ids.add("group");
        }
        return ids;
    }

    @Override
    protected UiBindingValue binding(String key) {
        var status = menu.status();
        return switch (key) {
            case "network.ready" -> new UiBindingValue.BooleanValue(status != null);
            case "network.editable" -> new UiBindingValue.BooleanValue(editable());
            case "network.mode" -> new UiBindingValue.TextValue(input ? "INPUT" : "OUTPUT");
            case "network.resource" -> new UiBindingValue.TextValue(menu.hatch().resources().kind().resource().name());
            case "network.slot_count" -> new UiBindingValue.LongValue(rows);
            case "network.online" -> status == null ? UiBindingValue.EMPTY : new UiBindingValue.BooleanValue(status.snapshot().active());
            case "network.supported" -> status == null ? UiBindingValue.EMPTY : new UiBindingValue.BooleanValue(status.snapshot().supported());
            case "network.configured_count" -> status == null ? UiBindingValue.EMPTY : new UiBindingValue.LongValue(
                    status.snapshot().rows().stream().filter(row -> row.configured() != null).count());
            default -> UiBindingValue.EMPTY;
        };
    }

    private boolean editable() {
        return input && menu.status() != null && menu.status().editable();
    }

    private boolean configured(int slot) {
        return menu.status() != null && menu.status().snapshot().rows().get(slot).configured() != null;
    }

    @Override
    protected Map<String, Action> actions() {
        if (!input) {
            return Map.of();
        }
        var actions = new HashMap<String, Action>();
        for (int i = 0; i < rows; i++) {
            int slot = i;
            actions.put("network.amount_" + slot, new Action(() -> editable() && configured(slot), () -> openAmount(slot)));
            actions.put("network.clear_" + slot, new Action(() -> editable() && configured(slot), () -> menu.request(NetworkHatchPayloads.Operation.CLEAR, slot, 0)));
            actions.put("network.mark_" + slot, new Action(() -> editable() && !menu.getCarried().isEmpty(), () -> mark(slot)));
        }
        if (group) {
            actions.put("group.open", new Action(() -> minecraft.gameMode != null && minecraft.player != null && !minecraft.player.isSpectator(),
                    () -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId, GroupInputMenu.OPEN_BUTTON)));
        }
        return actions;
    }

    @Override
    protected void mountPlayerSlots(ContainerUiAssembler ui, SlotPlan plan) {
        // The input atlas leaves two more pixels below the hotbar than the output atlas.
        int y = ui.panel().bounds().height() - (input ? 85 : 83);
        ui.grid("player.inventory", new UiBounds(7, y, 162, 54), plan, 0, 9);
        ui.grid("player.hotbar", new UiBounds(7, y + 58, 162, 18), plan, 27, 9);
    }

    @Override
    protected void mount(ContainerUiAssembler ui, SlotPlan plan, Map<String, Action> actions) {
        var window = ui.panel().bounds();
        ui.draw("title", new UiBounds(titleLabelX, titleLabelY, 160, 10), UiLayer.FOREGROUND,
                c -> c.graphics().drawString(font, title, 0, 0, 0x404040, false));
        ui.draw("inventory_title", new UiBounds(inventoryLabelX, inventoryLabelY, 160, 10), UiLayer.FOREGROUND,
                c -> c.graphics().drawString(font, playerInventoryTitle, 0, 0, 0x404040, false));
        new NetworkResourceGrid(ui, "network.buffer", new UiBounds(7, input ? 70 : 23, 162, input ? 18 : 72), menu, rows, null);
        if (!input) {
            return;
        }
        var ghosts = new NetworkResourceGrid(ui, "network.ghost", new UiBounds(7, 52, 162, 18), menu, rows, this::editGhost);
        mountGears(ui, ghosts.bounds(), actions);
        if (group) {
            var rule = ui.rule("group");
            var area = rule.bounds() == null ? new UiBounds(window.width(), 4, 40, 20) : ui.reserve("group", null);
            var button = InputGroupWidgets.entry(menu.containerId, 0, 0);
            button.setSize(area.width(), area.height());
            ui.panel().add(new NativeWidgetElement(rule.layerOr(UiLayer.BEHIND_SLOTS), area, button, () -> true).visibleWhen(rule.visible()));
            if (area.x() >= window.width()) {
                var rect = area.move(window.x(), window.y()).rectangle();
                ui.root().exclude(() -> rule.visible().test(this::binding) ? rect : null);
            }
        }
        ui.draw("network.status", new UiBounds(8, 97, 160, 10), UiLayer.FOREGROUND, c -> {
            var status = menu.status();
            if (status != null) {
                String key = !status.snapshot().supported() ? "unsupported" : status.snapshot().active() ? "online" : "offline";
                c.graphics().drawString(font, Component.translatable("menu.mmcece.network." + key), 0, 0, 0x404040, false);
            }
        });
        // EMI paints its picker in Render.Post above the viewer. This shield owns both modal input paths.
        var screen = new UiBounds(-window.x(), -window.y(), width, height);
        ui.panel().add(new CustomDrawElement(UiLayer.OVERLAY, screen, c -> {}, (event, source, host) -> modalInput(event))
                .visibleWhen(source -> amountScreen != null || ghostPicker != null).modalOnly());
        ui.root().exclude(() -> ghostPicker == null ? null : ghostPicker.bounds());
    }

    private void mountGears(ContainerUiAssembler ui, UiBounds ghosts, Map<String, Action> actions) {
        var ghostRule = ui.rule("network.ghost");
        var rule = ui.rule("network.amount");
        var above = new UiBounds(ghosts.x(), ghosts.y() - 18, 162, 18);
        var fallback = above.y() >= 0 && above.x() + above.width() <= ui.panel().bounds().width() && ui.available(above) ? above : new UiBounds(7, 34, 162, 18);
        var area = ui.reserve("network.amount", fallback);
        var cells = NetworkResourceGrid.cells(area, rule.columns(), rows);
        for (int index = 0; index < rows; index++) {
            int slot = index;
            var action = actions.get("network.amount_" + slot);
            var cell = cells.cellBounds(slot);
            var bounds = new UiBounds(area.x() + cell.left(), area.y() + cell.top(), 16, 16);
            var gear = NetworkHatchAmountWidgets.gear(0, 0, action::invoke);
            ui.panel().add(new NativeWidgetElement(rule.layerOr(UiLayer.BEHIND_SLOTS), bounds, gear, action.enabled())
                    .visibleWhen(source -> configured(slot) && ghostRule.visible().test(source) && rule.visible().test(source)));
        }
    }

    @Override
    protected void installed(ContainerUiAssembler ui) {
        closeGhostPicker();
        panel = ui.panel().bounds();
        ghosts = ui.panel().children().stream().filter(NetworkResourceGrid.class::isInstance).map(NetworkResourceGrid.class::cast)
                .filter(NetworkResourceGrid::configuration).findFirst().orElse(null);
        ghostVisible = ui.rule("network.ghost").visible();
        widgets = ui.panel().children().stream().filter(NativeWidgetElement.class::isInstance).map(NativeWidgetElement.class::cast).toList();
        for (var widget : widgets) {
            addWidget(widget.widget());
        }
        syncWidgets();
        if (amountScreen != null) {
            amountScreen.init(minecraft, width, height);
            amountScreen.tick();
        }
    }

    private void syncWidgets() {
        for (var element : widgets) {
            element.sync(panel, this::binding);
            var widget = element.widget();
            if ((!widget.visible || !widget.active) && getFocused() == widget) {
                setFocused(null);
            }
        }
    }

    @Override
    protected void syncUiSlots() {
        super.syncUiSlots();
        syncWidgets();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (amountScreen != null) {
            amountScreen.tick();
        }
        if (ghostPicker != null && !ghostPicker.current()) {
            closeGhostPicker();
        }
    }

    private void openAmount(int slot) {
        if (editable() && configured(slot) && amountScreen == null && ghostPicker == null) {
            cancelSlotGesture();
            amountScreen = new NetworkHatchAmountScreen(menu, slot, () -> amountScreen = null);
            amountScreen.init(minecraft, width, height);
        }
    }

    private boolean editGhost(int slot, UiEvent event) {
        if (event.kind() == UiEvent.Kind.SCROLL && event.dy() != 0 && editable() && configured(slot)) {
            openAmount(slot);
            return true;
        }
        if (event.kind() != UiEvent.Kind.PRESS || event.code() != 0 && event.code() != 1) {
            return false;
        }
        if (editable()) {
            if (event.code() == 1) {
                menu.request(NetworkHatchPayloads.Operation.CLEAR, slot, 0);
            } else if (!menu.getCarried().isEmpty()) {
                mark(slot);
            }
        }
        return true;
    }

    private void mark(int slot) {
        int target = Math.max(1, menu.status().snapshot().rows().get(slot).target());
        menu.request(NetworkHatchPayloads.Operation.SELECT_CARRIED, slot, target);
    }

    // Both grids are direct children of the absolute panel. Keep the installed grid, never a cached screen rectangle.
    private boolean hasGhostGrid() {
        refreshLayout();
        return uiRoot != null && ghosts != null && amountScreen == null && ghostVisible.test(this::binding);
    }

    public boolean canAcceptGhosts() {
        return ghostRowEditable() && ghostPicker == null && minecraft.screen == this;
    }

    private boolean ghostRowEditable() {
        return hasGhostGrid() && editable() && minecraft.player != null && minecraft.player.containerMenu == menu;
    }

    public Rect2i ghostArea(int slot) {
        if (!hasGhostGrid() || slot < 0 || slot >= rows) {
            return new Rect2i(0, 0, 0, 0);
        }
        var cell = ghosts.cell(slot);
        return new Rect2i(leftPos + ghosts.bounds().x() + cell.left(), topPos + ghosts.bounds().y() + cell.top(), cell.width(), cell.height());
    }

    public int ghostSlotAt(int mouseX, int mouseY) {
        if (!hasGhostGrid() || ghostPicker != null) {
            return -1;
        }
        return ghosts.indexAt(mouseX - leftPos - ghosts.bounds().x(), mouseY - topPos - ghosts.bounds().y());
    }

    public void acceptGhost(int slot, NetworkHatchResource resource, UUID session, long revision) {
        if (canAcceptGhosts() && slot >= 0 && slot < rows && isGhostEditCurrent(session, revision) && resource.kind() == menu.status().snapshot().resource()) {
            menu.requestGhost(slot, resource, session, revision);
        }
    }

    boolean isGhostEditCurrent(UUID session, long revision) {
        return ghostRowEditable() && session.equals(menu.status().session()) && revision == menu.status().snapshot().configRevision();
    }

    public void chooseGhost(int slot, List<NetworkHatchResource> candidates, UUID session, long revision) {
        if (!canAcceptGhosts() || slot < 0 || slot >= rows || !isGhostEditCurrent(session, revision) || candidates.isEmpty()) {
            return;
        }
        if (candidates.size() == 1) {
            acceptGhost(slot, candidates.getFirst(), session, revision);
        } else {
            cancelSlotGesture();
            ghostPicker = new NetworkHatchGhostPicker(this, slot, candidates, session, revision);
        }
    }

    public boolean hasGhostPicker() {
        return ghostPicker != null;
    }

    public boolean isOverGhostPicker(int x, int y) {
        return ghostPicker != null && ghostPicker.contains(x, y);
    }

    public void renderGhostPicker(GuiGraphics graphics, int mouseX, int mouseY) {
        if (ghostPicker != null) {
            ghostPicker.render(graphics, mouseX, mouseY);
        }
    }

    void closeGhostPicker() {
        ghostPicker = null;
    }

    @Override
    public void removed() {
        closeGhostPicker();
        amountScreen = null;
        super.removed();
    }

    @Override
    public void onClose() {
        if (hasGhostPicker()) {
            closeGhostPicker();
        } else if (amountScreen != null) {
            amountScreen.onClose();
        } else {
            super.onClose();
        }
    }

    private boolean modalInput(UiEvent event) {
        double x = event.x(), y = event.y();
        int code = event.code();
        if (ghostPicker != null) {
            switch (event.kind()) {
                case PRESS -> ghostPicker.mouseClicked(x, y, code);
                case RELEASE -> ghostPicker.mouseReleased(x, y, code);
                case DRAG -> ghostPicker.mouseDragged(x, y, code, event.dx(), event.dy());
                case SCROLL -> ghostPicker.mouseScrolled(x, y, event.dx(), event.dy());
                case KEY_PRESS -> {
                    if (code == GLFW.GLFW_KEY_ESCAPE) {
                        closeGhostPicker();
                    }
                }
                default -> {}
            }
        } else if (amountScreen != null) {
            switch (event.kind()) {
                case PRESS -> amountScreen.mouseClicked(x, y, code);
                case RELEASE -> amountScreen.mouseReleased(x, y, code);
                case DRAG -> amountScreen.mouseDragged(x, y, code, event.dx(), event.dy());
                case SCROLL -> amountScreen.mouseScrolled(x, y, event.dx(), event.dy());
                case KEY_PRESS -> amountScreen.keyPressed(code, event.scanCode(), event.modifiers());
                case KEY_RELEASE -> amountScreen.keyReleased(code, event.scanCode(), event.modifiers());
                case CHAR -> amountScreen.charTyped((char) code, event.modifiers());
            }
        }
        return true;
    }

    @Override
    public List<Rect2i> uiExclusionAreas() {
        refreshLayout();
        return amountScreen == null ? super.uiExclusionAreas() : List.of(amountScreen.area());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        refreshLayout();
        if (amountScreen != null) {
            amountScreen.render(graphics, mouseX, mouseY, partialTick);
        } else {
            super.render(graphics, mouseX, mouseY, partialTick);
        }
    }
}
