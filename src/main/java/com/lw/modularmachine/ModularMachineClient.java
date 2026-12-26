package com.lw.modularmachine;

import com.lw.modularmachine.client.registration.ClientBootstrap;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;

@Mod(value = ModularMachine.MODID, dist = Dist.CLIENT)
public class ModularMachineClient {

    public ModularMachineClient(IEventBus modEventBus, ModContainer container) {
        ClientBootstrap.initialize(modEventBus, container);
    }
}
