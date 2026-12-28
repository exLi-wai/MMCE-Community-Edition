package com.lw.modularmachine.registry;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.util.json.JsonIO;

import net.minecraft.data.CachedOutput;
import net.minecraft.data.DataProvider;
import net.minecraft.data.PackOutput;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.neoforged.neoforge.common.data.ExistingFileHelper;

import com.google.common.hash.Hashing;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import java.io.FileNotFoundException;
import java.io.IOException;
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
        var path = languageFile();
        var translations = new TreeMap<String, String>();
        boolean generated = Files.isRegularFile(path);
        try {
            byte[] source = generated ? Files.readAllBytes(path) : readBundledTranslations();
            if (source != null && !readTranslations(source, translations)) {
                if (generated) {
                    // Datagen purges unclaimed files. Keep the original bytes for manual repair.
                    cache.writeIfNeeded(path, source, Hashing.sha1().hashBytes(source));
                }
                return CompletableFuture.completedFuture(null);
            }
        } catch (IOException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        catalog.defaults(locale).forEach(translations::putIfAbsent);
        translations.putAll(catalog.translations(locale));

        var json = new JsonObject();
        translations.forEach(json::addProperty);
        return DataProvider.saveStable(cache, json, path);
    }

    @Override
    public String getName() {
        return "MMCE language " + locale;
    }

    private boolean readTranslations(byte[] source, Map<String, String> translations) {
        try {
            var json = JsonIO.parseUtf8(source);
            if (!json.isJsonObject()) {
                ModularMachine.LOGGER.warn("Skipping language file {}. Expected a JSON object", locale);
                return false;
            }
            json.getAsJsonObject().entrySet().forEach(entry -> {
                var value = entry.getValue();
                if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                    translations.put(entry.getKey(), value.getAsString());
                }
            });
            return true;
        } catch (JsonParseException invalid) {
            ModularMachine.LOGGER.warn("Skipping invalid language JSON for {} ({})", locale, invalid.getMessage());
            return false;
        }
    }

    private byte[] readBundledTranslations() throws IOException {
        var location = ResourceLocation.fromNamespaceAndPath("mmcece", "lang/" + locale + ".json");
        try (var input = existingFiles.getResource(location, PackType.CLIENT_RESOURCES).open()) {
            return input.readAllBytes();
        } catch (FileNotFoundException exception) {
            return null;
        }
    }

    private Path languageFile() {
        return output.getOutputFolder(PackOutput.Target.RESOURCE_PACK)
                .resolve("mmcece")
                .resolve("lang")
                .resolve(locale + ".json");
    }
}
