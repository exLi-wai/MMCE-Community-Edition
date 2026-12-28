package com.lw.modularmachine.machine.structure.definition;

import com.lw.modularmachine.util.json.JsonIO;

import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.mojang.logging.LogUtils;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;

/**
 * Internal disk discovery, size limits and variable interpretation for startup,
 * reload and editing.
 */
public final class MachineDefinitionFiles {

    private static final Logger LOGGER = LogUtils.getLogger();
    public static final long MAX_FILE_BYTES = 67_108_864L;
    public static final long MAX_TOTAL_BYTES = 1_073_741_824L;

    public static final class DirectorySizeLimitException extends IllegalStateException {

        private DirectorySizeLimitException(Path file) {
            super(file + ": Machine definitions exceed the " + MAX_TOTAL_BYTES + "-byte directory size budget");
        }
    }

    public record Variables(Map<String, List<String>> values, String hash) {

        public Variables {
            var copy = new LinkedHashMap<String, List<String>>();
            values.forEach((key, value) -> copy.put(key, List.copyOf(value)));
            values = Map.copyOf(copy);
        }

        public JsonObject expand(JsonObject root, String source) {
            return MachineDefinitionVariables.from(values).expandParts(root, source);
        }

        /**
         * Expands an exclusively owned compilation input after freezing the raw output.
         */
        public void expandInPlace(JsonObject root, String source) {
            MachineDefinitionVariables.from(values).expandPartsInPlace(root, source);
        }
    }

    private MachineDefinitionFiles() {}

    /**
     * The caller transfers the raw replacement to the variable expander after
     * encoding it for publication.
     */
    public record Replacement(Path file, JsonObject root, int encodedSize) {

        public Replacement {
            if (encodedSize < 0 || encodedSize > MAX_FILE_BYTES) {
                throw new JsonParseException(file + ": Machine definition size limit exceeded");
            }
        }
    }

    public record DirectoryDefinitions(
                                       Map<ResourceLocation, JsonElement> roots,
                                       Map<Path, String> siblingHashes,
                                       String variablesHash) {

        /** The publisher verifies the target itself under its write lock. */
        public void verifySiblings(Path root, Path target) throws IOException {
            var files = jsonFiles(root);
            var siblings = files.stream().filter(file -> !variable(file) && !file.equals(target)).toList();
            if (siblings.size() != siblingHashes.size() || !siblingHashes.keySet().containsAll(siblings) || !readVariables(root, files, ReadMode.VALIDATE_EDIT).hash().equals(variablesHash)) {
                throw new IOException("Machine definitions or variables changed during validation; retry the export");
            }
            for (var file : siblings) {
                if (!hash(read(file, LinkOption.NOFOLLOW_LINKS)).equals(siblingHashes.get(file))) {
                    throw new IOException("Machine definition changed during validation: " + file);
                }
            }
        }
    }

    private enum ReadMode {
        LOAD,
        VALIDATE_EDIT
    }

    /** Loading skips broken files. A pending edit still requires a fully verified directory. */
    public static DirectoryDefinitions readDefinitions(Path root, @Nullable Replacement replacement) throws IOException {
        var files = jsonFiles(root);
        var machines = files.stream().filter(file -> !variable(file)).toList();
        validateMachineFiles(machines, replacement);
        var mode = replacement == null ? ReadMode.LOAD : ReadMode.VALIDATE_EDIT;
        var variables = readVariables(root, files, mode);
        var roots = new LinkedHashMap<ResourceLocation, JsonElement>();
        var siblingHashes = new LinkedHashMap<Path, String>();
        long remainingBytes = MAX_TOTAL_BYTES;
        for (var file : machines) {
            try {
                var id = MachineDefinitionConfig.id(root.relativize(file));
                JsonObject json;
                if (replacement != null && file.equals(replacement.file())) {
                    remainingBytes = claimDirectoryBytes(file, remainingBytes, replacement.encodedSize());
                    json = replacement.root();
                } else {
                    var bytes = readMachine(file, remainingBytes);
                    remainingBytes -= bytes.length;
                    json = parse(bytes, file.toString());
                    if (replacement != null) {
                        siblingHashes.put(file, hash(bytes));
                    }
                }
                variables.expandInPlace(json, file.toString());
                if (roots.putIfAbsent(id, json) != null) {
                    throw new JsonParseException("Duplicate machine definition " + id);
                }
            } catch (IOException | RuntimeException invalid) {
                if (mode == ReadMode.VALIDATE_EDIT || invalid instanceof DirectorySizeLimitException) {
                    throw invalid;
                }
                warnSkipped(file.toString(), invalid);
            }
        }
        return new DirectoryDefinitions(Map.copyOf(roots), Map.copyOf(siblingHashes), variables.hash());
    }

