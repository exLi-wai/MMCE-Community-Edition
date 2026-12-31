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
        var translations = new TreeMap<>(catalog.defaults(locale));
        try {
            byte[] previous = Files.isRegularFile(path) ? Files.readAllBytes(path) : null;
            // Validate the old output for safe replacement, never use it as a translation source.
            if (previous != null && parseTranslations(previous, "generated") == null) {
                return preserveOutput(cache, path, previous);
            }
            byte[] source = readBundledTranslations();
            if (source != null) {
                var manual = parseTranslations(source, "bundled");
                if (manual == null) {
                    return preserveOutput(cache, path, previous);
                }
                manual.entrySet().forEach(entry -> translations.put(entry.getKey(), entry.getValue().getAsString()));
            }
        } catch (IOException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        translations.putAll(catalog.translations(locale));

        var json = new JsonObject();
        translations.forEach(json::addProperty);
        return DataProvider.saveStable(cache, json, path);
    }

    @Override
    public String getName() {
        return "MMCE language " + locale;
    }

    private static CompletableFuture<?> preserveOutput(CachedOutput cache, Path path, byte[] previous) throws IOException {
        if (previous != null) {
            // Datagen purges unclaimed files. Keep the original bytes for manual repair.
            cache.writeIfNeeded(path, previous, Hashing.sha1().hashBytes(previous));
        }
        return CompletableFuture.completedFuture(null);
    }

    private JsonObject parseTranslations(byte[] source, String origin) {
        try {
            var json = JsonIO.parseUtf8(source);
            if (!json.isJsonObject()) {
                throw new JsonParseException("Expected a JSON object");
            }
            for (var entry : json.getAsJsonObject().entrySet()) {
                var value = entry.getValue();
                if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                    throw new JsonParseException("Expected a string for " + entry.getKey());
                }
            }
            return json.getAsJsonObject();
        } catch (JsonParseException invalid) {
            ModularMachine.LOGGER.warn("Skipping invalid {} language JSON for {} ({})", origin, locale, invalid.getMessage());
            return null;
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
