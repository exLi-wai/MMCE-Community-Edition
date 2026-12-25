package com.lw.modularmachine.menu.module;

import com.lw.modularmachine.api.client.controller.ControllerUi;
import com.lw.modularmachine.menu.controller.FactoryMenuModules;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FactoryModuleUiTest {

    @Test
    void factoryManifestHasAnIndependentThreadProvider() {
        var view = FactoryMenuModules.view();
        assertEquals(1, view.descriptors().size());
        assertEquals("thread_editor", view.descriptors().getFirst().instanceId());
        assertEquals(UiBindingValue.EMPTY, view.get("thread_editor.editable"));
    }

    @Test
    void controlledDeclarationsKeepTextLayerAndElementBudgets() {
        var ui = new ControllerUi();
        ui.text("FOREGROUND", 0, 0, 20, 10, "{factory.state}");
        ui.progress("BEHIND_SLOTS", 0, 10, 20, 4, "factory.ratio", "LEFT_TO_RIGHT", 0xFFFFFFFF);
        ui.button("OVERLAY", 0, 14, 20, 10, "Apply", "factory.apply");
        assertEquals(3, ui.commands().size());
        assertThrows(IllegalArgumentException.class, () -> ui.text("BAD", 0, 0, 1, 1, "x"));
        assertThrows(IllegalArgumentException.class, () -> ui.text("FOREGROUND", 0, 0, 1, 1, "{"));
    }
}
