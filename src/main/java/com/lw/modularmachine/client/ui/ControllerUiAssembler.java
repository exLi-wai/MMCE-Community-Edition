package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.client.ui.template.UiControls;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.menu.PlayerInventorySlots;
import com.lw.modularmachine.menu.controller.ControllerMenu;
import com.lw.modularmachine.menu.controller.FactoryControllerMenu;
import com.lw.modularmachine.menu.controller.FactoryMenuModules;
import com.lw.modularmachine.menu.controller.MachineControllerMenu;
import com.lw.modularmachine.menu.controller.ParallelControllerMenu;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.resources.ResourceLocation;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** A candidate owns all its widgets until the complete template and slot map have been validated. */
public final class ControllerUiAssembler extends ContainerUiAssembler {

    public enum Layout {

        MACHINE(MachineControllerMenu.DEFAULT_TEMPLATE, "guicontroller_large", 176, 213, 8, 151),
        FACTORY(FactoryControllerMenu.DEFAULT_TEMPLATE, "guifactory", 280, 213, 112, 255),
        PARALLEL(ParallelControllerMenu.DEFAULT_TEMPLATE, "numeric_input", 176, 166, 8, 0);

        private final ResourceLocation fallback;
        private final GuiTextures.Atlas atlas;
        private final UiBounds window;
        private final int playerX, blueprintX;

        Layout(ResourceLocation fallback, String texture, int width, int height, int playerX, int blueprintX) {
            this.fallback = fallback;
            this.window = new UiBounds(0, 0, width, height);
            this.playerX = playerX;
            this.blueprintX = blueprintX;
            var id = ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/" + texture + ".png");
            atlas = width > 256 ? new GuiTextures.Atlas(id, width, height) : new GuiTextures.Atlas(id, 256, 256);
        }
    }

    private UiControls controls;

    public static ControllerUiAssembler assemble(ControllerMenu menu, Layout layout, int width, int height, UiBindingSource bindings,
                                                 Set<String> overrides, Map<String, UiControls.Action> actions, Consumer<ControllerUiAssembler> mount) {
        var loader = UiTemplateLoader.INSTANCE;
        var targets = loader.targets(menu.templateId(), layout.fallback);
        var keys = new HashSet<>(overrides);
        keys.add("player.inventory");
        keys.add("player.hotbar");
        if (layout.blueprintX != 0) {
            keys.add("blueprint");
        }
        return loader.assemble(targets, UiBlueprint.DEFAULT, keys, actions, blueprint -> {
            var candidate = new ControllerUiAssembler(layout, width, height, bindings, blueprint);
            mount.accept(candidate);
            blueprint.decorate().accept(candidate.panel());
            candidate.controls = new UiControls(candidate.panel(), blueprint.style(), actions);
            // Last operation in the transaction. No rejected candidate can move slots or register native widgets.
            menu.positionSlots(candidate.root().slotPositions());
            return candidate;
        });
    }

    private ControllerUiAssembler(Layout layout, int width, int height, UiBindingSource bindings, UiBlueprint blueprint) {
        super(blueprint, layout.window, layout.atlas, width, height, bindings);
        var plan = layout.blueprintX == 0 ? PlayerInventorySlots.PLAYER_ONLY : FactoryMenuModules.SLOTS;
        playerSlots(plan, 0, layout.playerX);
        if (layout.blueprintX != 0) {
            grid("blueprint", new UiBounds(layout.blueprintX - 1, 7, 18, 18), plan, 36, 1);
        }
    }

    public UiControls controls() {
        return controls;
    }
}
