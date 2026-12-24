package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import com.lw.modularmachine.machine.recipe.RecipeDeclarationSnapshots;
import com.lw.modularmachine.machine.recipe.RecipeScriptCallbacks;

import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;

import dev.latvian.mods.rhino.ContextFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class KubeJSAdapterPreparationTest {

    @AfterEach
    void reset() {
        RecipeScriptCallbacks.reset();
    }

    @Test
    void rhinoCheckMethodsCaptureFinalImportIdentityAndImmutableBindings() {
        RecipeScriptCallbacks.beginAdapters();
        var owner = new KubeJSRecipeAdapterRegistration(RegistryAccess.EMPTY);
        var context = new ContextFactory().enter();
        var scope = context.initStandardObjects();
        context.addToScope(scope, "event", owner);
        context.evaluateString(scope, """
                event.create('test:machine', 'minecraft:furnace')
                  .addPreCheckHandler(e => e.setParallelism(2))
                  .addPostCheckHandler(e => e.setCanceled(true))
                  .addCheckHandler(e => e.setParallelism(1))
                  .addPreTickHandler(e => e.preventProgressing('pause'))
                  .addFactoryPreTickHandler(e => e.preventProgressing('factory pause'))
                  .setImportId('熔炼 导入').build()
                """, "adapter-preparation", 1, null);
        owner.seal();
        var settings = owner.snapshot().get(ResourceLocation.parse("test:machine")).getFirst();
        assertEquals("熔炼 导入", settings.id());
        var bindings = settings.customization().preparationHandlers();
        assertEquals(
                List.of(
                        RecipePreparationEvents.Type.PRE_CHECK,
                        RecipePreparationEvents.Type.POST_CHECK,
                        RecipePreparationEvents.Type.PRE_CHECK,
                        RecipePreparationEvents.Type.POST_CHECK,
                        RecipePreparationEvents.Type.PRE_TICK,
                        RecipePreparationEvents.Type.PRE_TICK),
                bindings.stream().map(binding -> binding.type()).toList());
        assertTrue(bindings.getLast().factoryOnly());
        assertFalse(bindings.getFirst().factoryOnly());
        assertEquals(
                bindings,
                RecipeDeclarationSnapshots.adapterSettings(settings, RegistryAccess.EMPTY).customization()
                        .preparationHandlers());
        assertThrows(UnsupportedOperationException.class, () -> bindings.clear());
    }

    @Test
    void chemicalOverflowFlagSurvivesRowEditsAndCapture() {
        var owner = new KubeJSRecipeAdapterRegistration(RegistryAccess.EMPTY);
        var builder = owner.create("test:machine", "minecraft:furnace");
        builder.addChemicalOutput("test:chemical", 10).setIgnoreOutputCheck(true).setChance(0.5).setTag("output").build();
        owner.seal();
        var row = owner.snapshot().get(ResourceLocation.parse("test:machine")).getFirst().customization().chemicalOutputs()
                .getFirst();
        assertTrue(row.ignoreOutputCheck());
        assertEquals("output", row.selector());
        assertEquals(0.5, row.chance());
        assertThrows(IllegalStateException.class, () -> builder.addPreCheckHandler(e -> {}));
    }

    @Test
    void perTickAndTriggeredOverflowRejectWithoutPublishingADeclaration() {
        var owner = new KubeJSRecipeAdapterRegistration(RegistryAccess.EMPTY);
        owner.create("test:machine", "minecraft:furnace").setImportId("before").build();
        var perTick = owner.create("test:machine", "minecraft:furnace").addChemicalPerTickOutput("test:chemical", 1)
                .setIgnoreOutputCheck(true);
        perTick.setImportId("bad_tick").build();
        assertThrows(IllegalStateException.class, perTick::build);
        owner.create("test:machine", "minecraft:furnace").setImportId("bad_trigger").addChemicalOutput("test:chemical", 1)
                .setIgnoreOutputCheck(true).setTriggerTime(2).build();
        owner.create("test:machine", "minecraft:furnace").setImportId("after").build();
        owner.seal();

        assertEquals(
                List.of("before", "after"),
                owner.snapshot().get(ResourceLocation.parse("test:machine")).stream().map(settings -> settings.id()).toList());
        assertThrows(IllegalStateException.class, () -> owner.create("test:machine", "minecraft:furnace"));
    }

    @Test
    void rhinoRejectsLossyProbabilityTextBeforeAdapterPublication() {
        var context = new ContextFactory().enter();
        var scope = context.initStandardObjects();
        for (String invalid : List.of("1.00000000000000001", "-1e-400", "1e-400", "0.49999999999999999")) {
            var owner = new KubeJSRecipeAdapterRegistration(RegistryAccess.EMPTY);
            var builder = owner.create("test:machine", "minecraft:furnace").addChemicalOutput("test:chemical", 10);
            context.addToScope(scope, "adapter", builder);
            context.evaluateString(scope, "adapter.setChance('" + invalid + "').build()", "adapter-precision", 1, null);
            owner.seal();
            assertTrue(owner.snapshot().isEmpty(), invalid);
        }
        var primer = KubeJSIngredientArrayBuilder.newBuilder().addIngredient("test:gas", 1);
        context.addToScope(scope, "group", primer);
        assertThrows(
                RuntimeException.class,
                () -> context.evaluateString(scope, "group.setChance('1e-400')", "ingredient-precision", 1, null));
        context.evaluateString(scope, "group.setChance('0.1000')", "ingredient-precision", 1, null);
        assertEquals(0.1, primer.snapshot(RegistryAccess.EMPTY).alternatives().getFirst().chance());
    }
}
