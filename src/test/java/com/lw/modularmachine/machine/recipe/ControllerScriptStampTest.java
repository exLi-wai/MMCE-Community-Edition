package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.controller.script.ControllerScriptState;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

class ControllerScriptStampTest {

    @Test
    void displayWritesKeepOnlyTheModifierProofAndRestoreRevokesBoth() {
        var initial = ControllerScriptState.empty();
        var display = initial.with("{\"count\":1}", Map.of());
        assertSame(initial.stamp(false), display.stamp(false));
        assertNotSame(initial.stamp(true), display.stamp(true));
        assertSame(display, display.with(display.snapshot().customData(), Map.of()));
        var rule = new RecipeModifier(
                RecipeModifier.Target.DURATION,
                RecipeModifier.Io.INPUT,
                RecipeModifier.Operation.ADD,
                1,
                false);
        var modified = display.with("{}", Map.of(ResourceLocation.parse("test:rule"), rule));
        var cleared = modified.cleared();
        assertNotSame(initial.stamp(false), modified.stamp(false));
        assertNotSame(initial.stamp(false), cleared.stamp(false));
        assertNotSame(modified.stamp(false), cleared.stamp(false));
        var restored = ControllerScriptState.load(cleared.save());
        assertNotSame(cleared.stamp(false), restored.stamp(false));
        assertNotSame(cleared.stamp(true), restored.stamp(true));
    }
}
