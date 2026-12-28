package com.lw.modularmachine.machine.configuration;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import com.mojang.datafixers.util.Either;

import java.util.List;

/** Optional component role. Empty means inapplicable. A rejection aborts the whole collection. */
public interface ConfigurationSource {

    Either<List<ConfigurationData>, Component> captureConfiguration(ServerPlayer player);
}
