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
import com.lw.modularmachine.registry.MachineRegistries;

import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

/** Menu screen factories in the original registration order. */
public final class ClientScreenRegistration {

    private ClientScreenRegistration() {}

    public static void register(RegisterMenuScreensEvent event) {
        event.register(MachineRegistries.HATCH_MENU.get(), MachineHatchScreen::new);
        event.register(MachineRegistries.NETWORK_HATCH_MENU.get(), NetworkHatchScreen::new);
        event.register(MachineRegistries.PATTERN_PROVIDER_MENU.get(), PatternProviderScreen::new);
        event.register(MachineRegistries.CONTROLLER_MENU.get(), MachineControllerScreen::new);
        event.register(MachineRegistries.RESOURCE_MENU.get(), MachineResourceScreen::new);
        event.register(MachineRegistries.LIFE_ESSENCE_MENU.get(), LegacyHatchScreen::new);
        event.register(MachineRegistries.COMPRESSED_AIR_MENU.get(), LegacyHatchScreen::new);
        event.register(MachineRegistries.STARLIGHT_MENU.get(), LegacyHatchScreen::new);
        event.register(MachineRegistries.FACTORY_CONTROLLER_MENU.get(), FactoryControllerScreen::new);
        event.register(MachineRegistries.UPGRADE_BUS_MENU.get(), UpgradeBusScreen::new);
        event.register(MachineRegistries.PARALLEL_CONTROLLER_MENU.get(), ParallelControllerScreen::new);
        event.register(MachineRegistries.GROUP_INPUT_MENU.get(), GroupInputScreen::new);
    }
}
