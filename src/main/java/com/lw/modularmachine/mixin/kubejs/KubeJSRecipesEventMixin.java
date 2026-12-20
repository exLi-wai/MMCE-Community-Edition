package com.lw.modularmachine.mixin.kubejs;

import com.google.common.collect.Maps;
import com.lw.modularmachine.integration.kubejs.recipe.MachineItemRecipeKubeJSSources;
import com.lw.modularmachine.machine.recipe.MachineRecipeRegistries;
import dev.latvian.mods.kubejs.recipe.RecipeTypeFunction;
import dev.latvian.mods.kubejs.recipe.RecipesKubeEvent;
import java.util.Map;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Bridges KubeJS recipe visibility and the registration window.
 */
@Mixin(value = RecipesKubeEvent.class, remap = false)
public abstract class KubeJSRecipesEventMixin implements MachineItemRecipeKubeJSSources.RecipeEvent {

  @Unique
  private final MachineItemRecipeKubeJSSources.Registration MMCECE$registration = new MachineItemRecipeKubeJSSources.Registration();

  @Override
  public MachineItemRecipeKubeJSSources.Registration MMCECE$registration() {
    return MMCECE$registration;
  }

  @Inject(method = "applyChanges", at = @At("HEAD"))
  private void MMCECE$closeRegistration(CallbackInfo callback) {
    MMCECE$registration.finish();
  }

  @Inject(method = "getRecipes", at = @At("RETURN"), cancellable = true)
  private void MMCECE$filterScriptRecipeFunctions(CallbackInfoReturnable<Map<String, Object>> callback) {
    callback.setReturnValue(
        Maps.filterValues(
            callback.getReturnValue(),
            function -> !(function instanceof RecipeTypeFunction recipe)
                || !recipe.serializerKey.location().equals(MachineRecipeRegistries.ITEM_SERIALIZER.getId())));
  }

}
