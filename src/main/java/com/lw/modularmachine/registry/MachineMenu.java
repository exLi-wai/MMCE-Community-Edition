package com.lw.modularmachine.registry;

import com.lw.modularmachine.menu.controller.FactoryControllerMenu;
import com.lw.modularmachine.menu.controller.MachineControllerMenu;
import com.lw.modularmachine.menu.controller.ParallelControllerMenu;
import com.lw.modularmachine.menu.hatch.GroupInputMenu;
import com.lw.modularmachine.menu.hatch.LegacyHatchMenu;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.menu.hatch.MachineResourceMenu;
import com.lw.modularmachine.menu.network.NetworkHatchMenu;
import com.lw.modularmachine.menu.network.PatternProviderMenu;
import com.lw.modularmachine.menu.upgrade.UpgradeBusMenu;

import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.network.IContainerFactory;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

/** One typed declaration shared by the block builder and the client screen registration. */
public final class MachineMenu<T extends AbstractContainerMenu> implements MMDefinition<MenuType<?>, MenuType<T>> {

    public static final MachineMenu<MachineControllerMenu> CONTROLLER = new MachineMenu<>("machine_controller", MachineControllerMenu::new);
    public static final MachineMenu<FactoryControllerMenu> FACTORY_CONTROLLER = new MachineMenu<>("factory_controller", FactoryControllerMenu::new);
    public static final MachineMenu<PatternProviderMenu> PATTERN_PROVIDER = new MachineMenu<>("pattern_provider", PatternProviderMenu::fromNetwork);
    public static final MachineMenu<LegacyHatchMenu> COMPRESSED_AIR = new MachineMenu<>("compressed_air_hatch", () -> new MenuType<>(LegacyHatchMenu.Kind.COMPRESSED_AIR::clientMenu, FeatureFlags.DEFAULT_FLAGS));
    public static final MachineMenu<ParallelControllerMenu> PARALLEL_CONTROLLER = new MachineMenu<>("parallel_controller", ParallelControllerMenu::new);
    public static final MachineMenu<UpgradeBusMenu> UPGRADE_BUS = new MachineMenu<>("upgrade_bus", UpgradeBusMenu::new);
    public static final MachineMenu<MachineHatchMenu> HATCH = new MachineMenu<>("machine_port", MachineHatchMenu::new);
    public static final MachineMenu<GroupInputMenu> GROUP_INPUT = new MachineMenu<>("input_group", GroupInputMenu::new);
    public static final MachineMenu<MachineResourceMenu> RESOURCE = new MachineMenu<>("machine_resource", MachineResourceMenu::new);
    public static final MachineMenu<NetworkHatchMenu> NETWORK_HATCH = new MachineMenu<>("network_port", NetworkHatchMenu::new);
    public static final MachineMenu<LegacyHatchMenu> STARLIGHT = new MachineMenu<>("starlight_hatch", () -> new MenuType<>(LegacyHatchMenu.Kind.STARLIGHT::clientMenu, FeatureFlags.DEFAULT_FLAGS));
    public static final MachineMenu<LegacyHatchMenu> LIFE_ESSENCE = new MachineMenu<>("life_essence_hatch", () -> new MenuType<>(LegacyHatchMenu.Kind.LIFE_ESSENCE::clientMenu, FeatureFlags.DEFAULT_FLAGS));

    private final String name;
    private final Supplier<MenuType<T>> factory;
    private DeferredHolder<MenuType<?>, MenuType<T>> holder;

    private MachineMenu(String name, IContainerFactory<T> factory) {
        this(name, () -> IMenuTypeExtension.create(factory));
    }

    private MachineMenu(String name, Supplier<MenuType<T>> factory) {
        this.name = name;
        this.factory = factory;
    }

    public String name() {
        return name;
    }

    void register(DeferredRegister<MenuType<?>> menus) {
        if (holder != null) {
            throw new IllegalStateException("Duplicate menu " + name);
        }
        holder = menus.register(name, factory);
    }

    public boolean isEnabled() {
        return holder != null;
    }

    @Override
    public DeferredHolder<MenuType<?>, MenuType<T>> holder() {
        if (holder == null) {
            throw new IllegalStateException("Missing registered menu holder for " + name);
        }
        return holder;
    }
}
