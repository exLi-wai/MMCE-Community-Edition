package com.lw.modularmachine.machine.selection;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class MachineDefinitionFileStoreTest {

    @Test
    void brokenFilesStayOutOfTheListButStillCountForChangeDetection(@TempDir Path directory) throws IOException {
        var root = directory.toRealPath();
        var broken = Files.writeString(root.resolve("bad.json"), "{");
        Files.writeString(root.resolve("wrong_key.json"), "{\"translation_key\":[]}");
        Files.writeString(root.resolve("invalid.var.json"), "[");
        var good = Files.writeString(root.resolve("good.json"), "{}");

        var catalog = MachineDefinitionFileStore.scan(root);
        assertEquals(1, catalog.entries().size());
        var entry = catalog.entries().getFirst();
        assertEquals(good, MachineDefinitionFileStore.read(catalog, entry.token()).file());
        Files.writeString(broken, "[]");
        assertNotEquals(catalog.directoryHash(), MachineDefinitionFileStore.scan(root).directoryHash());
        Files.writeString(broken, "{}");
        assertEquals(2, MachineDefinitionFileStore.scan(root).entries().size());
    }
}
