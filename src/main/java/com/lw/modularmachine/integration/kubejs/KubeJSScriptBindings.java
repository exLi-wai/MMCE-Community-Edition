package com.lw.modularmachine.integration.kubejs;

import com.lw.modularmachine.api.client.controller.ControllerClientEvents;
import com.lw.modularmachine.api.client.controller.ControllerUi;
import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.controller.ControllerOwnership;
import com.lw.modularmachine.api.controller.ControllerOwnershipApi;
import com.lw.modularmachine.api.controller.ControllerPatternQuery;
import com.lw.modularmachine.api.controller.ControllerPatternSnapshot;
import com.lw.modularmachine.api.controller.ControllerQueryApi;
import com.lw.modularmachine.api.controller.ControllerScriptData;
import com.lw.modularmachine.api.controller.ControllerScriptDataApi;
import com.lw.modularmachine.api.controller.ControllerSnapshot;
import com.lw.modularmachine.api.controller.MachineEvents;
import com.lw.modularmachine.api.controller.MachineRegistry;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.RecipeCommandActions;
import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import com.lw.modularmachine.api.recipe.RecipeRunState;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.structure.StructureBlockCheck;
import com.lw.modularmachine.api.upgrade.DynamicUpgrades;
import com.lw.modularmachine.api.upgrade.UpgradeBusData;
import com.lw.modularmachine.api.upgrade.UpgradeDescriptions;
import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeEvents;
import com.lw.modularmachine.api.upgrade.UpgradeItemData;
import com.lw.modularmachine.api.upgrade.UpgradeModifierRule;
import com.lw.modularmachine.api.upgrade.UpgradeNotifications;
import com.lw.modularmachine.api.upgrade.UpgradeRatio;
import com.lw.modularmachine.api.upgrade.UpgradeRecipeChecks;
import com.lw.modularmachine.api.upgrade.UpgradeRuntimeData;
import com.lw.modularmachine.api.upgrade.UpgradeStartCost;
import com.lw.modularmachine.api.upgrade.UpgradeType;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiActionContext;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiBuilder;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiCanvas;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiRegistration;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiState;
import com.lw.modularmachine.integration.kubejs.lifecycle.KubeJSRecipeLifecycleRegistration;
import com.lw.modularmachine.integration.kubejs.machine.KubeJSBlockArrayBuilder;
import com.lw.modularmachine.integration.kubejs.machine.KubeJSControllerBuilder;
import com.lw.modularmachine.integration.kubejs.machine.KubeJSFactoryRecipeThread;
import com.lw.modularmachine.integration.kubejs.machine.KubeJSMachineBuilder;
import com.lw.modularmachine.integration.kubejs.machine.KubeJSMachineModifier;
import com.lw.modularmachine.integration.kubejs.machine.KubeJSMachineRegistration;
import com.lw.modularmachine.integration.kubejs.machine.KubeJSMultiBlockModifierBuilder;
import com.lw.modularmachine.integration.kubejs.machine.KubeJSStatedMachineComponentBuilder;
import com.lw.modularmachine.integration.kubejs.recipe.KubeJSIngredientArrayBuilder;
import com.lw.modularmachine.integration.kubejs.recipe.KubeJSRecipeAdapterBuilder;
import com.lw.modularmachine.integration.kubejs.recipe.KubeJSRecipeAdapterRegistration;
import com.lw.modularmachine.integration.kubejs.recipe.KubeJSRecipeBuilder;
import com.lw.modularmachine.integration.kubejs.recipe.KubeJSRecipeModifierBuilder;
import com.lw.modularmachine.integration.kubejs.upgrade.KubeJSDynamicMachineUpgradeBuilder;
import com.lw.modularmachine.integration.kubejs.upgrade.KubeJSMachineUpgradeBuilder;
import com.lw.modularmachine.integration.kubejs.upgrade.KubeJSMachineUpgradeHelper;
import com.lw.modularmachine.integration.kubejs.upgrade.KubeJSUpgradeDeclarations;
import com.lw.modularmachine.integration.kubejs.upgrade.KubeJSUpgradeHandlerRegistration;

import net.minecraft.world.item.crafting.Ingredient;

import com.google.gson.JsonObject;
import dev.latvian.mods.kubejs.plugin.ClassFilter;
import dev.latvian.mods.kubejs.script.BindingRegistry;
import dev.latvian.mods.kubejs.script.ScriptType;

/**
 * Script names and the explicit allowlist; registration order remains
 * declaration order.
 */
final class KubeJSScriptBindings {

    private KubeJSScriptBindings() {}

