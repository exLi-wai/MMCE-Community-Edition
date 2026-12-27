package com.lw.modularmachine.client.preview.render;

import net.minecraft.world.phys.Vec3;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PreviewMeshRetentionTest {

    @Test
    void idleBudgetIncludesTransparentCpuCopiesAndContainerOverhead() {
        var page = new SectionMeshPage(null, true, null, Vec3.ZERO, new int[24]);
        var mesh = new SectionMeshCache.Mesh(List.of(page), Vec3.ZERO, 1200);

        assertEquals(1200 + 64 + 128 + 24 * Integer.BYTES + 3 * Float.BYTES + 24, PreviewMeshRetention.estimatedIdleBytes(Map.of(1L, mesh), 1200));
    }

    @Test
    void idleBudgetSaturatesInsteadOfWrapping() {
        var mesh = new SectionMeshCache.Mesh(List.of(), Vec3.ZERO, 0);

        assertEquals(Long.MAX_VALUE, PreviewMeshRetention.estimatedIdleBytes(Map.of(1L, mesh), Long.MAX_VALUE));
    }
}