    /**
     * Validates the directory budget before startup processes its ordered machine
     * files.
     */
    public static List<Path> startupMachineFiles(Path root) throws IOException {
        var sizes = new TreeMap<Path, Long>(Comparator.comparing(path -> root.relativize(path).toString()));
        Files.walkFileTree(root, new SimpleFileVisitor<>() {

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                if (attributes.isRegularFile() && isMachineFile(file)) {
                    sizes.put(file, attributes.size());
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException failure) throws IOException {
                if (file.equals(root)) {
                    throw failure;
                }
                if (failure instanceof NoSuchFileException) {
                    return FileVisitResult.CONTINUE;
                }
                if (!isMachineFile(file)) {
                    throw failure;
                }
                // walkFileTree also reports directory-open failures here. Only retry a
                // confirmed regular file.
                try {
                    var attributes = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    if (attributes.isRegularFile()) {
                        return visitFile(file, attributes);
                    }
                } catch (NoSuchFileException removed) {
                    return FileVisitResult.CONTINUE;
                }
                throw failure;
            }
        });

        long remainingBytes = MAX_TOTAL_BYTES;
        for (var entry : sizes.entrySet()) {
            remainingBytes = claimMachineFile(entry.getKey(), remainingBytes, entry.getValue());
        }

        return List.copyOf(sizes.keySet());
    }

    private static boolean isMachineFile(Path file) {
        return file.getFileName().toString().endsWith(".json") && !variable(file);
    }

    private static void validateMachineFiles(List<Path> machines, @Nullable Replacement replacement) throws IOException {
        if (replacement != null && !machines.contains(replacement.file())) {
            throw new IOException("The selected machine file no longer exists: " + replacement.file());
        }
        long remainingBytes = MAX_TOTAL_BYTES;
        for (var file : machines) {
            long bytes = replacement != null && file.equals(replacement.file()) ? replacement.encodedSize() : Files
                    .size(file);
            remainingBytes = claimMachineFile(file, remainingBytes, bytes);
        }
    }

    private static long claimMachineFile(Path file, long remainingBytes, long bytes) {
        // Oversized files are reported individually when read. Startup skips them.
        return bytes > MAX_FILE_BYTES ? remainingBytes : claimDirectoryBytes(file, remainingBytes, bytes);
    }

    private static long claimDirectoryBytes(Path file, long remainingBytes, long bytes) {
        if (bytes > remainingBytes) {
            throw new DirectorySizeLimitException(file);
        }

        return remainingBytes - bytes;
    }

    /**
     * Recheck the prospective directory under the editor/export publication lock.
     */
    public static void verifyPublicationSize(Path root, Path target, long bytes) throws IOException {
        if (bytes < 0 || bytes > MAX_FILE_BYTES) {
            throw new IOException("Invalid machine export size");
        }
        long remaining = MAX_TOTAL_BYTES - bytes;
        for (var file : jsonFiles(root)) {
            if (!file.equals(target) && !variable(file)) {
                long size = Files.size(file);
                if (size > MAX_FILE_BYTES || size > remaining) {
                    throw new IOException(file + ": Machine directory exceeds its size budget");
                }
                remaining -= size;
            }
        }
    }

