package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.EmberRecipeData;
import com.lw.modularmachine.api.recipe.LaserRecipeData;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.buffered.BufferedRecipeResources;

import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class BufferedRecipeSearchRegistrationTest {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("test:buffered");
    private static RegistryAccess registries;

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    private static List<RecipeResources.Entry<?>> searchOrder() {
        return List.of(
                new RecipeResources.Entry<>(LIFE_ESSENCE, new BufferedAmountRecipeData(1, 0)),
                new RecipeResources.Entry<>(LASER, new LaserRecipeData(2)),
                new RecipeResources.Entry<>(EMBER, new EmberRecipeData(3)),
                new RecipeResources.Entry<>(MANA, new BufferedAmountRecipeData(4, 0)),
                new RecipeResources.Entry<>(AURA, new BufferedAmountRecipeData(5, 0)),
                new RecipeResources.Entry<>(HEAT, new BufferedAmountRecipeData(6, 0)));
    }

    private static <D> MachineRecipe definition(RecipeResources.Entry<D> declaration) {
        var builder = MachineRecipeBuilder.create(declaration.type().id(), MACHINE, 10);
        return MachineRecipeCompiler.compile(builder.setResource(declaration.type(), declaration.data())
                .itemOutput(new ItemStack(Items.BRICK), 1).build(registries));
    }

    private static RecipeCatalog catalog(List<RecipeResources.Entry<?>> entries) {
        var candidates = new ArrayList<RecipeCandidate<ItemResourceKey>>();
        var definitions = new LinkedHashMap<String, MachineRecipe>();
        for (var entry : entries) {
            var id = entry.type().id();
            var definition = definition(entry);
            definitions.put(id.toString(), definition);
            candidates.add(definition.compile(id, registries));
        }
        return RecipeCatalog.fromDefinitions(MACHINE, candidates, definitions, () -> true, null, List.of(), registries);
    }

    @Test
    void eachSearchRejectsItsOwnMissingBufferAndDoesNotClaimUnrelatedInputs() {
        assertSame(LIFE_ESSENCE, BufferedRecipeResources.LIFE_ESSENCE.type());
        assertSame(LASER, BufferedRecipeResources.LASER.type());
        assertSame(EMBER, BufferedRecipeResources.EMBER.type());
        assertSame(MANA, BufferedRecipeResources.MANA.type());
        assertSame(AURA, BufferedRecipeResources.AURA.type());
        assertSame(HEAT, BufferedRecipeResources.HEAT.type());
        var entries = searchOrder();
        var ticket = mock(RecipeExecutionTicket.class);
        for (var entry : entries) {
            var catalog = catalog(List.of(entry));
            var suite = RecipeSearchResourceRegistry.compile(catalog);
            var id = entry.type().id().toString();
            assertEquals(List.of(0), suite.byRecipe().get(id), id);
            assertEquals(1, suite.strategies().size(), id);
            var capture = suite.strategies().getFirst().capture(ticket, new RecipeSearchResources(catalog));
            try (var plan = capture.planInput(id, catalog.definition(id))) {
                assertEquals(RecipeResourcePlanning.Status.PENDING, plan.advance(0).status(), id);
                assertEquals(RecipeResourcePlanning.Status.REJECTED, plan.advance(128).status(), id);
            }
            for (var other : entries) {
                if (other != entry) {
                    try (var plan = capture.planInput(other.type().id().toString(), definition(other))) {
                        assertEquals(RecipeResourcePlanning.Status.READY, plan.advance(128).status(), id);
                    }
                }
            }
        }
    }

    @Test
    void searchMaskUsesRegistrationOrderAndFirstCatalogClosesRegistration() {
        var entries = searchOrder();
        var suite = RecipeSearchResourceRegistry.compile(catalog(entries.reversed()));
        assertEquals(entries.size(), suite.strategies().size());
        for (int index = 0; index < entries.size(); index++) {
            var id = entries.get(index).type().id().toString();
            assertEquals(List.of(index), suite.byRecipe().get(id), id);
        }
        assertThrows(IllegalStateException.class, () -> RecipeSearchResourceRegistry.register(MANA, BufferedRecipeResources.MANA::search));
    }

    @Test
    void validationUsesExecutionOrderAndReportsTheFirstMissingDependency() {
        var entries = new ArrayList<RecipeResources.Entry<?>>(searchOrder().reversed());
        var dependencies = List.of("mekanism", "embers", "botania", "mekanism", "naturesaura", "neovitae");
        int index = 0;
        for (var type : List.of(LASER, EMBER, MANA, HEAT, AURA, LIFE_ESSENCE)) {
            var resources = new RecipeResources(entries);
            var failure = assertThrows(IllegalArgumentException.class,
                    () -> RecipeResourceExecutionRegistry.validateDefinition(MACHINE, resources, registries));
            assertEquals(type.id() + " requires " + dependencies.get(index++), failure.getCause().getMessage());
            assertTrue(entries.removeIf(entry -> entry.type() == type));
        }
        assertTrue(entries.isEmpty());
    }
}
