package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.registry.MachineRegistrar;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.neoforge.registries.DeferredHolder;

public final class MachineRecipeRegistries {

    private static final MachineRegistrar.RegistryBuilder<RecipeType<?>> TYPES = MachineRegistrar.REGISTRATE.registry(Registries.RECIPE_TYPE);
    private static final MachineRegistrar.RegistryBuilder<RecipeSerializer<?>> SERIALIZERS = MachineRegistrar.REGISTRATE.registry(Registries.RECIPE_SERIALIZER);
    public static final DeferredHolder<RecipeType<?>, RecipeType<MachineRecipe>> ITEM_TYPE = TYPES
            .entry("machine", () -> new RecipeType<>() {

                @Override
                public String toString() {
                    return MachineRecipe.TYPE_ID;
                }
            });
    public static final DeferredHolder<RecipeSerializer<?>, MachineRecipe.Serializer> ITEM_SERIALIZER = SERIALIZERS
            .entry("machine", MachineRecipe.Serializer::new);

    private MachineRecipeRegistries() {}

    /** Ensures the typed recipe declarations exist before the registrar attaches their registries. */
    public static void prepareRegistration() {
        ResourceLocation expected = ResourceLocation.parse(MachineRecipe.TYPE_ID);
        if (!ITEM_TYPE.getId().equals(expected) || !ITEM_SERIALIZER.getId().equals(expected)) {
            throw new IllegalStateException("Machine recipe type and serializer IDs must match " + MachineRecipe.TYPE_ID);
        }
    }
}
