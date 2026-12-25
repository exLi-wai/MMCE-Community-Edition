package com.lw.modularmachine.machine.recipe.resource;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.mojang.serialization.Codec;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

@GameTestHolder("mmcece_output_claims_budgeted")
@PrefixGameTestTemplate(false)
public final class RecipeResourceOutputClaimsGameTests {

    @GameTest(template = "empty16")
    public static void captureDefersDecodingAndBlocksPartialViewsUntilAllBindingsAreVisited(GameTestHelper helper) {
        var owner = new RecipeResourceExecutionRegistry.OutputClaims();
        var decoded = new AtomicInteger();
        try (var capture = owner.beginAdd(run(), () -> {
            decoded.incrementAndGet();
            return new RecipeResources(List.of());
        })) {
            assertEquals(0, capture.advance(0).workUsed());
            assertEquals(0, decoded.get());
            assertThrows(IllegalStateException.class, owner::requiresAllOutputHatches);
            assertThrows(IllegalStateException.class, () -> owner.plan(null));
            int visits = 0;
            while (capture.status() == RecipeResourcePlanning.Status.PENDING && visits++ < 1000) {
                assertEquals(1, capture.advance(1).workUsed());
                assertTrue(decoded.get() <= 1);
                if (capture.status() == RecipeResourcePlanning.Status.PENDING) {
                    assertThrows(IllegalStateException.class, owner::requiresAllOutputHatches);
                }
            }
            assertEquals(RecipeResourcePlanning.Status.READY, capture.status());
            assertEquals(1, decoded.get());
            assertTrue(visits > 2, "Installed output bindings must consume owner work before publication");
            assertEquals(0, capture.advance(1).workUsed());
            assertFalse(owner.requiresAllOutputHatches());
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void sealedDeclarationsCanBuildSeveralFreshPlansAndCannotBeAppendedAgain(GameTestHelper helper) {
        var owner = new RecipeResourceExecutionRegistry.OutputClaims();
        try (var capture = owner.beginAdd(run(), () -> new RecipeResources(List.of()))) {
            assertEquals(RecipeResourcePlanning.Status.READY, capture.advance(1000).status());
        }
        for (int replacement = 0; replacement < 2; replacement++) {
            try (var planning = owner.plan(null)) {
                assertEquals(RecipePlanner.Status.BUDGET_EXHAUSTED, planning.status());
                assertEquals(0, planning.advance(0).workUsed());
                int visits = 0;
                while (planning.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visits++ < 1000) {
                    assertEquals(1, planning.advance(1).workUsed());
                }
                assertEquals(RecipePlanner.Status.SELECTED, planning.status());
                assertEquals(0, planning.advance(1).workUsed());
            }
        }
        assertThrows(IllegalStateException.class, () -> owner.beginAdd(run(), () -> new RecipeResources(List.of())));
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void invalidDescriptorAbortsTheWholeCaptureAndCannotBeSkippedOnResume(GameTestHelper helper) {
        var type = new RecipeResourceType<>(
                ResourceLocation.parse("test:unregistered_output"),
                Boolean.class,
                Codec.BOOL.fieldOf("unregistered_output"),
                false,
                value -> false,
                Boolean::booleanValue);
        var owner = new RecipeResourceExecutionRegistry.OutputClaims();
        var capture = owner.beginAdd(run(), () -> new RecipeResources(List.of(new RecipeResources.Entry<>(type, true))));
        assertEquals(0, capture.advance(0).workUsed());
        assertThrows(IllegalArgumentException.class, () -> capture.advance(1000));
        assertThrows(IllegalStateException.class, () -> capture.advance(1));
        assertThrows(IllegalStateException.class, owner::requiresAllOutputHatches);
        assertThrows(IllegalStateException.class, () -> owner.plan(null));
        assertThrows(IllegalStateException.class, () -> owner.beginAdd(run(), () -> new RecipeResources(List.of())));
        capture.close();
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void closingPendingCaptureDoesNotDecodeOrPublishItsScratchClaims(GameTestHelper helper) {
        var decoded = new AtomicInteger();
        var owner = new RecipeResourceExecutionRegistry.OutputClaims();
        var capture = owner.beginAdd(run(), () -> {
            decoded.incrementAndGet();
            return new RecipeResources(List.of());
        });
        assertThrows(IllegalArgumentException.class, () -> capture.advance(-1));
        capture.advance(1);
        capture.close();
        capture.close();
        assertEquals(0, decoded.get());
        assertThrows(IllegalStateException.class, () -> capture.advance(0));
        assertThrows(IllegalStateException.class, () -> owner.plan(null));
        helper.succeed();
    }

    private static void assertTrue(boolean value) {
        assertTrue(value, "Expected a true condition");
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) {
            throw new GameTestAssertException(message);
        }
    }

    private static void assertFalse(boolean value) {
        assertTrue(!value, "Expected a false condition");
    }

    private static void assertEquals(Object expected, Object actual) {
        assertTrue(Objects.equals(expected, actual), "Expected " + expected + " but found " + actual);
    }

    private static void assertThrows(Class<? extends Throwable> type, Runnable action) {
        try {
            action.run();
        } catch (Throwable failure) {
            assertTrue(type.isInstance(failure), "Expected " + type.getSimpleName() + " but caught " + failure);
            return;
        }
        throw new GameTestAssertException("Expected " + type.getSimpleName());
    }

    private static FrozenRecipeRun run() {
        var definition = new CompoundTag();
        definition.putString("type", "mmcece:machine");
        definition.putString("machine", "mmcece:test");
        definition.putInt("duration", 1);
        definition.putString("failure_action", "still");
        definition.putBoolean("parallelized", true);
        definition.put("inputs", new ListTag());
        var stack = new CompoundTag();
        stack.putString("id", "minecraft:diamond");
        var output = new CompoundTag();
        output.put("stack", stack);
        output.putLong("amount", 1);
        var outputs = new ListTag();
        outputs.add(output);
        definition.put("outputs", outputs);
        var source = new CompoundTag();
        source.putInt("schema", 5);
        source.putUUID("run_id", new UUID(1, 2));
        source.putString("machine", "mmcece:test");
        source.putString("recipe", "mmcece:test_output_claims");
        source.putInt("duration", 1);
        source.putInt("progress", 0);
        source.putString("state", "RUNNING");
        source.putBoolean("inputs_committed", true);
        source.putLong("definition_epoch", 5);
        source.putLong("last_progress_tick", -1);
        source.putLong("random_seed", 0);
        source.put("definition", definition);
        var hatches = new ListTag();
        for (String kind : List.of("ITEM_INPUT", "ITEM_OUTPUT")) {
            var hatch = new CompoundTag();
            hatch.putString("id", kind.toLowerCase(Locale.ROOT));
            hatch.putString("kind", kind);
            hatches.add(hatch);
        }
        source.put("ports", hatches);
        return FrozenRecipeRun.read(source);
    }
}
