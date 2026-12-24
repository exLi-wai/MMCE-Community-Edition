package com.lw.modularmachine.integration.kubejs.machine;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class KubeJSMachineTranslationTest {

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
