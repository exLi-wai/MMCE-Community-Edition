package com.lw.modularmachine.registry;

import net.neoforged.neoforge.data.event.GatherDataEvent;

/** Adds one merged resource language file for each locale used by registration declarations. */
public final class MachineLanguageDataGeneration {

    private MachineLanguageDataGeneration() {}

    public static void register(GatherDataEvent event) {
        if (!event.includeClient()) {
            return;
        }
        var catalog = MachineRegistrar.REGISTRATE.languages();
        var output = event.getGenerator().getPackOutput();
        var existingFiles = event.getExistingFileHelper();
        catalog.locales().forEach(locale -> event.addProvider(new MachineLanguageProvider(output, existingFiles, catalog, locale)));
    }
}
