package com.lw.modularmachine.registry;

import com.lw.modularmachine.machine.component.AutoIoConfigurationData;
import com.lw.modularmachine.machine.component.InputGroupConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationCodecs;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfigurationData;
import com.lw.modularmachine.machine.network.pattern.PatternProviderConfigurationData;
import com.lw.modularmachine.machine.parallel.ParallelConfigurationData;

/** Internal common registration. Both sides use this exact set of types. */
public final class ConfigurationTypes {

    public static final ConfigurationCodecs CARD = new ConfigurationCodecs(
            FactoryThreadConfigurationData.TYPE,
            ParallelConfigurationData.TYPE,
            AutoIoConfigurationData.TYPE,
            InputGroupConfigurationData.TYPE,
            PatternProviderConfigurationData.TYPE);

    private ConfigurationTypes() {}
}
