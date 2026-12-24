package com.lw.modularmachine.machine.selection;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ExportFilenameTest {

    @Test
    void longestNumberedStemRemainsAnAppendTarget() {
        String base = "a".repeat(96);
        String stem = RangedSelectionExportFile.numberedName(base, Long.MAX_VALUE);
        assertEquals(116, stem.length());
        assertEquals(base + "_" + Long.MAX_VALUE, stem);
        assertEquals(stem, RangedSelectionExportFile.targetName(stem + ".json"));
        assertThrows(IllegalArgumentException.class, () -> RangedSelectionExportFile.numberedName(base + "a", 0));
    }
}
