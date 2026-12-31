package com.lw.modularmachine.integration.kubejs;

import net.neoforged.fml.loading.FMLPaths;

import dev.latvian.mods.kubejs.script.ScriptType;

import java.nio.file.Path;

/** KubeJS resolves the game directory on first use, before a plain JUnit worker has one. */
public final class KubeJSTestBootstrap {

    private KubeJSTestBootstrap() {}

    public static void scriptTypes(Path directory) throws ReflectiveOperationException {
        var path = FMLPaths.class.getDeclaredField("absolutePath");
        path.setAccessible(true);
        var previous = FMLPaths.GAMEDIR.get();
        try {
            path.set(FMLPaths.GAMEDIR, directory);
            ScriptType.values();
        } finally {
            path.set(FMLPaths.GAMEDIR, previous);
        }
    }
}
