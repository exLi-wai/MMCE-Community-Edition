package com.lw.modularmachine.client.ui;

import com.lw.modularmachine.api.client.controller.ControllerUi;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.menu.controller.ControllerMenu;
import com.lw.modularmachine.menu.module.UiBindingSource;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class ControllerUiAssemblerTest {

    private static final ResourceLocation ID = ResourceLocation.parse("mmcece:machine_controller");

    @AfterEach
    void clearTemplates() {
        UiTemplateLoader.INSTANCE.reload(Map.of());
    }

    private static ControllerUiAssembler assemble(Map<String, Action> actions) {
        var menu = mock(ControllerMenu.class);
        when(menu.templateId()).thenReturn(ID);
        return ControllerUiAssembler.assemble(menu, ControllerUiAssembler.Layout.MACHINE, 400, 300, UiBindingSource.EMPTY, Set.of(), actions, ignored -> {});
    }

    @Test
    void defaultControllerLayoutKeepsLegacyWindowAndAllPhysicalSlots() {
        var screen = assemble(Map.of());
        assertEquals(new UiBounds(112, 43, 176, 213), screen.panel().bounds());
        assertEquals(37, screen.root().slotPositions().size());
        assertEquals(new com.lw.modularmachine.menu.PlayerInventorySlots.Position(8, 131), screen.root().slotPositions().get(0));
        assertEquals(new com.lw.modularmachine.menu.PlayerInventorySlots.Position(151, 8), screen.root().slotPositions().get(36));
    }

    @Test
    void templateMovesBlueprintAndPlayerSlotsWithoutChangingPhysicalIndices() {
        UiTemplateLoader.INSTANCE.reload(Map.of(ID, """
                {"window":{"width":220,"height":240},
                 "rules":[
                   {"id":"blueprint","x":191,"y":9,"width":18,"height":18},
                   {"id":"player.inventory","x":29,"y":142,"width":162,"height":54},
                   {"id":"player.hotbar","x":29,"y":200,"width":162,"height":18}]}
                """));
        var screen = assemble(Map.of());
        assertEquals(new UiBounds(90, 30, 220, 240), screen.panel().bounds());
        assertEquals(new com.lw.modularmachine.menu.PlayerInventorySlots.Position(30, 143), screen.root().slotPositions().get(0));
        assertEquals(new com.lw.modularmachine.menu.PlayerInventorySlots.Position(192, 10), screen.root().slotPositions().get(36));
        assertEquals(37, screen.root().slotPositions().size());
    }

    @Test
    void controllerUiCommandsAreMountedClearedAndRespectActionEnablement() {
        var calls = new AtomicInteger();
        var screen = assemble(Map.of("controller.submit", new Action(() -> calls.get() == 0, calls::incrementAndGet)));
        var ui = new ControllerUi();
        ui.text("FOREGROUND", 10, 10, 60, 12, "{controller.ready}");
        ui.tooltip("OVERLAY", 10, 10, 60, 12, "tooltip");
        ui.button("OVERLAY", 10, 30, 60, 16, "Submit", "controller.submit");
        screen.controls().update(ui);
        assertTrue(screen.root().layout().stream().anyMatch(p -> p.element() instanceof BoundLabelElement));
        var panel = screen.panel().bounds();
        assertTrue(screen.root().dispatch(UiEvent.mouse(UiEvent.Kind.PRESS, panel.x() + 12, panel.y() + 32, 0, 0, 0)));
        assertEquals(1, calls.get());
        assertTrue(screen.root().dispatch(UiEvent.mouse(UiEvent.Kind.PRESS, panel.x() + 12, panel.y() + 32, 0, 0, 0)));
        assertEquals(1, calls.get());
        screen.controls().clear();
        assertFalse(screen.root().layout().stream().anyMatch(p -> p.element() instanceof BoundLabelElement));
    }
}
