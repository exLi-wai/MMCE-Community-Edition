package com.lw.modularmachine.integration;

import com.lw.modularmachine.integration.ae2.Ae2Integration;
import com.lw.modularmachine.integration.astral.AstralIntegration;
import com.lw.modularmachine.integration.botania.BotaniaIntegration;
import com.lw.modularmachine.integration.embers.EmbersIntegration;
import com.lw.modularmachine.integration.fluxnetworks.FluxNetworksEnergyIntegration;
import com.lw.modularmachine.integration.grandpower.GrandPowerEnergyIntegration;
import com.lw.modularmachine.integration.mekanism.MekanismIntegration;
import com.lw.modularmachine.integration.neovitae.MeteorLaunchQueue;
import com.lw.modularmachine.integration.pneumaticcraft.PneumaticCraftIntegration;
import com.lw.modularmachine.integration.thaumaturge.ThaumaturgeIntegration;
import com.lw.modularmachine.util.Mods;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Optional platform adapters are installed before machine declarations are
 * initialized.
 */
public final class MachineIntegrations {

    private MachineIntegrations() {}

    public static void initialize(IEventBus modEventBus) {
        install(Mods.GRAND_POWER, () -> modEventBus.addListener(GrandPowerEnergyIntegration::registerCapabilities));
        install(Mods.FLUX_NETWORKS, () -> modEventBus.addListener(FluxNetworksEnergyIntegration::registerCapabilities));
        install(Mods.ASTRAL_SORCERY, () -> AstralIntegration.initialize());
        install(Mods.THAUMATURGE, () -> ThaumaturgeIntegration.initialize(modEventBus));
        install(Mods.PNEUMATIC_CRAFT, () -> PneumaticCraftIntegration.initialize(modEventBus));
        install(Mods.NEO_VITAE, () -> NeoForge.EVENT_BUS.addListener(MeteorLaunchQueue::tick));
        install(Mods.BOTANIA, () -> BotaniaIntegration.initialize(modEventBus));
        install(Mods.EMBERS, () -> EmbersIntegration.initialize(modEventBus));
        install(Mods.MEKANISM, () -> MekanismIntegration.initialize(modEventBus));
        install(Mods.AE2, () -> Ae2Integration.initialize(modEventBus));
    }

    private static void install(Mods mod, Runnable initializer) {
        if (mod.isLoaded()) {
            initializer.run();
        }
    }
}
