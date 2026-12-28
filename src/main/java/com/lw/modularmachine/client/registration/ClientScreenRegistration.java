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

import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.registries.DeferredHolder;

/** Menu screen factories in the original registration order. */
public final class ClientScreenRegistration {

    private ClientScreenRegistration() {}

    public static void register(RegisterMenuScreensEvent event) {
        var menuTypes = MachineRegistrar.REGISTRATE.menuTypes();
        for (var entry : MachineRegistrar.REGISTRATE.menuScreens().entrySet()) {
            var menu = menuTypes.get(entry.getKey());
            if (menu == null) {
                throw new IllegalStateException("Missing registered menu holder for " + entry.getKey());
            }
            switch (entry.getValue()) {
                case "machine_hatch" -> register(event, menu, MachineHatchScreen::new);
                case "network_hatch" -> register(event, menu, NetworkHatchScreen::new);
                case "pattern_provider" -> register(event, menu, PatternProviderScreen::new);
                case "machine_controller" -> register(event, menu, MachineControllerScreen::new);
                case "machine_resource" -> register(event, menu, MachineResourceScreen::new);
                case "legacy_hatch" -> register(event, menu, LegacyHatchScreen::new);
                case "factory_controller" -> register(event, menu, FactoryControllerScreen::new);
                case "upgrade_bus" -> register(event, menu, UpgradeBusScreen::new);
                case "parallel_controller" -> register(event, menu, ParallelControllerScreen::new);
                case "group_input" -> register(event, menu, GroupInputScreen::new);
                default -> throw new IllegalStateException("Unknown machine menu screen binding " + entry.getValue());
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends AbstractContainerMenu, S extends Screen & MenuAccess<T>> void register(
                                                                                                     RegisterMenuScreensEvent event,
                                                                                                     DeferredHolder<MenuType<?>, ? extends MenuType<?>> holder, MenuScreens.ScreenConstructor<T, S> screen) {
        event.register((MenuType<T>) holder.get(), screen);
    }
}
