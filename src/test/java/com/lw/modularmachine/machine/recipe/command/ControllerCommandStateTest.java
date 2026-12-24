package com.lw.modularmachine.machine.recipe.command;

import com.lw.modularmachine.api.recipe.RecipeCommandActions.Action;
import com.lw.modularmachine.api.recipe.RecipeCommandActions.Source;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents.Type;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ControllerCommandStateTest {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_command_machine");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:test_command_recipe");

    @Test
    void claimedStartDoesNotReplayAfterPersistence() {
        var state = new ControllerCommandState();
        var request = pending(Type.STARTED, UUID.randomUUID(), 0, 10);
        assertEquals(ControllerCommandState.Admission.ACCEPTED, state.enqueue(request));
        assertEquals(request, state.claim());
        var restored = ControllerCommandState.load(state.save(false));
        assertTrue(restored.valid());
        assertFalse(restored.hasPending());
        assertEquals(ControllerCommandState.Admission.DUPLICATE, restored.enqueue(request));
        assertEquals(1, restored.status().claimed());
    }

    @Test
    void worldSaveRetainsOutboxButItemRestoreOnlyRetainsMarkers() {
        var state = new ControllerCommandState();
        var request = pending(Type.STARTED, UUID.randomUUID(), 0, 10);
        state.enqueue(request);
        var restored = ControllerCommandState.load(state.save(false));
        assertTrue(restored.hasPending());
        assertEquals(request, restored.claim());
        var item = new CompoundTag();
        item.put(ControllerCommandState.NBT_KEY, state.save(false));
        ControllerCommandState.sanitizeItemData(item);
        var placed = ControllerCommandState.load(item.get(ControllerCommandState.NBT_KEY));
        assertTrue(placed.valid());
        assertFalse(placed.hasPending());
        assertEquals(ControllerCommandState.Admission.DUPLICATE, placed.enqueue(request));
    }

    @Test
    void unfilteredCommandsRestoreTheFullRunRecipeId() {
        var state = new ControllerCommandState();
        var requests = new ArrayList<ControllerCommandState.Pending>();
        for (int length : new int[] { 256, 257, 32767 }) {
            var request = unfilteredCommand(length);
            requests.add(request);
            assertEquals(ControllerCommandState.Admission.ACCEPTED, state.enqueue(request));
        }
        var restored = ControllerCommandState.load(state.save(false));
        assertTrue(restored.valid());
        for (var request : requests) {
            assertEquals(request, restored.claim());
            assertEquals(ControllerCommandState.Admission.DUPLICATE, restored.enqueue(request));
        }
        assertFalse(restored.hasPending());
    }

    @Test
    void malformedRunRecipeAndOversizedDeclarationStillQuarantineTheOutbox() {
        var state = new ControllerCommandState();
        var request = unfilteredCommand(257);
        state.enqueue(request);
        var saved = (CompoundTag) state.save(false);
        for (String invalid : new String[] { "r:" + "x".repeat(32766), "r:", "INVALID" }) {
            var malformed = saved.copy();
            malformed.getList("pending", Tag.TAG_COMPOUND).getCompound(0).putString("recipe", invalid);
            assertQuarantined(malformed);
        }
        var wrongType = saved.copy();
        wrongType.getList("pending", Tag.TAG_COMPOUND).getCompound(0).putInt("recipe", 1);
        assertQuarantined(wrongType);
        var oversizedFilter = saved.copy();
        oversizedFilter.getList("pending", Tag.TAG_COMPOUND).getCompound(0)
                .putString("filter_recipe", request.recipe().toString());
        assertQuarantined(oversizedFilter);
        Assertions.assertThrows(IllegalArgumentException.class, () -> unfilteredCommand(32768));
    }

    private static void assertQuarantined(CompoundTag saved) {
        var restored = ControllerCommandState.load(saved);
        assertFalse(restored.valid());
        assertFalse(restored.hasPending());
        assertEquals(saved, restored.save(false));
    }

    private static ControllerCommandState.Pending unfilteredCommand(int recipeIdLength) {
        var recipe = ResourceLocation.parse("r:" + "x".repeat(recipeIdLength - 2));
        return pending(Type.STARTED, UUID.randomUUID(), 0, 10, "all", recipe, Optional.empty());
    }

    @Test
    void partialItemOutboxCannotBeCompletedByVanillaRecursiveMerge() {
        var forged = new ControllerCommandState();
        forged.enqueue(pending(Type.STARTED, UUID.randomUUID(), 0, 10));
        var partial = (CompoundTag) forged.save(false);
        partial.remove("schema");
        partial.remove("claimed");
        var item = new CompoundTag();
        item.put(ControllerCommandState.NBT_KEY, partial);
        ControllerCommandState.sanitizeItemData(item);
        var freshBlockEntityData = new CompoundTag();
        freshBlockEntityData.put(ControllerCommandState.NBT_KEY, new ControllerCommandState().save(false));
        freshBlockEntityData.merge(item);
        var restored = ControllerCommandState.load(freshBlockEntityData.get(ControllerCommandState.NBT_KEY));
        assertFalse(restored.valid());
        assertFalse(restored.hasPending());
    }

    @Test
    void tickRetryIsDeduplicatedWhileLaterRepeatedProgressRemainsEligible() {
        var state = new ControllerCommandState();
        var run = UUID.randomUUID();
        var first = pending(Type.TICK, run, 10, 10);
        assertEquals(ControllerCommandState.Admission.ACCEPTED, state.enqueue(first));
        assertEquals(ControllerCommandState.Admission.DUPLICATE, state.enqueue(first));
        assertEquals(ControllerCommandState.Admission.ACCEPTED, state.enqueue(pending(Type.TICK, run, 10, 11)));
        state.retire(run);
        assertEquals(ControllerCommandState.Admission.DUPLICATE, state.enqueue(pending(Type.TICK, run, 10, 12)));
    }

    @Test
    void completedHistoryIsBoundedAfterClaimsResolve() {
        var state = new ControllerCommandState();
        for (int index = 0; index < 1000; index++) {
            var request = pending(Type.FINISHED, UUID.randomUUID(), 10, index);
            assertEquals(ControllerCommandState.Admission.ACCEPTED, state.enqueue(request));
            state.retire(request.run());
            assertEquals(request, state.claim());
        }
        assertFalse(state.hasPending());
        assertTrue(state.status().tracked() <= 256);
        assertEquals(1000, state.status().claimed());
        assertTrue(ControllerCommandState.load(state.save(false)).valid());
    }

    @Test
    void restoresBacklogAndProtectsLiveAndPendingMarks() {
        var state = new ControllerCommandState();
        var requests = new ArrayList<ControllerCommandState.Pending>();
        for (int i = 1; i <= 2100; i++) {
            var request = pending(Type.STARTED, UUID.randomUUID(), 0, 10);
            requests.add(request);
            assertEquals(ControllerCommandState.Admission.ACCEPTED, state.enqueue(request));
            if (i == 129 || i == 1000) {
                state = ControllerCommandState.load(state.save(false));
                assertEquals(i, state.status().pending());
            }
        }
        assertEquals(2100, state.status().tracked());
        assertFalse(state.deferProduction(31));
        for (int i = 0; i < 1000; i++) {
            state.retire(requests.get(i).run());
        }
        state = ControllerCommandState.load(state.save(false));
        assertEquals(2100, state.status().tracked());
        for (int i = 0; i < requests.size(); i++) {
            var request = requests.get(i);
            assertEquals(ControllerCommandState.Admission.DUPLICATE, state.enqueue(request));
            assertEquals(request, state.claim());
            if (i == 500) {
                state = ControllerCommandState.load(state.save(false));
            }
        }
        assertFalse(state.deferProduction(100));
        assertEquals(1356, state.status().tracked());
        assertEquals(2100, state.status().claimed());
    }

    @Test
    void drainingThousandCommandBurstDoesNotPauseProduction() {
        var state = new ControllerCommandState();
        var run = UUID.randomUUID();
        for (int i = 0; i < 1000; i++) {
            state.enqueue(pending(Type.STARTED, run, 0, 0, "burst_" + i));
        }
        for (int tick = 0; tick < 125; tick++) {
            if (tick == 53) {
                state = ControllerCommandState.load(state.save(false));
            }
            assertFalse(state.deferProduction(tick));
            for (int i = 0; i < 8; i++) {
                assertEquals(pending(Type.STARTED, run, 0, 0, "burst_" + (tick * 8 + i)), state.claim());
            }
        }
        assertFalse(state.hasPending());
        assertEquals(1000, state.status().claimed());
    }

    @Test
    void overlappingBurstsDrainWithoutPausingAtWindowBoundaries() {
        var state = new ControllerCommandState();
        var run = UUID.randomUUID();
        int issued = 0;
        for (int tick = 0; tick < 500; tick++) {
            assertFalse(state.deferProduction(tick), "Unexpected pause at tick " + tick);
            if (tick == 0 || tick == 19 || tick == 39 || tick == 60) {
                for (int i = 0; i < 1000; i++) {
                    var request = pending(Type.STARTED, run, 0, tick, "burst_" + issued++);
                    assertEquals(ControllerCommandState.Admission.ACCEPTED, state.enqueue(request));
                }
            }
            for (int i = 0; i < 8; i++) {
                state.claim();
            }
        }
        assertEquals(4000, state.status().claimed());
        assertFalse(state.hasPending());
    }

    @Test
    void recurringOverloadWithIdleTicksStillTriggersBackpressure() {
        var state = new ControllerCommandState();
        var run = UUID.randomUUID();
        int issued = 0;
        boolean paused = false;
        for (int tick = 0; tick < 240; tick++) {
            if (state.deferProduction(tick)) {
                paused = true;
            } else if (tick % 10 == 0) {
                for (int i = 0; i < 90; i++) {
                    state.enqueue(pending(Type.STARTED, run, 0, tick, "recurring_" + issued++));
                }
            }
            for (int i = 0; i < 8 && state.hasPending(); i++) {
                state.claim();
            }
        }
        assertTrue(paused);
        assertEquals(issued, state.status().claimed() + state.status().pending());
        while (state.hasPending()) {
            state.claim();
        }
        assertFalse(state.deferProduction(240));
    }

    @Test
    void sustainedOverloadThrottlesAndRecoversAsClaimsCatchUp() {
        var state = new ControllerCommandState();
        var run = UUID.randomUUID();
        int issued = 0;
        int paused = 0;
        for (int tick = 0; tick < 250; tick++) {
            if (state.deferProduction(tick)) {
                paused++;
            } else {
                for (int i = 0; i < 12; i++) {
                    state.enqueue(pending(Type.STARTED, run, 0, tick, "load_" + issued++));
                }
            }
            for (int i = 0; i < 8 && state.hasPending(); i++) {
                state.claim();
            }
        }
        assertTrue(paused > 0);
        assertTrue(issued > 12 * 40);
        assertEquals(issued, state.status().claimed() + state.status().pending());
        while (state.hasPending()) {
            state.claim();
        }
        assertFalse(state.deferProduction(251));
    }

    @Test
    void periodicGrowthIsBoundedAcrossPhasesAndRecovers() {
        for (int period : new int[] { 19, 20, 21, 40 }) {
            simulate(8, period, period, true);
            simulate(7, period * 2, period, true);
            simulate(7, period, period, false);
            simulate(0, period * 8, period, false);
        }
        simulate(9, 0, 1, true);
        simulate(12, 0, 1, true);
        simulate(0, 90, 10, true);
    }

    private static void simulate(int base, int burst, int period, boolean overload) {
        var state = new ControllerCommandState();
        var run = UUID.randomUUID();
        int progress = 0;
        int issued = 0;
        for (int tick = 1; tick <= 4000; tick++) {
            if (!state.deferProduction(tick)) {
                int count = base + (++progress % period == 0 ? burst : 0);
                for (int i = 0; i < count; i++) {
                    var request = pending(Type.TICK, run, progress * 10, tick, "action_" + i);
                    assertEquals(ControllerCommandState.Admission.ACCEPTED, state.enqueue(request));
                    issued++;
                }
            }
            for (int i = 0; i < 8 && state.hasPending(); i++) {
                state.claim();
            }
            var status = state.status();
            assertEquals(issued, status.claimed() + status.pending());
            assertTrue(status.pending() < 500);
        }
        assertEquals(overload, progress < 4000);
        while (state.hasPending()) {
            state.claim();
        }
        assertFalse(state.deferProduction(4001));
        assertEquals(issued, state.status().claimed());
    }

    @Test
    void resumesWithWorkStillQueuedAndDoesNotPauseWhileHistoryDrains() {
        var state = new ControllerCommandState();
        var run = UUID.randomUUID();
        int tick = 1;
        while (tick < 200 && !state.deferProduction(tick)) {
            for (int i = 0; i < 12; i++) {
                state.enqueue(pending(Type.TICK, run, tick * 10, tick, "load_" + i));
            }
            for (int i = 0; i < 8; i++) {
                state.claim();
            }
            tick++;
        }
        assertTrue(state.deferProduction(tick));
        while (state.deferProduction(tick)) {
            for (int i = 0; i < 8 && state.hasPending(); i++) {
                state.claim();
            }
            tick++;
        }
        assertTrue(state.hasPending());
        state = ControllerCommandState.load(state.save(false));
        while (state.hasPending()) {
            assertFalse(state.deferProduction(tick));
            state.enqueue(pending(Type.TICK, run, tick * 10, tick, "after"));
            for (int i = 0; i < 8 && state.hasPending(); i++) {
                state.claim();
            }
            tick++;
        }
        assertFalse(state.deferProduction(tick));
    }

    @Test
    void sharedWorkBudgetLimitsActualClaimsAcrossOwners() {
        var owners = Stream.generate(ControllerCommandState::new).limit(16).toList();
        var run = UUID.randomUUID();
        int issued = 0;
        for (int tick = 1; tick <= 2000; tick++) {
            int budget = 64;
            for (var owner : owners) {
                if (!owner.deferProduction(tick)) {
                    for (int i = 0; i < 5; i++) {
                        var request = pending(Type.TICK, run, tick * 10, tick, "shared_" + i);
                        assertEquals(ControllerCommandState.Admission.ACCEPTED, owner.enqueue(request));
                        issued++;
                    }
                }
            }
            for (int visit = 0; visit < 8 && budget > 0; visit++) {
                for (var owner : owners) {
                    if (budget > 0 && owner.hasPending()) {
                        owner.claim();
                        budget--;
                    }
                }
            }
        }
        for (var owner : owners) {
            assertEquals(8000, owner.status().claimed());
            assertTrue(owner.status().pending() < 120);
        }
        assertEquals(issued, owners.stream().mapToLong(o -> o.status().claimed() + o.status().pending()).sum());
    }

    @Test
    void oneRunKeepsAllActionIdsThroughReloadAndPartialDispatch() {
        var run = UUID.randomUUID();
        var state = new ControllerCommandState();
        for (int i = 0; i < 2050; i++) {
            var request = pending(Type.STARTED, run, 0, 10, "start_" + i);
            assertEquals(ControllerCommandState.Admission.ACCEPTED, state.enqueue(request));
        }
        state.retire(run);
        for (int i = 0; i < 2050; i++) {
            if (i == 8 || i == 1000) {
                state = ControllerCommandState.load(state.save(false));
            }
            var request = pending(Type.STARTED, run, 0, 10, "start_" + i);
            assertEquals(ControllerCommandState.Admission.DUPLICATE, state.enqueue(request));
            assertEquals(request, state.claim());
        }
        assertFalse(state.hasPending());
        assertEquals(256, state.status().tracked());
    }

    @Test
    void invalidProgressCannotPoisonTheNextTick() {
        var state = new ControllerCommandState();
        var run = UUID.randomUUID();
        Assertions.assertThrows(IllegalArgumentException.class, () -> state.enqueue(pending(Type.TICK, run, 9, 10)));
        assertFalse(state.hasMarks());
        assertEquals(ControllerCommandState.Admission.ACCEPTED, state.enqueue(pending(Type.TICK, run, 10, 10)));
    }

    private static ControllerCommandState.Pending pending(Type type, UUID run, int progress, long tick) {
        return pending(type, run, progress, tick, type.name().toLowerCase(Locale.ROOT));
    }

    private static ControllerCommandState.Pending pending(Type type, UUID run, int progress, long tick, String suffix) {
        return pending(type, run, progress, tick, suffix, RECIPE, Optional.of(RECIPE));
    }

    private static ControllerCommandState.Pending pending(Type type, UUID run, int progress, long tick, String suffix, ResourceLocation recipe, Optional<ResourceLocation> filter) {
        var action = new Action(
                ResourceLocation.parse("kubejs:test_" + suffix),
                MACHINE,
                filter,
                type,
                type == Type.TICK ? 10 : 1,
                "scoreboard players add command_test completed 1",
                Source.CONTROLLER,
                2);

        return new ControllerCommandState.Pending(
                action,
                run,
                recipe,
                progress,
                10000,
                tick,
                ResourceLocation.parse("minecraft:overworld"),
                new BlockPos(2, 64, 3),
                Optional.of(UUID.fromString("00000000-0000-0000-0000-000000000001")),
                action.command());
    }
}
