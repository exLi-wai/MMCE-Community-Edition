package com.lw.modularmachine.machine.factory.thread;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FactoryThreadAdmissionTest {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:thread_admission");

    @Test
    void zeroExtraQuotaRetainsCoreStartsDespiteEarlierOrOccupiedExtraThreads() {
        var preset = new FactoryThreadPreset(List.of(core("z_core")), 0);
        var configured = new FactoryScheduler(List.of(thread("a_retained_extra"), thread("z_core")));

        assertFalse(configured.startAllowed(preset, "a_retained_extra", Set.of(), 1));
        assertTrue(configured.startAllowed(preset, "z_core", Set.of(), 1));
        assertTrue(configured.startAllowed(preset, "z_core", Set.of("a_retained_extra"), 1));
    }

    @Test
    void extraStartsUseOnlyExtraSlotsAndRetainedOccupiedExtrasStillConsumeTheirQuota() {
        var preset = new FactoryThreadPreset(List.of(core("y_core"), core("z_core")), 1);
        var configured = new FactoryScheduler(
                List.of(thread("a_extra"), thread("b_retained_extra"), thread("y_core"), thread("z_core")));

        assertTrue(configured.startAllowed(preset, "a_extra", Set.of("y_core", "z_core"), 3));
        assertFalse(configured.startAllowed(preset, "b_retained_extra", Set.of(), 3));
        assertFalse(configured.startAllowed(preset, "a_extra", Set.of("b_retained_extra"), 3));
        assertTrue(configured.startAllowed(preset, "z_core", Set.of("a_extra", "y_core"), 3));
    }

    @Test
    void nativeTotalQuotaKeepsCoreAndExtraStartsInTheSamePool() {
        var preset = new FactoryThreadPreset(List.of(core("z_core")));
        var configured = new FactoryScheduler(List.of(thread("a_extra"), thread("z_core")));

        assertTrue(configured.startAllowed(preset, "a_extra", Set.of(), 1));
        assertFalse(configured.startAllowed(preset, "z_core", Set.of(), 1));
        assertFalse(configured.startAllowed(preset, "a_extra", Set.of("z_core"), 1));
    }

    @Test
    void replacingTheDefinitionChangesClassificationWithoutCachingPaidOrStartingOccupancy() {
        var scheduler = new FactoryScheduler(List.of(thread("c"), thread("a"), thread("b")));
        var initial = new FactoryThreadPreset(List.of(core("b")), 1);
        var changed = new FactoryThreadPreset(List.of(core("a"), core("c")), 1);
        assertEquals(2, scheduler.extraThreads(initial));
        assertFalse(scheduler.startAllowed(initial, "c", Set.of(), 2));
        assertTrue(scheduler.startAllowed(initial, "a", Set.of(), 2));
        assertFalse(scheduler.startAllowed(initial, "a", Set.of("c"), 2));
        scheduler = scheduler.replace(scheduler.channel("c").withPriority(50));
        assertEquals(1, scheduler.extraThreads(changed));
        assertTrue(scheduler.startAllowed(changed, "c", Set.of("b", "a"), 3));
        assertTrue(scheduler.startAllowed(changed, "b", Set.of("b"), 3));
        assertFalse(scheduler.startAllowed(changed, "missing", Set.of(), 3));
        assertEquals(2, scheduler.extraThreads(initial));
        assertFalse(scheduler.startAllowed(initial, "c", Set.of(), 2));
    }

    private static FactoryThreadPreset.Thread core(String id) {
        return new FactoryThreadPreset.Thread(id, null, true, 0, 1, Set.of(), true);
    }

    private static FactoryThreadState thread(String id) {
        return new FactoryThreadPreset.Thread(id, null, true, 0, 1).instantiate(MACHINE);
    }
}
