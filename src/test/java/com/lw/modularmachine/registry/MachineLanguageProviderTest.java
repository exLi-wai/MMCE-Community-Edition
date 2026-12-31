package com.lw.modularmachine.registry;

import com.lw.modularmachine.util.json.JsonIO;

import net.minecraft.data.CachedOutput;
import net.minecraft.data.PackOutput;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.Resource;
import net.neoforged.neoforge.common.data.ExistingFileHelper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MachineLanguageProviderTest {

    @ParameterizedTest
    @ValueSource(strings = { "en_us", "zh_cn" })
    void eachRunMergesCurrentManualTextAndCurrentDeclarationsOnly(String locale, @TempDir Path directory) throws IOException {
        var source = directory.resolve("manual.json");
        var files = bundled(locale, source);
        var output = new PackOutput(directory);
        var file = directory.resolve("assets/mmcece/lang/" + locale + ".json");
        Files.writeString(source, """
                {"edit":"old","remove":"retired","override":"manual","explicit":"manual"}
                """);
        var first = new MachineLanguageCatalog();
        first.defaultTranslation(locale, "override", "default");
        first.declare(locale, "explicit", "first");
        first.declare(locale, "old.key", "old name");
        new MachineLanguageProvider(output, files, first, locale).run(CachedOutput.NO_CACHE).join();
        assertEquals(JsonIO.parseObject("""
                {"edit":"old","remove":"retired","override":"manual","explicit":"first","old.key":"old name"}
                """), JsonIO.parseObject(Files.readString(file)));

        Files.writeString(source, """
                {"edit":"修改","added":"新增","explicit":"manual"}
                """);
        var current = new MachineLanguageCatalog();
        current.defaultTranslation(locale, "override", "default");
        current.declare(locale, "explicit", "second");
        current.declare(locale, "new.key", "new name");
        var provider = new MachineLanguageProvider(output, files, current, locale);
        provider.run(CachedOutput.NO_CACHE).join();
        byte[] updated = Files.readAllBytes(file);
        assertEquals(JsonIO.parseObject("""
                {"edit":"修改","added":"新增","override":"default","explicit":"second","new.key":"new name"}
                """), JsonIO.parseUtf8(updated));
        provider.run(CachedOutput.NO_CACHE).join();
        assertArrayEquals(updated, Files.readAllBytes(file));
    }

    @ParameterizedTest
    @ValueSource(strings = { "{", "[]", "{\"manual\":42}" })
    void invalidManualTextNeverReplacesOrCreatesOutput(String invalid, @TempDir Path directory) throws IOException {
        var source = Files.writeString(directory.resolve("manual.json"), invalid);
        var file = directory.resolve("assets/mmcece/lang/zh_cn.json");
        var catalog = new MachineLanguageCatalog();
        catalog.declare("zh_cn", "generated", "自动生成");
        var provider = new MachineLanguageProvider(new PackOutput(directory), bundled("zh_cn", source), catalog, "zh_cn");
        provider.run(CachedOutput.NO_CACHE).join();
        assertFalse(Files.exists(file));

        Files.createDirectories(file.getParent());
        Files.writeString(file, "{ \"manual\": \"保留原样\" }");
        byte[] original = Files.readAllBytes(file);
        var claimed = new HashMap<Path, byte[]>();
        provider.run((path, bytes, hash) -> claimed.put(path, bytes)).join();
        assertArrayEquals(original, claimed.get(file));
        assertArrayEquals(original, Files.readAllBytes(file));
    }

    @Test
    void missingBaseAllowsDeclarationOnlyLocale(@TempDir Path directory) throws IOException {
        var files = mock(ExistingFileHelper.class);
        when(files.getResource(ResourceLocation.parse("mmcece:lang/fr_fr.json"), PackType.CLIENT_RESOURCES))
                .thenThrow(new FileNotFoundException());
        var catalog = new MachineLanguageCatalog();
        catalog.declare("fr_fr", "name", "Machine");
        var provider = new MachineLanguageProvider(new PackOutput(directory), files, catalog, "fr_fr");
        provider.run(CachedOutput.NO_CACHE).join();
        var file = directory.resolve("assets/mmcece/lang/fr_fr.json");
        assertEquals("Machine", JsonIO.parseObject(Files.readString(file)).get("name").getAsString());
    }

    private static ExistingFileHelper bundled(String locale, Path source) throws IOException {
        var files = mock(ExistingFileHelper.class);
        var resource = mock(Resource.class);
        when(files.getResource(ResourceLocation.parse("mmcece:lang/" + locale + ".json"), PackType.CLIENT_RESOURCES))
                .thenReturn(resource);
        when(resource.open()).thenAnswer(invocation -> Files.newInputStream(source));
        return files;
    }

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
