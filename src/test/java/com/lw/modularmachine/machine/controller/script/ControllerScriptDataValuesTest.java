package com.lw.modularmachine.machine.controller.script;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ControllerScriptDataValuesTest {

    @Test
    void canonicalDataRetainsNullMembersAndUnescapedText() {
        String data = ControllerScriptDataValues.canonicalData("""
                { "name": "<熔炼>&", "missing": null }
                """);

        assertEquals("{\"name\":\"<熔炼>&\",\"missing\":null}", data);
    }

    @Test
    void rejectsDuplicateKeysAndLenientSyntaxBeforeBuildingTheObject() {
        assertThrows(IllegalArgumentException.class, () -> ControllerScriptDataValues.canonicalData("{\"a\":1,\"a\":2}"));
        assertThrows(IllegalArgumentException.class, () -> ControllerScriptDataValues.canonicalData("{a:1}"));
    }
}
