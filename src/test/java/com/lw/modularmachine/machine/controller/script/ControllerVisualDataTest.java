package com.lw.modularmachine.machine.controller.script;

import net.minecraft.nbt.CompoundTag;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ControllerVisualDataTest {

    @Test
    void malformedVisualJsonIsIgnoredAndTheNextValidUpdateStillLoads() {
        var root = new CompoundTag();
        var data = new CompoundTag();
        root.put("controller_visual_data", data);
        data.putInt("schema", 1);
        data.putString("machine", "test:press");
        data.putLong("revision", 3);
        data.putByteArray("custom_data", "{\"bad\":".getBytes(StandardCharsets.UTF_8));
        assertNull(ControllerVisualData.load(root));

        data.putByteArray("custom_data", "{\"value\":7}".getBytes(StandardCharsets.UTF_8));
        assertEquals("{\"value\":7}", ControllerVisualData.load(root).customData());
    }
}
