package com.lw.modularmachine.client.registration;

import com.lw.modularmachine.client.screen.controller.FactoryControllerScreen;
import com.lw.modularmachine.client.screen.controller.MachineControllerScreen;
import com.lw.modularmachine.client.screen.controller.ParallelControllerScreen;
import com.lw.modularmachine.client.screen.hatch.GroupInputScreen;
import com.lw.modularmachine.client.screen.hatch.LegacyHatchScreen;
import com.lw.modularmachine.client.screen.hatch.MachineHatchScreen;
import com.lw.modularmachine.client.screen.hatch.MachineResourceScreen;
import com.lw.modularmachine.client.screen.network.NetworkHatchScreen;
import com.lw.modularmachine.client.screen.network.PatternProviderScreen;
import com.lw.modularmachine.client.screen.upgrade.UpgradeBusScreen;
import com.lw.modularmachine.registry.MachineRegistrar;
import com.lw.modularmachine.registry.MachineRegistries;

import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

/** Menu screen factories in the original registration order. */
public final class ClientScreenRegistration {

    private ClientScreenRegistration() {}

    public static void register(RegisterMenuScreensEvent event) {
        for (var entry : MachineRegistrar.REGISTRATE.menuScreens().entrySet()) {
            switch (entry.getValue()) {
                case "machine_hatch" -> event.register(MachineRegistries.HATCH_MENU.get(), MachineHatchScreen::new);
                case "network_hatch" -> event.register(MachineRegistries.NETWORK_HATCH_MENU.get(), NetworkHatchScreen::new);
                case "pattern_provider" -> event.register(MachineRegistries.PATTERN_PROVIDER_MENU.get(), PatternProviderScreen::new);
                case "machine_controller" -> event.register(MachineRegistries.CONTROLLER_MENU.get(), MachineControllerScreen::new);
                case "machine_resource" -> event.register(MachineRegistries.RESOURCE_MENU.get(), MachineResourceScreen::new);
                case "legacy_hatch" -> registerLegacy(event, entry.getKey());
                case "factory_controller" -> event.register(MachineRegistries.FACTORY_CONTROLLER_MENU.get(), FactoryControllerScreen::new);
                case "upgrade_bus" -> event.register(MachineRegistries.UPGRADE_BUS_MENU.get(), UpgradeBusScreen::new);
                case "parallel_controller" -> event.register(MachineRegistries.PARALLEL_CONTROLLER_MENU.get(), ParallelControllerScreen::new);
                case "group_input" -> event.register(MachineRegistries.GROUP_INPUT_MENU.get(), GroupInputScreen::new);
                default -> throw new IllegalStateException("Unknown machine menu screen binding " + entry.getValue());
            }
        }
    }

    private static void registerLegacy(RegisterMenuScreensEvent event, String menuId) {
        switch (menuId) {
            case "life_essence_hatch" -> event.register(MachineRegistries.LIFE_ESSENCE_MENU.get(), LegacyHatchScreen::new);
            case "compressed_air_hatch" -> event.register(MachineRegistries.COMPRESSED_AIR_MENU.get(), LegacyHatchScreen::new);
            case "starlight_hatch" -> event.register(MachineRegistries.STARLIGHT_MENU.get(), LegacyHatchScreen::new);
            default -> throw new IllegalStateException("Unknown legacy machine menu " + menuId);
        }
    }
}