    static void registerBindings(BindingRegistry registry) {
        if (registry.type() == ScriptType.STARTUP) {
            registry.add("ControllerBuilder", KubeJSControllerBuilder.class);
            registry.add("StatedMachineComponentBuilder", KubeJSStatedMachineComponentBuilder.class);
        }
        if (registry.type() == ScriptType.SERVER) {
            registry.add("RecipeBuilder", KubeJSRecipeBuilder.class);
            registry.add("RecipeModifierBuilder", KubeJSRecipeModifierBuilder.class);
            registry.add("IngredientArrayBuilder", KubeJSIngredientArrayBuilder.class);
            registry.add("MachineUpgradeBuilder", KubeJSMachineUpgradeBuilder.class);
            registry.add("DynamicMachineUpgradeBuilder", KubeJSDynamicMachineUpgradeBuilder.class);
            registry.add("MachineUpgradeHelper", KubeJSMachineUpgradeHelper.class);
            registry.add("MachineBuilder", KubeJSMachineBuilder.class);
            registry.add("BlockArrayBuilder", KubeJSBlockArrayBuilder.class);
            registry.add("MultiBlockModifierBuilder", KubeJSMultiBlockModifierBuilder.class);
            registry.add("MachineModifier", KubeJSMachineModifier.class);
            registry.add("FactoryRecipeThread", KubeJSFactoryRecipeThread.class);
            registry.add("MachineRegistry", MachineRegistry.class);
            registry.add("ControllerQueryApi", ControllerQueryApi.class);
        }
    }

