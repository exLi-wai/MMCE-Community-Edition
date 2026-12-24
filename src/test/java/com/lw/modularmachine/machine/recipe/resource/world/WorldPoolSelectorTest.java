package com.lw.modularmachine.machine.recipe.resource.world;

import com.lw.modularmachine.api.recipe.WorldPoolRecipeData;

import net.minecraft.nbt.NbtOps;

import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldPoolSelectorTest {

    @Test
    void scalarClaimsPreserveExactRoutingWhenFrozenAndRestored() {
        var data = new WorldPoolRecipeData(
                Optional.of(new WorldPoolRecipeData.Claim("raw", 7, true, 2, 19, "feed")),
                Optional.empty());
        var codec = WorldPoolRecipeData.codec("will", true).codec();
        var frozen = data.scaled(3);
        var claim = frozen.input().orElseThrow();
        assertEquals(21, claim.amount());
        assertEquals(19, claim.limit());
        assertEquals("feed", claim.selector());
        assertEquals(
                frozen,
                codec.parse(NbtOps.INSTANCE, codec.encodeStart(NbtOps.INSTANCE, frozen).getOrThrow()).getOrThrow());
        assertEquals(
                data,
                codec.parse(JsonOps.INSTANCE, codec.encodeStart(JsonOps.INSTANCE, data).getOrThrow()).getOrThrow());
        assertThrows(IllegalArgumentException.class, () -> claim.withSelector("*"));
    }

    @Test
    void batchAggregationNeverMergesDifferentSelectors() {
        var batch = new WorldPoolExecution.ClaimBatch(false);
        assertTrue(batch.add(new WorldPoolRecipeData.Claim("raw", 5, false, 0, 10, "b")));
        assertTrue(batch.add(new WorldPoolRecipeData.Claim("raw", 3, false, 0, 10, "a")));
        assertTrue(batch.add(new WorldPoolRecipeData.Claim("raw", 7, false, 0, 10, "a")));
        assertTrue(batch.add(new WorldPoolRecipeData.Claim("raw", 2, false, 0, 10, "")));
        var claims = new ArrayList<WorldPoolRecipeData.Claim>();
        batch.iterator().forEachRemaining(claims::add);
        assertEquals(List.of("", "a", "b"), claims.stream().map(WorldPoolRecipeData.Claim::selector).toList());
        assertEquals(List.of(2L, 10L, 5L), claims.stream().map(WorldPoolRecipeData.Claim::amount).toList());
    }
}
