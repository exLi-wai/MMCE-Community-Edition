package com.lw.modularmachine.registry;

import net.minecraft.data.PackOutput;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class MachineLanguageProviderTest {

    @Test
    void malformedGeneratedTranslationsRemainClaimedWithoutLosingUserEdits(@TempDir Path directory) throws IOException {
        var file = directory.resolve("assets/mmcece/lang/zh_cn.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"manual\":\"手工翻译\",");
        byte[] original = Files.readAllBytes(file);
        var catalog = new MachineLanguageCatalog();
        catalog.declare("zh_cn", "generated", "自动生成");
        var provider = new MachineLanguageProvider(new PackOutput(directory), null, catalog, "zh_cn");
        var claimed = new HashMap<Path, byte[]>();
        provider.run((path, bytes, hash) -> claimed.put(path, bytes)).join();

        assertEquals(1, claimed.size());
        assertArrayEquals(original, claimed.get(file));
        assertArrayEquals(original, Files.readAllBytes(file));
    }
}