    static void registerClasses(ClassFilter filter) {
        // KubeJS allows unmatched names. Exact facade names take precedence over a denied prefix.
        filter.deny("com.lw.modularmachine.integration.");
        filter.deny("com.lw.modularmachine.network.");
        filter.deny("com.lw.modularmachine.util.client.");
        filter.deny("com.lw.modularmachine.client.");
        filter.deny("com.lw.modularmachine.api.client.");
        filter.deny("net.minecraft.client.");
        if (filter.scriptType == ScriptType.CLIENT) {
            filter.deny("com.lw.modularmachine.");
            registerClientClasses(filter);
        }
        filter.allow(KubeJSMachineRegistration.class);
        filter.allow(MachineEvents.Context.class);
        filter.allow(MachineEvents.Type.class);
        filter.allow(MachineEvents.Structure.class);
        filter.allow(MachineEvents.Listener.class);
        filter.allow(MachineEvents.ScriptAction.class);
        filter.allow(MachineEvents.ScriptProposal.class);
        filter.allow(RecipeItemCallbacks.Context.class);
        filter.allow(RecipeItemCallbacks.Checker.class);
        filter.allow(RecipeItemCallbacks.Modifier.class);
        filter.allow(RecipeItemCallbacks.InputModifier.class);
        filter.allow(RecipeItemCallbacks.ItemRequirement.class);
        filter.allow(RecipePreparationEvents.Context.class);
        filter.allow(RecipePreparationEvents.Event.class);
        filter.allow(RecipePreparationEvents.Handler.class);
        filter.allow(RecipePreparationEvents.Type.class);
        filter.allow(KubeJSControllerBuilder.class);
        filter.allow(KubeJSMachineBuilder.class);
        filter.allow(KubeJSStatedMachineComponentBuilder.class);
        filter.allow(KubeJSBlockArrayBuilder.class);
        filter.allow(KubeJSMultiBlockModifierBuilder.class);
        filter.allow(KubeJSMachineModifier.class);
        filter.allow(KubeJSFactoryRecipeThread.class);
        filter.allow(StructureBlockCheck.class);
        filter.allow(StructureBlockCheck.Context.class);
        filter.allow(MachineRegistry.class);
        filter.allow(MachineRegistry.Machine.class);
        filter.allow(ControllerQueryApi.class);
        filter.allow(ControllerSnapshot.class);
        filter.allow(ControllerSnapshot.RecipeThread.class);
        filter.allow(ControllerSnapshot.MachineUpgrade.class);
        filter.allow(ControllerSnapshot.DynamicPattern.class);
        filter.allow(MachineOrientation.class);
        filter.allow(ControllerPatternQuery.class);
        filter.allow(ControllerPatternQuery.Status.class);
        filter.allow(ControllerPatternSnapshot.class);
        filter.allow(ControllerPatternSnapshot.Part.class);
        filter.allow(KubeJSMachineUpgradeBuilder.class);
        filter.allow(KubeJSDynamicMachineUpgradeBuilder.class);
        filter.allow(KubeJSMachineUpgradeHelper.class);
        filter.allow(UpgradeType.class);
        filter.allow(UpgradeDescriptions.Context.class);
        filter.allow(UpgradeDescriptions.Handler.class);
        filter.allow(KubeJSUpgradeHandlerRegistration.class);
        filter.allow(KubeJSUpgradeDeclarations.FixedUpgradeBuilder.class);
        filter.allow(KubeJSRecipeLifecycleRegistration.class);
        filter.allow(KubeJSRecipeLifecycleRegistration.CommandBuilder.class);
        filter.allow(RecipeCommandActions.Action.class);
        filter.allow(RecipeCommandActions.Source.class);
        filter.allow(RecipeCommandActions.Status.class);
        filter.allow(KubeJSRecipeAdapterRegistration.class);
        filter.allow(KubeJSRecipeBuilder.class);
        filter.allow(KubeJSRecipeBuilder.RecipeBuilder.class);
        filter.allow(ChemicalRequirement.class);
        filter.allow(ChemicalStackData.class);
        filter.allow(IngredientArrayData.class);
        filter.allow(IngredientArrayData.Group.class);
        filter.allow(IngredientArrayData.Choice.class);
        filter.allow(KubeJSIngredientArrayBuilder.class);
        filter.allow(KubeJSIngredientArrayBuilder.IngredientArrayPrimer.class);
        filter.allow(Ingredient.class);
        filter.allow(JsonObject.class);
        filter.allow(KubeJSRecipeModifierBuilder.class);
        filter.allow(KubeJSRecipeModifierBuilder.Builder.class);
        filter.allow(RecipeModifier.class);
        filter.allow(RecipeModifier.Target.class);
        filter.allow(RecipeModifier.Io.class);
        filter.allow(RecipeModifier.Operation.class);
        filter.allow(KubeJSRecipeAdapterBuilder.class);
        filter.allow(ControllerOwnershipApi.class);
        filter.allow(ControllerOwnership.class);
        filter.allow(ControllerScriptDataApi.class);
        filter.allow(ControllerScriptDataApi.Result.class);
        filter.allow(ControllerScriptData.class);
        filter.allow(RecipeLifecycleEvents.Listener.class);
        filter.allow(RecipeLifecycleEvents.FailurePolicy.class);
        filter.allow(RecipeLifecycleEvents.FailureContext.class);
        filter.allow(RecipeLifecycleEvents.FailureDecision.class);
        filter.allow(RecipeLifecycleEvents.Context.class);
        filter.allow(RecipeLifecycleEvents.Type.class);
        filter.allow(RecipeLifecycleEvents.ResourceFailure.class);
        filter.allow(RecipeLifecycleEvents.RunSnapshot.class);
        filter.allow(RecipeRunState.class);
        filter.allow(UpgradeRuntimeData.Preparer.class);
        filter.allow(UpgradeRuntimeData.Phase.class);
        filter.allow(UpgradeRuntimeData.Context.class);
        filter.allow(UpgradeRuntimeData.Run.class);
        filter.allow(UpgradeRuntimeData.Item.class);
        filter.allow(UpgradeRuntimeData.ItemUpdate.class);
        filter.allow(UpgradeRuntimeData.Update.class);
        filter.allow(DynamicUpgrades.Context.class);
        filter.allow(DynamicUpgrades.Evaluator.class);
        filter.allow(UpgradeEntry.class);
        filter.allow(UpgradeRatio.class);
        filter.allow(UpgradeRatio.Display.class);
        filter.allow(UpgradeRecipeChecks.Context.class);
        filter.allow(UpgradeRecipeChecks.Checker.class);
        filter.allow(UpgradeRecipeChecks.Decision.class);
        filter.allow(UpgradeEvents.Context.class);
        filter.allow(UpgradeEvents.Upgrade.class);
        filter.allow(UpgradeEvents.RunSnapshot.class);
        filter.allow(UpgradeEvents.Listener.class);
        filter.allow(UpgradeEvents.Type.class);
        filter.allow(UpgradeNotifications.Context.class);
        filter.allow(UpgradeNotifications.Type.class);
        filter.allow(UpgradeNotifications.Listener.class);
        filter.allow(UpgradeModifierRule.class);
        filter.allow(UpgradeItemData.Context.class);
        filter.allow(UpgradeItemData.Preparer.class);
        filter.allow(UpgradeItemData.Update.class);
        filter.allow(UpgradeBusData.Context.class);
        filter.allow(UpgradeBusData.Preparer.class);
        filter.allow(UpgradeBusData.Update.class);
        filter.allow(UpgradeStartCost.class);
    }

    private static void registerClientClasses(ClassFilter filter) {
        filter.allow(ControllerClientEvents.Context.class);
        filter.allow(ControllerClientEvents.GuiListener.class);
        filter.allow(ControllerClientEvents.GuiEvent.class);
        filter.allow(ControllerUi.class);
        filter.allow(ControllerClientEvents.ModelListener.class);
        filter.allow(ControllerClientEvents.ModelEvent.class);
        filter.allow(ControllerClientEvents.AnimationListener.class);
        filter.allow(ControllerClientEvents.AnimationEvent.class);
        filter.allow(ControllerClientEvents.Animation.class);
        filter.allow(KubeJSGuiRegistration.class);
        filter.allow(KubeJSGuiBuilder.class);
        filter.allow(KubeJSGuiBuilder.Elements.class);
        filter.allow(KubeJSGuiState.class);
        filter.allow(KubeJSGuiActionContext.class);
        filter.allow(KubeJSGuiCanvas.class);
    }
}
