package com.lw.modularmachine.client.screen;

import com.lw.modularmachine.client.ui.ContainerUiAssembler;
import com.lw.modularmachine.client.ui.UiBlueprint;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.menu.AuxiliaryMenu;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** A reload replaces the visual tree and native children while the original menu keeps its replica. */
public abstract class AuxiliaryScreen<M extends AbstractContainerMenu & AuxiliaryMenu> extends MachineContainerScreen<M> {

    private final UiBounds defaults;
    private final ResourceLocation fallback;

    protected AuxiliaryScreen(M menu, Inventory inventory, Component title, ResourceLocation texture, int height, ResourceLocation fallback) {
        this(menu, inventory, title, texture, 176, height, fallback);
    }

    protected AuxiliaryScreen(M menu, Inventory inventory, Component title, ResourceLocation texture, int width, int height, ResourceLocation fallback) {
        super(menu, inventory, title, texture, height);
        imageWidth = width;
        this.defaults = new UiBounds(0, 0, imageWidth, height);
        this.fallback = fallback;
    }

    protected UiTemplateLoader.Targets targets() {
        return UiTemplateLoader.INSTANCE.targets(menu.templateId(), fallback);
    }

    protected abstract Set<String> controls();

    protected abstract UiBindingValue binding(String key);

    protected Map<String, Action> actions() {
        return Map.of();
    }

    protected abstract void mount(ContainerUiAssembler ui, SlotPlan plan, Map<String, Action> actions);

    protected void mountPlayerSlots(ContainerUiAssembler ui, SlotPlan plan) {
        ui.playerSlots(plan, plan.segments().getLast().end() - 36, 8);
    }

    protected void installed(ContainerUiAssembler ui) {}

    @Override
    protected final void init() {
        var loader = UiTemplateLoader.INSTANCE;
        var keys = new HashSet<>(controls());
        keys.add("player.inventory");
        keys.add("player.hotbar");
        var actions = actions();
        var plan = menu.slotPlan();
        var candidate = loader.assemble(targets(), UiBlueprint.DEFAULT, keys, actions, blueprint -> {
            var ui = new ContainerUiAssembler(blueprint, defaults, new GuiTextures.Atlas(background, 256, 256), width, height, this::binding);
            mountPlayerSlots(ui, plan);
            mount(ui, plan, actions);
            blueprint.decorate().accept(ui.panel());
            // Nothing may move or register a widget until all overrides and decorations are valid.
            menu.positionSlots(ui.root().slotPositions());
            return ui;
        });
        installUi(candidate.root(), candidate.panel().bounds(), loader.generation());
        super.init();
        installed(candidate);
    }

    @Override
    protected void syncUiSlots() {
        if (menu.positionSlots(uiRoot.slotPositions())) {
            cancelSlotGesture();
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        syncUiSlots();
    }

    @Override
    public void removed() {
        super.removed();
        uiRoot = null;
    }
}
