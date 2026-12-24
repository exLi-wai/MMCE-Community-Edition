package com.lw.modularmachine.integration.kubejs;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeModifierRule;
import com.lw.modularmachine.api.upgrade.UpgradeRatio;
import com.lw.modularmachine.api.upgrade.UpgradeRuntimeData;
import com.lw.modularmachine.api.upgrade.UpgradeStartCost;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import dev.latvian.mods.kubejs.script.TypeWrapperRegistry;
import dev.latvian.mods.rhino.Context;
import dev.latvian.mods.rhino.ContextFactory;
import dev.latvian.mods.rhino.NativeJavaClass;
import dev.latvian.mods.rhino.Scriptable;
import dev.latvian.mods.rhino.Wrapper;
import dev.latvian.mods.rhino.type.TypeInfo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KubeJSNumericRecordsTest {

    private Context context;
    private Scriptable scope;

    @BeforeEach
    void bind() {
        var factory = new ContextFactory();
        KubeJSNumericRecords.register(new TypeWrapperRegistry(null, factory.getTypeWrappers()));
        context = factory.enter();
        scope = context.initStandardObjects();
        for (var type : List.of(
                UpgradeStartCost.class,
                UpgradeRuntimeData.ItemUpdate.class,
                UpgradeRuntimeData.Update.class,
                UpgradeEntry.class,
                UpgradeRatio.class,
                UpgradeModifierRule.class,
                RecipeModifier.class,
                RecipeModifier.Target.class,
                RecipeModifier.Io.class,
                RecipeModifier.Operation.class)) {
            scope.put(context, type.getSimpleName(), scope, new NativeJavaClass(context, scope, type));
        }
        context.addToScope(scope, "id", ResourceLocation.parse("kubejs:test"));
        context.addToScope(scope, "tag", new CompoundTag());
        eval("var empty = Update.unchanged().busData(), one = UpgradeRatio.of(1,1)");
    }

    private Object eval(String code) {
        return Wrapper.unwrapped(context.evaluateString(scope, code, "numeric-records", 1, null));
    }

    private void rejects(String code, String field) {
        var failure = assertThrows(RuntimeException.class, () -> eval(code), code);
        assertTrue(failure.toString().contains(field), () -> code + " failed with " + failure);
    }

    @Test
    void runtimeCostsAndSlotsRejectLossBeforeTheProposalExists() {
        for (String invalid : List.of("0.9", "2.9", "-0.9", "'2.00000000000000001'", "NaN", "Infinity", "2147483648")) {
            rejects("new UpgradeStartCost(0," + invalid + ")", "consume");
            rejects("new UpgradeStartCost(" + invalid + ",0)", "durability");
            rejects("new ItemUpdate(" + invalid + ",empty,new UpgradeStartCost(0,2))", "slot");
            rejects("ItemUpdate.data(" + invalid + ",tag)", "slot");
        }
        assertEquals(
                2,
                ((Number) eval("new ItemUpdate(1,empty,new UpgradeStartCost(0,'2.0')).cost().consume()")).intValue());
        assertEquals(1, ((Number) eval("ItemUpdate.data(1, tag).slot()")).intValue());
        assertEquals(false, eval("new UpgradeStartCost(0,0).present()"));
    }

    @Test
    void allDynamicEntrySignaturesAndBothRatioArgumentsUseExactIntegers() {
        for (String extra : List.of("", ",[]", ",[],[]")) {
            rejects("new UpgradeEntry(id,2.9,1,1,1,1,1,1" + extra + ")", "parallelAdd");
            rejects("new UpgradeEntry(id,0,1,1,2.9,1,1,1" + extra + ")", "numerator");
            rejects("new UpgradeEntry(id,0,1,1,1,1,1,2.9" + extra + ")", "denominator");
            assertEquals("2.90", eval("new UpgradeEntry(id,0,1,1,29,10,1,1" + extra + ").energy().toString()"));
        }
        rejects("new UpgradeEntry(id,2.9,one,one,one,[],[])", "parallelAdd");
        rejects("UpgradeRatio.of(2.9,1)", "numerator");
        rejects("UpgradeRatio.of(1,2.9)", "denominator");
        assertEquals("2.90", eval("UpgradeRatio.of('29',10).toString()"));
    }

    @Test
    void keyedRulesAndDirectCoefficientsCannotBypassBuilderChecks() {
        eval("var mod = new RecipeModifier(Target.DURATION,Io.INPUT,Operation.MULTIPLY,'1.005',false)");
        assertEquals(1.005, ((Number) eval("mod.value()")).doubleValue());
        rejects("new UpgradeModifierRule(true,'a',mod,2.9)", "applications");
        assertEquals(2, ((Number) eval("new UpgradeModifierRule(true,'a',mod,2).applications()")).intValue());
        for (String value : List.of("'1.00499999999999999'", "'1e-400'", "9007199254740993")) {
            rejects("new RecipeModifier(Target.DURATION,Io.INPUT,Operation.MULTIPLY," + value + ",false)", "value");
        }
    }

    @Test
    void costRequiresAnExplicitAmountAndRejectsUnknownFieldsOrExtraPositions() {
        rejects("new ItemUpdate(0,empty,{amount:2})", "amount");
        rejects("new ItemUpdate(0,empty,{consume:0,consumme:2})", "consumme");
        rejects("new ItemUpdate(0,empty,m => {m.consumme = 2})", "consumme");
        rejects("new ItemUpdate(0,empty,{})", "consume or durability");
        rejects("new ItemUpdate(0,empty,[])", "consume or durability");
        rejects("new ItemUpdate(0,empty,[0,0,2])", "at most 2");
        rejects("new ItemUpdate(0,empty,{consume:null})", "consume");
        assertEquals(new UpgradeStartCost(0, 0), eval("new ItemUpdate(0,empty,{consume:0}).cost()"));
        assertEquals(new UpgradeStartCost(2, 0), eval("new ItemUpdate(0,empty,{durability:2}).cost()"));
        assertEquals(new UpgradeStartCost(0, 2), eval("new ItemUpdate(0,empty,m => {m.consume = 2}).cost()"));
    }

    @Test
    void runtimeWritesRequireSlotAndCostButAllowZeroAndOmittedData() {
        rejects("new Update(empty,[{slotIndex:1,cost:{consume:2}}])", "slotIndex");
        rejects("new Update(empty,[{cost:{consume:2}}])", "slot");
        rejects("new Update(empty,[{slot:0}])", "cost");
        rejects("new Update(empty,[[1,null,{consume:2},0]])", "at most 3");
        assertEquals(0, ((Number) eval("new Update(empty,[{slot:0,cost:{consume:0}}]).items().get(0).slot()")).intValue());
        assertEquals(
                2,
                ((Number) eval("new Update(empty,[[0,null,{consume:2}]]).items().get(0).cost().consume()")).intValue());
    }

    @Test
    void outerCallbackRecordsCheckKeysWithoutRequiringOptionalFields() {
        var update = TypeInfo.of(UpgradeRuntimeData.Update.class);
        var entry = TypeInfo.of(UpgradeEntry.class);
        var typo = assertThrows(IllegalArgumentException.class, () -> context.jsToJava(eval("({itmes:[]})"), update));
        assertTrue(typo.getMessage().contains("itmes"));
        assertThrows(IllegalArgumentException.class, () -> context.jsToJava(eval("[null,[],0]"), update));
        assertEquals(UpgradeRuntimeData.Update.unchanged(), context.jsToJava(eval("({items:[]})"), update));
        var missing = assertThrows(
                IllegalArgumentException.class,
                () -> context.jsToJava(eval("({id:id,speed:one,energy:one})"), entry));
        assertTrue(missing.getMessage().contains("fluid"));
        var effect = (UpgradeEntry) context.jsToJava(eval("({id:id,speed:one,energy:one,fluid:one})"), entry);
        assertEquals(0, effect.parallelAdd());
        assertTrue(effect.recipeModifiers().isEmpty());
        assertTrue(effect.fixedModifiers().isEmpty());
    }

    @Test
    void aMissingModifierValueCannotBecomeAnExplicitZero() {
        String start = "new UpgradeModifierRule(true,'a',{target:Target.DURATION,io:Io.INPUT,operation:Operation.MULTIPLY";
        rejects(start + ",vlaue:1.5},1)", "vlaue");
        rejects(start + "},1)", "value");
        assertEquals(0.0, ((Number) eval(start + ",value:0},1).modifier().value()")).doubleValue());
        assertEquals(1.5, ((Number) eval(start + ",value:1.5},1).modifier().value()")).doubleValue());
        rejects("new UpgradeEntry(id,0,one,one,one,[],[{modifierKey:'a',modifier:{}}])", "applications");
    }

    @Test
    void mixedBoxedAndPrimitiveJavaArgumentsKeepTheirIntegerSignatures() {
        Integer count = 29;
        var id = ResourceLocation.parse("test:boxed");
        assertEquals(29, new UpgradeStartCost(0, count).consume());
        assertEquals(29, new UpgradeStartCost(count, 0).durability());
        var ratio = UpgradeRatio.of(count, 10);
        assertEquals("2.90", ratio.toString());
        assertEquals(UpgradeRatio.of(10, 29), UpgradeRatio.of(10, count));
        assertEquals(ratio, new UpgradeEntry(id, 0, 1, 1, count, 10, 1, 1).energy());
        assertEquals(ratio, new UpgradeEntry(id, 0, count, 10, 1, 1, 1, 1, List.of()).speed());
        assertEquals(ratio, new UpgradeEntry(id, 0, 1, 1, 1, 1, count, 10, List.of(), List.of()).fluid());
        assertEquals(29, new UpgradeEntry(id, count, 1, 1, 1, 1, 1, 1).parallelAdd());
    }

    @Test
    void implicitRecordsValidateObjectAndArrayFieldsBeforeRhinoConvertsThem() {
        rejects("new ItemUpdate(1,empty,{consume:0.9})", "consume");
        rejects("new ItemUpdate(1,empty,[0,2.9])", "consume");
        rejects("new ItemUpdate(1,empty,{durability:'0.1'})", "durability");
        rejects("new ItemUpdate(1,empty,m => {m.consume = 0.9})", "consume");
        rejects("new Update(empty,[{slot:1.9,cost:{consume:2}}])", "slot");
        rejects(
                "new UpgradeEntry(id,0,one,one,one,[],[{stackAble:true, modifierKey:'a',applications:2.9}])",
                "applications");
        rejects(
                "new UpgradeModifierRule(true,'a',{target:Target.DURATION,io:Io.INPUT,operation:Operation.MULTIPLY,value:'1.00499999999999999'},1)",
                "value");
        assertEquals(
                2,
                ((Number) eval("new Update(empty,[{slot:1,cost:{consume:'2.0'}}]).items().get(0).cost().consume()"))
                        .intValue());
        assertEquals(2, ((Number) eval("new ItemUpdate(1,empty,[0,2]).cost().consume()")).intValue());
    }
}
