package com.lw.modularmachine.registry;

import net.minecraft.data.CachedOutput;
import net.minecraft.data.DataProvider;
import net.minecraft.data.PackOutput;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.neoforged.neoforge.common.data.ExistingFileHelper;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;

/** Merges hand-maintained language entries with translations declared in registration chains. */
final class MachineLanguageProvider implements DataProvider {

    private final PackOutput output;
    private final ExistingFileHelper existingFiles;
    private final MachineLanguageCatalog catalog;
    private final String locale;

    MachineLanguageProvider(PackOutput output, ExistingFileHelper existingFiles, MachineLanguageCatalog catalog, String locale) {
        this.output = output;
        this.existingFiles = existingFiles;
        this.catalog = catalog;
        this.locale = locale;
    }

    @Override
    public CompletableFuture<?> run(CachedOutput cache) {
        var translations = readExistingTranslations();
        catalog.defaults(locale).forEach(translations::putIfAbsent);
        translations.putAll(catalog.translations(locale));

        var json = new JsonObject();
        translations.forEach(json::addProperty);
        return DataProvider.saveStable(cache, json, languageFile());
    }

    @Override
    public String getName() {
        return "MMCE language " + locale;
    }

    private Map<String, String> readExistingTranslations() {
        var translations = new TreeMap<String, String>();
        Path previousOutput = languageFile();
        if (Files.isRegularFile(previousOutput)) {
            try (var reader = Files.newBufferedReader(previousOutput, StandardCharsets.UTF_8)) {
                readTranslations(reader, translations);
            } catch (IOException exception) {
                throw new IllegalStateException("Could not read generated " + locale + " translations", exception);
            }
            return translations;
        }

        var location = ResourceLocation.fromNamespaceAndPath("mmcece", "lang/" + locale + ".json");
        try {
            var resource = existingFiles.getResource(location, PackType.CLIENT_RESOURCES);
            try (var reader = new InputStreamReader(resource.open(), StandardCharsets.UTF_8)) {
                readTranslations(reader, translations);
            }
        } catch (FileNotFoundException exception) {
            return translations;
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read existing " + locale + " translations", exception);
        }
        return translations;
    }

    private Path languageFile() {
        return output.getOutputFolder(PackOutput.Target.RESOURCE_PACK)
                .resolve("mmcece")
                .resolve("lang")
                .resolve(locale + ".json");
    }

    private static void readTranslations(Reader reader, Map<String, String> translations) {
        JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
        json.entrySet().forEach(entry -> {
            if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isString()) {
                translations.put(entry.getKey(), entry.getValue().getAsString());
            }
        });
    }
}
