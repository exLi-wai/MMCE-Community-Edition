package com.lw.modularmachine.registry;

import com.lw.modularmachine.command.MachineCommands;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.config.MachineStartupConfig;
import com.lw.modularmachine.integration.MachineIntegrations;
import com.lw.modularmachine.item.tool.WrenchInteractions;
import com.lw.modularmachine.machine.appearance.MachineComponentVisibility;
import com.lw.modularmachine.machine.assembly.AssemblyInteractions;
import com.lw.modularmachine.machine.assembly.AssemblyService;
import com.lw.modularmachine.machine.configuration.ConfigurationCardService;
import com.lw.modularmachine.machine.controller.ownership.ControllerOwnershipEvents;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerResources;
import com.lw.modularmachine.machine.controller.script.ControllerVisualDataSync;
import com.lw.modularmachine.machine.network.NetworkHatchService;
import com.lw.modularmachine.machine.recipe.MachineRecipeRegistries;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.command.RecipeCommandService;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.recipe.resource.environment.EnvironmentBiomeObservations;
import com.lw.modularmachine.machine.recipe.resource.world.MeteorReadinessObservations;
import com.lw.modularmachine.machine.selection.RangedSelectionExportService;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalogService;
import com.lw.modularmachine.network.MachinePayloadRegistration;
import com.lw.modularmachine.network.catalog.MachineJeiPayloads;
import com.lw.modularmachine.network.upgrade.UpgradeDescriptionPayloads;

import net.minecraft.core.registries.Registries;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * Ordered common bootstrap; startup config and integrations precede content
 * declarations.
 */
public final class MachineBootstrap {

    private MachineBootstrap() {}

    public static void initialize(IEventBus modEventBus, ModContainer modContainer) {
        registerStartupConfig(modContainer);
        MachineIntegrations.initialize(modEventBus);
        MachineRegistries.prepareRegistration();
        registerModListeners(modEventBus);
        registerContent(modEventBus);
        modContainer.registerConfig(ModConfig.Type.COMMON, MachineConfig.SPEC, "modularmachinery/mmcece-common.toml");
        registerServerServices();
    }

    private static void registerStartupConfig(ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.STARTUP, MachineStartupConfig.SPEC, MachineStartupConfig.FILE_NAME);
        MachineStartupConfig.enabledAtStartup();
    }

    private static void registerModListeners(IEventBus modEventBus) {
        modEventBus.addListener(MachineConfig::reloaded);
        modEventBus.addListener(DedicatedControllerResources::register);
        modEventBus.addListener(MachineLanguageDataGeneration::register);
        MachinePayloadRegistration.registerListeners(modEventBus);
        modEventBus.addListener(MachineCapabilities::register);
    }

    private static void registerContent(IEventBus modEventBus) {
        registerExternalHatchGameTestAddon(modEventBus);
        MachineRecipeRegistries.prepareRegistration();
        MachineDataComponents.prepareRegistration();
        modEventBus.addListener(EventPriority.HIGHEST, MachineRegistries::registerMachines);
        MachineRegistrar.REGISTRATE.register(modEventBus);
        modEventBus.addListener(EventPriority.LOWEST, MachineBootstrap::finishBlockEntities);
    }

    private static void finishBlockEntities(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.BLOCK_ENTITY_TYPE)) {
            MachineRegistrar.REGISTRATE.verifyBindings();
            MachineRegistries.publishHatches();
        }
    }

    private static void registerExternalHatchGameTestAddon(IEventBus modEventBus) {
        if (!Boolean.getBoolean("mmcece.externalPortGameTest")) {
            return;
        }
        try {
            Class.forName("com.lw.modularmachine.gametest.ExternalHatchGameTestAddon")
                    .getMethod("register", IEventBus.class)
                    .invoke(null, modEventBus);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Could not register the isolated external port GameTest add-on", exception);
        }
    }

    private static void registerServerServices() {
        NeoForge.EVENT_BUS.register(AssemblyService.class);
        NeoForge.EVENT_BUS.register(StructureService.class);
        NeoForge.EVENT_BUS.register(MachineComponentVisibility.class);
        NeoForge.EVENT_BUS.register(MachineRecipeService.class);
        NeoForge.EVENT_BUS.register(NetworkHatchService.class);
        NeoForge.EVENT_BUS.register(MachineJeiPayloads.class);
        NeoForge.EVENT_BUS.register(UpgradeCatalogService.class);
        NeoForge.EVENT_BUS.register(RecipeLifecyclePublisher.class);
        NeoForge.EVENT_BUS.register(AssemblyInteractions.class);
        NeoForge.EVENT_BUS.register(WrenchInteractions.class);
        NeoForge.EVENT_BUS.register(MachineCommands.class);
        NeoForge.EVENT_BUS.register(ConfigurationCardService.class);
        NeoForge.EVENT_BUS.register(ControllerOwnershipEvents.class);
        NeoForge.EVENT_BUS.register(ControllerVisualDataSync.class);
        NeoForge.EVENT_BUS.register(RecipeCommandService.class);
        NeoForge.EVENT_BUS.register(EnvironmentBiomeObservations.class);
        NeoForge.EVENT_BUS.register(MeteorReadinessObservations.class);
        NeoForge.EVENT_BUS.register(RangedSelectionExportService.class);
        NeoForge.EVENT_BUS.register(UpgradeDescriptionPayloads.class);
    }
}
