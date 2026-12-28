package com.lw.modularmachine.integration.kubejs.machine;

import com.lw.modularmachine.machine.structure.definition.MachineDefinitionConfig;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionScripts;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mockStatic;

class KubeJSMachineTranslationTest {

    @Test
    void invalidSiblingDoesNotBlockEditingAValidMachine(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("broken.json"), "{");
        Files.writeString(directory.resolve("broken.var.json"), "[");
        Files.writeString(directory.resolve("valid.json"), """
                {"parts":[{"offset":[1,0,0],"block":"item_input"}]}
                """);
        var session = KubeJSMachineBuilder.begin();
        try (var config = mockStatic(
                MachineDefinitionConfig.class,
                call -> call.getMethod().getName().equals("directory") ? directory : call.callRealMethod());
                var scripts = mockStatic(MachineDefinitionScripts.class)) {
            var builder = KubeJSMachineBuilder.getBuilder("mmcece:valid");
            assertSame(builder, builder.setMaxParallelism(2).build());
        } finally {
            session.abort();
        }
    }

    @Test
    void oversizedScriptKeyFailsBeforeLookingUpTheStartupMachine() {
        var session = KubeJSMachineBuilder.begin();
        try {
            var failure = assertThrows(
                    IllegalArgumentException.class,
                    () -> KubeJSMachineBuilder.registerMachine("test:script_machine", "x".repeat(513)));
            assertTrue(failure.getMessage().contains("test:script_machine: $.translation_key"));
            assertTrue(failure.getMessage().contains("513"));
            assertTrue(failure.getMessage().contains("512"));
        } finally {
            session.abort();
        }
    }
}
