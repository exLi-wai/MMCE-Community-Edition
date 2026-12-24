package com.lw.modularmachine.machine.structure.definition;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.DefinitionNames;
import com.lw.modularmachine.config.MachineVariableDefaults;

import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.loading.FMLPaths;

import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;

/** Config directory and path-to-ID mapping for machine definitions. */
public final class MachineDefinitionConfig {

    private MachineDefinitionConfig() {}

    public static Path directory() {
        return FMLPaths.CONFIGDIR.get().resolve("modularmachinery/machinery").toAbsolutePath().normalize();
    }

    /**
     * Fresh instances have no machine directory; the directory itself is the
     * production entry point, so it is created here and an empty directory simply
     * means "no machines".
     */
    public static Path ensureDirectory() {
        Path root = directory();
        try {
            Files.createDirectories(root);
            MachineVariableDefaults.ensure();
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot create machine definition directory " + root, failure);
        }
        return root;
    }

    public static ResourceLocation id(Path relative) {
        if (relative.isAbsolute()) {
            throw new JsonParseException("Expected a relative machine definition path");
        }
        var segments = new ArrayList<String>();
        for (Path segment : relative) {
            String label = segment.toString().toLowerCase(Locale.ROOT);
            if (label.equals(".") || label.equals("..")) {
                throw new JsonParseException(relative + ": Invalid machine definition path");
            }
            segments.add(label);
        }
        String fileName = segments.remove(segments.size() - 1);
        if (!fileName.endsWith(".json") || fileName.length() == ".json".length()) {
            throw new JsonParseException(relative + ": Machine definition files must end in .json");
        }
        segments.add(fileName.substring(0, fileName.length() - ".json".length()));
        String namespace = ModularMachine.MODID;
        if (segments.size() > 1 && ResourceLocation.isValidNamespace(segments.get(0))) {
            namespace = segments.remove(0);
        }
        segments.replaceAll(MachineDefinitionConfig::resourceSegment);
        return ResourceLocation.fromNamespaceAndPath(namespace, String.join("/", segments));
    }

    /**
     * Preserve existing IDs. Encode only labels that cannot be used verbatim by
     * Minecraft.
     */
    private static String resourceSegment(String label) {
        if (ResourceLocation.isValidPath(label)) {
            return label;
        }
        if (!DefinitionNames.validLabel(label)) {
            throw new JsonParseException("Invalid machine file or directory name: " + label);
        }
        // Hash the lowercased segment, independent of the root, path separator and file
        // contents.
        return "named_" + MachineDefinitionFiles.hash(label.getBytes(StandardCharsets.UTF_8)).substring(0, 32);
    }
}
