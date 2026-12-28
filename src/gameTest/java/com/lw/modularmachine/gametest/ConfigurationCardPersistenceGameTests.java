package com.lw.modularmachine.gametest;

import com.lw.modularmachine.machine.component.AutoIoConfigurationData;
import com.lw.modularmachine.machine.component.InputGroupConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationSnapshot;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfigurationData;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.network.pattern.PatternProviderConfigurationData;
import com.lw.modularmachine.machine.network.pattern.PatternProviderReference;
import com.lw.modularmachine.registry.MachineDataComponents;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

@GameTestHolder("mmcece_port_auto_io")
@PrefixGameTestTemplate(false)
public final class ConfigurationCardPersistenceGameTests {

    @GameTest(template = "empty16")
    public static void floatGroupRetainsItsExactInteger(GameTestHelper helper) {
        var group = new InputGroupConfigurationData(InputGroupConfigurationData.Family.ITEM_GROUP, 123456792);
        var snapshot = ConfigurationSnapshot.of(group);
        var parsed = parseEditedCard(helper, snapshot, data -> data.putFloat("number", 123456792f));
        helper.assertValueEqual(parsed.orElseThrow(), snapshot, "Float changed input group");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void floatProviderWordsRetainTheirExactIntegers(GameTestHelper helper) {
        var reference = new PatternProviderReference(ResourceLocation.parse("minecraft:overworld"), BlockPos.ZERO, new UUID(0, 123456792));
        var snapshot = ConfigurationSnapshot.of(new PatternProviderConfigurationData(reference));
        var words = new ListTag();
        words.add(FloatTag.valueOf(0));
        words.add(FloatTag.valueOf(0));
        words.add(FloatTag.valueOf(0));
        words.add(FloatTag.valueOf(123456792f));
        var parsed = parseEditedCard(helper, snapshot, data -> data.put("provider", words));
        helper.assertValueEqual(parsed.orElseThrow(), snapshot, "Float changed provider UUID");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void invalidGroupCannotLeaveAnApplicableFaceMask(GameTestHelper helper) {
        var group = new InputGroupConfigurationData(InputGroupConfigurationData.Family.ITEM_GROUP, 3);
        assertRejected(helper, ConfigurationSnapshot.of(group, new AutoIoConfigurationData(7)), data -> data.putInt("number", 0));
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void invalidLimitCannotClearFactoryThreads(GameTestHelper helper) {
        assertRejected(helper, lockedFactory(), data -> firstThread(data).putInt("parallel_limit", 0));
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void invalidRecipeCannotUnlockFactoryThread(GameTestHelper helper) {
        assertRejected(helper, lockedFactory(), data -> firstThread(data).putString("locked_recipe", "bad id"));
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void providerReferenceCannotBeTruncated(GameTestHelper helper) {
        var reference = new PatternProviderReference(ResourceLocation.parse("minecraft:overworld"), new BlockPos(0, 64, 0), new UUID(0, 1));
        var snapshot = ConfigurationSnapshot.of(new PatternProviderConfigurationData(reference));
        assertRejected(helper, snapshot, data -> data.putLongArray("position", new long[] { 4294967296L, 64, 0 }));
        var words = new ListTag();
        words.add(DoubleTag.valueOf(0));
        words.add(DoubleTag.valueOf(0));
        words.add(DoubleTag.valueOf(0));
        words.add(DoubleTag.valueOf(1.5));
        assertRejected(helper, snapshot, data -> data.put("provider", words));
        helper.succeed();
    }

    private static ConfigurationSnapshot lockedFactory() {
        var row = new FactoryThreadPreset.Thread("main", ResourceLocation.parse("mmcece:recipe"), true, 0, 1);
        return ConfigurationSnapshot.of(new FactoryThreadConfigurationData(ResourceLocation.parse("mmcece:press"), new FactoryThreadPreset(List.of(row))));
    }

    private static CompoundTag firstThread(CompoundTag data) {
        return data.getList("threads", Tag.TAG_COMPOUND).getCompound(0);
    }

    private static void assertRejected(GameTestHelper helper, ConfigurationSnapshot snapshot, Consumer<CompoundTag> corrupt) {
        helper.assertTrue(parseEditedCard(helper, snapshot, corrupt).isEmpty(), "Damaged card retained a usable configuration");
    }

    private static Optional<ConfigurationSnapshot> parseEditedCard(GameTestHelper helper, ConfigurationSnapshot snapshot, Consumer<CompoundTag> edit) {
        var registries = helper.getLevel().registryAccess();
        var stack = new ItemStack(MachineRegistries.CONFIGURATION_CARD.get());
        var type = MachineDataComponents.CONFIGURATION_CARD;
        stack.set(type.get(), snapshot);
        var saved = (CompoundTag) stack.save(registries);
        helper.assertValueEqual(ItemStack.parse(registries, saved).orElseThrow().get(type.get()), snapshot, "Valid card changed on load");
        var card = saved.getCompound("components").getCompound(type.getId().toString());
        edit.accept(card.getList("entries", Tag.TAG_COMPOUND).getCompound(0).getCompound("data"));
        return ItemStack.parse(registries, saved).map(item -> item.get(type.get()));
    }
}
