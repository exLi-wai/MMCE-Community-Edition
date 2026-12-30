package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.registry.MMDefinition.Entry;
import com.lw.modularmachine.registry.MachineRegistrar;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;

public final class MachineRecipeRegistries {

    private static final MachineRegistrar.RegistryBuilder<RecipeType<?>> TYPES = MachineRegistrar.REGISTRATE.registry(Registries.RECIPE_TYPE);
    private static final MachineRegistrar.RegistryBuilder<RecipeSerializer<?>> SERIALIZERS = MachineRegistrar.REGISTRATE.registry(Registries.RECIPE_SERIALIZER);
    public static final Entry<RecipeType<?>, RecipeType<MachineRecipe>> ITEM_TYPE = TYPES
            .<RecipeType<MachineRecipe>>entry("machine", () -> new RecipeType<MachineRecipe>() {

                @Override
                public String toString() {
                    return MachineRecipe.TYPE_ID;
                }
            }).register();
    public static final Entry<RecipeSerializer<?>, MachineRecipe.Serializer> ITEM_SERIALIZER = SERIALIZERS
            .entry("machine", MachineRecipe.Serializer::new).register();

    private MachineRecipeRegistries() {}

    /** Ensures the typed recipe declarations exist before the registrar attaches their registries. */
    public static void prepareRegistration() {
        ResourceLocation expected = ResourceLocation.parse(MachineRecipe.TYPE_ID);
        if (!ITEM_TYPE.id().equals(expected) || !ITEM_SERIALIZER.id().equals(expected)) {
            throw new IllegalStateException("Machine recipe type and serializer IDs must match " + MachineRecipe.TYPE_ID);
        }
    }
}