    public static List<Path> jsonFiles(Path root) throws IOException {
        try (var paths = Files.walk(root)) {
            return paths.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(path -> root.relativize(path).toString())).toList();
        }
    }

    public static boolean variable(Path path) {
        return path.getFileName().toString().endsWith(".var.json");
    }

    public static Variables readVariables(Path root, List<Path> files) throws IOException {
        return readVariables(root, files, ReadMode.LOAD);
    }

    private static Variables readVariables(Path root, List<Path> files, ReadMode mode) throws IOException {
        var digest = digest();
        var values = new LinkedHashMap<String, List<String>>();
        long remainingBytes = MAX_TOTAL_BYTES;
        for (var file : files) {
            if (!variable(file)) {
                continue;
            }
            try {
                var bytes = read(file, remainingBytes, LinkOption.NOFOLLOW_LINKS);
                remainingBytes -= bytes.length;
                // Even a malformed file must participate in the editor's change detection.
                digest.update(root.relativize(file).toString().getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(bytes);
                digest.update((byte) 0);
                var parsed = MachineDefinitionVariables.parse(parse(bytes, file.toString()), file.toString());
                values.putAll(parsed.values());
            } catch (IOException | RuntimeException invalid) {
                if (mode == ReadMode.VALIDATE_EDIT || invalid instanceof DirectorySizeLimitException) {
                    throw invalid;
                }
                warnSkipped(file.toString(), invalid);
            }
        }
        return new Variables(values, HexFormat.of().formatHex(digest.digest()));
    }

    public static void warnSkipped(String source, Exception invalid) {
        if (invalid instanceof CancellationException cancelled) {
            throw cancelled;
        }
        Throwable cause = invalid.getCause() == null ? invalid : invalid.getCause();
        String reason = Objects.toString(cause.getMessage(), cause.getClass().getSimpleName());
        String prefix = source + ": ";
        LOGGER.warn("Skipping invalid machine JSON {}: {}", source, reason.startsWith(prefix) ? reason.substring(prefix.length()) : reason);
    }

    public static byte[] read(Path path) throws IOException {
        return read(path, new LinkOption[0]);
    }

    public static byte[] read(Path path, LinkOption... options) throws IOException {
        return read(path, Long.MAX_VALUE, options);
    }

    public static byte[] readMachine(Path path, long remainingBytes) throws IOException {
        return read(path, remainingBytes, LinkOption.NOFOLLOW_LINKS);
    }

    private static byte[] read(Path path, long remainingBytes, LinkOption... options) throws IOException {
        long limit = Math.min(MAX_FILE_BYTES, remainingBytes);
        long size = Files.size(path);
        if (size > limit) {
            throw sizeLimitExceeded(path, size);
        }
        byte[] bytes;
        try (var input = Files.newInputStream(path, options)) {
            bytes = input.readNBytes(Math.toIntExact(limit + 1));
        }
        if (bytes.length > limit) {
            throw sizeLimitExceeded(path, bytes.length);
        }
        return bytes;
    }

    private static RuntimeException sizeLimitExceeded(Path path, long size) {
        if (size > MAX_FILE_BYTES) {
            return new JsonParseException(path + ": Machine definition size limit exceeded");
        }

        return new DirectorySizeLimitException(path);
    }

    public static JsonObject parse(byte[] bytes, String source) {
        JsonElement parsed;
        try {
            parsed = JsonIO.parseUtf8(bytes);
        } catch (JsonParseException invalid) {
            throw new JsonParseException(source + ": Failed reading JSON", invalid);
        }
        if (!parsed.isJsonObject()) {
            throw new JsonParseException(source + ": Expected machine/variable JSON object");
        }
        return parsed.getAsJsonObject();
    }

    /** The final newline counts towards the file budget and the published hash. */
    public static byte[] encode(JsonObject root) throws IOException {
        byte[] bytes = (JsonIO.pretty(Objects.requireNonNull(root)) + "\n").getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_FILE_BYTES) {
            throw new IOException("The exported machine exceeds the file size budget");
        }

        return bytes;
    }

    public static String hash(byte[] bytes) {
        return HexFormat.of().formatHex(digest().digest(bytes));
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
