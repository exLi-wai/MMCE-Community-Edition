package com.lw.modularmachine.integration.jade;

import com.lw.modularmachine.block.ae2.NetworkHatchBlock;
import com.lw.modularmachine.block.ae2.PatternMirrorBlock;
import com.lw.modularmachine.block.ae2.PatternProviderBlock;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.integration.jade.tooltip.FactoryControllerTooltipProvider;
import com.lw.modularmachine.integration.jade.tooltip.MachineControllerTooltipProvider;
import com.lw.modularmachine.integration.jade.tooltip.NetworkDeviceTooltipProvider;

import snownee.jade.api.IWailaClientRegistration;
import snownee.jade.api.IWailaCommonRegistration;
import snownee.jade.api.IWailaPlugin;
import snownee.jade.api.WailaPlugin;

@WailaPlugin
public final class MachineControllerJadePlugin implements IWailaPlugin {

    @Override
    public void register(IWailaCommonRegistration registration) {
        registration.registerBlockDataProvider(MachineControllerTooltipProvider.INSTANCE, MachineControllerBlock.class);
        registration.registerBlockDataProvider(FactoryControllerTooltipProvider.INSTANCE, FactoryControllerBlock.class);
        registration.registerBlockDataProvider(NetworkDeviceTooltipProvider.INSTANCE, NetworkHatchBlock.class);
        registration.registerBlockDataProvider(NetworkDeviceTooltipProvider.INSTANCE, PatternProviderBlock.class);
        registration.registerBlockDataProvider(NetworkDeviceTooltipProvider.INSTANCE, PatternMirrorBlock.class);
    }

    @Override
    public void registerClient(IWailaClientRegistration registration) {
        registration.registerBlockComponent(MachineControllerTooltipProvider.INSTANCE, MachineControllerBlock.class);
        registration.registerBlockComponent(FactoryControllerTooltipProvider.INSTANCE, FactoryControllerBlock.class);
        registration.registerBlockComponent(NetworkDeviceTooltipProvider.INSTANCE, NetworkHatchBlock.class);
        registration.registerBlockComponent(NetworkDeviceTooltipProvider.INSTANCE, PatternProviderBlock.class);
        registration.registerBlockComponent(NetworkDeviceTooltipProvider.INSTANCE, PatternMirrorBlock.class);
    }
}
