package com.lw.modularmachine.machine.structure.definition;

import com.lw.modularmachine.util.json.JsonIO;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MachineDefinitionFilesTest {

    @Test
    void loadingSkipsBrokenSiblingsButEditingStillRejectsThem(@TempDir Path root) throws IOException {
        var target = Files.writeString(root.resolve("target.json"), "{}");
        Files.writeString(root.resolve("bad.json"), "{");
        var edit = new MachineDefinitionFiles.Replacement(target, new JsonObject(), 2);

        assertEquals(1, MachineDefinitionFiles.readDefinitions(root, null).roots().size());
        assertThrows(JsonParseException.class, () -> MachineDefinitionFiles.readDefinitions(root, edit));
    }

    @Test
    void compactUploadAndPrettyFileDecodeToTheSameDefinition() throws IOException {
        var root = new JsonObject();
        root.addProperty("translation_key", "熔炼");
        byte[] upload = JsonIO.compact(root).getBytes(StandardCharsets.UTF_8);
        byte[] file = MachineDefinitionFiles.encode(root);

        assertArrayEquals("{\"translation_key\":\"熔炼\"}".getBytes(StandardCharsets.UTF_8), upload);
        assertArrayEquals("{\n  \"translation_key\": \"熔炼\"\n}\n".getBytes(StandardCharsets.UTF_8), file);
        assertEquals(root, MachineDefinitionFiles.parse(upload, "selection upload"));
        assertEquals(root, MachineDefinitionFiles.parse(file, "machine.json"));
    }

    @Test
    void rejectsMalformedUtf8InsideAStringAndReportsTheSource() {
        byte[] bytes = "{\"a\":\"x\"}".getBytes(StandardCharsets.UTF_8);
        bytes[6] = (byte) 0xff;
        var error = assertThrows(JsonParseException.class, () -> MachineDefinitionFiles.parse(bytes, "broken.json"));

        assertEquals("broken.json: Failed reading JSON", error.getMessage());
    }

    @Test
    void reportsNonObjectRootsSeparatelyFromSyntaxErrors() {
        var error = assertThrows(
                JsonParseException.class,
                () -> MachineDefinitionFiles.parse("[]".getBytes(StandardCharsets.UTF_8), "blocks.var.json"));

        assertEquals("blocks.var.json: Expected machine/variable JSON object", error.getMessage());
    }
}
