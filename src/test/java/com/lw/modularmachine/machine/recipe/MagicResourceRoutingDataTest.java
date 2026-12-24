package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.CompressedAirRecipeData;
import com.lw.modularmachine.api.recipe.KeyedAmountRecipeData;

import net.minecraft.nbt.NbtOps;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MagicResourceRoutingDataTest {

    @Test
    void allFourManaStagesKeepIndependentSelectorsAfterScaleAndNbtRestore() {
        var codec = BufferedAmountRecipeData.codec("mana_input", "mana_output", true).codec();
        var data = codec
                .parse(
                        JsonOps.INSTANCE,
                        JsonParser.parseString(
                                """
                                        {"mana_input":[{"amount":10,"selector":"start"}],"mana_output":[{"amount":3,"selector":"finish"}],
                                         "mana_input_per_tick":[{"amount":2,"selector":"fuel"}],"mana_output_per_tick":[{"amount":4,"selector":"waste"}]}
                                        """))
                .getOrThrow().scaled(5);
        assertEquals(50, data.input());
        assertEquals(15, data.output());
        assertEquals(10, data.inputPerTick());
        assertEquals(20, data.outputPerTick());
        assertEquals("fuel", data.perTickInputs().getFirst().selector());
        assertEquals(
                data,
                codec.parse(NbtOps.INSTANCE, codec.encodeStart(NbtOps.INSTANCE, data).getOrThrow()).getOrThrow());
        assertEquals("waste", data.mapAmounts(amount -> amount + 1).perTickOutputs().getFirst().selector());
    }

    @Test
    void oneResourceKeyMayHaveTwoIndependentSelectorRows() {
        var codec = KeyedAmountRecipeData.codec("essentia").codec();
        var data = codec.parse(JsonOps.INSTANCE, JsonParser.parseString("""
                {"essentia_input":[{"key":"test:aer","amount":2,"selector":"a"},{"key":"test:aer","amount":3,"selector":"b"}]}
                """)).getOrThrow().scaled(2);
        assertEquals(2, data.inputRows().size());
        assertEquals(4, data.inputRows().getFirst().amount());
        assertEquals("b", data.inputRows().getLast().selector());
        assertEquals(
                data,
                codec.parse(NbtOps.INSTANCE, codec.encodeStart(NbtOps.INSTANCE, data).getOrThrow()).getOrThrow());
    }

    @Test
    void airKeepsPressureAndSelectorPerRowAfterParallelFreeze() {
        var codec = CompressedAirRecipeData.CODEC.codec();
        var data = codec.parse(JsonOps.INSTANCE, JsonParser.parseString("""
                {"compressed_air_input":[{"pressure":2,"air":5,"selector":"a"},{"pressure":1,"air":4,"selector":"b"}]}
                """)).getOrThrow().scaled(3);
        assertEquals(15, data.inputs().getFirst().air());
        assertEquals(2, data.inputs().getFirst().pressure());
        assertEquals("b", data.inputs().getLast().selector());
        assertEquals(
                data,
                codec.parse(NbtOps.INSTANCE, codec.encodeStart(NbtOps.INSTANCE, data).getOrThrow()).getOrThrow());
    }

    @Test
    void tickClaimsRejectOverflowAndInvalidSelector() {
        var codec = BufferedAmountRecipeData.codec("lp_input", "lp_output", true).codec();
        var data = codec.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"lp_input_per_tick\":9223372036854775807}"))
                .getOrThrow();
        assertThrows(ArithmeticException.class, () -> data.scaled(2));
        assertThrows(IllegalArgumentException.class, () -> new BufferedAmountRecipeData.Amount(1, "*"));
        assertTrue(
                codec.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"lp_output_per_tick\":1.5}")).error().isPresent());
    }
}
