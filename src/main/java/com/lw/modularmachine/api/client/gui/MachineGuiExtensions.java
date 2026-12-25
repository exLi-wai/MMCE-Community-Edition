package com.lw.modularmachine.api.client.gui;

import com.lw.modularmachine.client.ui.template.ClientGuiExtensionAdapter;

import net.minecraft.resources.ResourceLocation;

import java.util.function.Consumer;

/** Register from client setup. The customizer runs afresh on the client thread for every screen rebuild. */
public final class MachineGuiExtensions {

    private MachineGuiExtensions() {}

    /** One registration per full ID. Closing a replaced registration never removes its successor. */
    public static Registration register(ResourceLocation id, Consumer<MachineGuiBuilder> customize) {
        return ClientGuiExtensionAdapter.register(id, customize);
    }

    @FunctionalInterface
    public interface Registration extends AutoCloseable {

        @Override
        void close();
    }
}
