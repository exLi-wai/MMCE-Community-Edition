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
import com.lw.modularmachine.registry.MachineMenu;
import com.lw.modularmachine.registry.MachineRegistrar;

import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

import java.util.IdentityHashMap;
import java.util.Map;

/** Menu screen factories in the original registration order. */
public final class ClientScreenRegistration {

    private ClientScreenRegistration() {}

    public static void register(RegisterMenuScreensEvent event) {
        var screens = bindings(event);
        for (var menu : MachineRegistrar.REGISTRATE.registeredMenus()) {
            screens.binding(menu).run();
        }
    }

    static Bindings bindings(RegisterMenuScreensEvent event) {
        var screens = new Bindings(event);
        screens.bind(MachineMenu.CONTROLLER, MachineControllerScreen::new);
        screens.bind(MachineMenu.FACTORY_CONTROLLER, FactoryControllerScreen::new);
        screens.bind(MachineMenu.PATTERN_PROVIDER, PatternProviderScreen::new);
        screens.bind(MachineMenu.COMPRESSED_AIR, LegacyHatchScreen::new);
        screens.bind(MachineMenu.PARALLEL_CONTROLLER, ParallelControllerScreen::new);
        screens.bind(MachineMenu.UPGRADE_BUS, UpgradeBusScreen::new);
        screens.bind(MachineMenu.HATCH, MachineHatchScreen::new);
        screens.bind(MachineMenu.GROUP_INPUT, GroupInputScreen::new);
        screens.bind(MachineMenu.RESOURCE, MachineResourceScreen::new);
        screens.bind(MachineMenu.NETWORK_HATCH, NetworkHatchScreen::new);
        screens.bind(MachineMenu.STARLIGHT, LegacyHatchScreen::new);
        screens.bind(MachineMenu.LIFE_ESSENCE, LegacyHatchScreen::new);
        return screens;
    }

    static final class Bindings {

        private final RegisterMenuScreensEvent event;
        private final Map<MachineMenu<?>, Runnable> bindings = new IdentityHashMap<>();

        Bindings(RegisterMenuScreensEvent event) {
            this.event = event;
        }

        <T extends AbstractContainerMenu, S extends Screen & MenuAccess<T>> void bind(MachineMenu<T> menu, MenuScreens.ScreenConstructor<T, S> screen) {
            if (bindings.putIfAbsent(menu, () -> event.register(menu.holder().get(), screen)) != null) {
                throw new IllegalStateException("Duplicate screen binding for " + menu.name());
            }
        }

        Runnable binding(MachineMenu<?> menu) {
            var binding = bindings.get(menu);
            if (binding == null) {
                throw new IllegalStateException("Missing screen binding for " + menu.name());
            }
            return binding;
        }
    }
}
