package com.lw.modularmachine.machine.configuration;

import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.machine.configuration.ConfigurationCodecsTest.Example;
import com.lw.modularmachine.machine.parallel.ParallelConfigurationData;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.fml.loading.LoadingModList;

import com.mojang.datafixers.util.Either;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class ConfigurationComponentTest {

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private final ServerPlayer player = mock(ServerPlayer.class);

    private static final class Host extends MMBaseBlockEntity {

        Host(BlockEntityComponent... components) {
            super(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), ClientSync.FULL);
            for (var component : components) {
                addComponent(component);
            }
        }
    }

    private static final class ExampleComponent implements BlockEntityComponent, ConfigurationSource, ConfigurationTarget {

        int value;
        int publications;
        Runnable onChange = () -> {};

        ExampleComponent(int value) {
            this.value = value;
        }

        @Override
        public Either<List<ConfigurationData>, Component> captureConfiguration(ServerPlayer player) {
            return Either.left(List.of(new Example(value)));
        }

        @Override
        public Preparation prepareConfiguration(ServerPlayer player, ConfigurationSnapshot snapshot) {
            var data = snapshot.find(Example.TYPE).orElse(null);
            if (data == null) {
                return Skip.INSTANCE;
            }
            if (data.number() < 0) {
                return new Rejected(ConfigurationData.feedback("out_of_range"));
            }
            return new ConfigurationTarget.Staged(() -> value = data.number(), () -> {
                publications++;
                onChange.run();
            }, ConfigurationData.applied(data));
        }
    }

    private record ReadOnly(int value) implements BlockEntityComponent, ConfigurationSource {

        @Override
        public Either<List<ConfigurationData>, Component> captureConfiguration(ServerPlayer player) {
            return value < 0 ? Either.right(ConfigurationData.feedback("unavailable")) : Either.left(List.of(new ParallelConfigurationData(value)));
        }
    }

    private static final class WriteOnly implements BlockEntityComponent, ConfigurationTarget {

        int value;

        @Override
        public Preparation prepareConfiguration(ServerPlayer player, ConfigurationSnapshot snapshot) {
            var setting = snapshot.find(ParallelConfigurationData.TYPE).orElse(null);
            if (setting == null) {
                return Skip.INSTANCE;
            }
            return new ConfigurationTarget.Staged(() -> value = setting.value(), () -> {}, ConfigurationData.applied(setting));
        }
    }

    @Test
    void assemblyAloneEnablesRoundTripAndReplacesTheEntireSource() {
        var setting = new ExampleComponent(27);
        var host = new Host(setting);
        var card = host.copyConfiguration(player).left().orElseThrow();
        var codec = new ConfigurationCodecs(Example.TYPE).codec();
        var saved = codec.encodeStart(NbtOps.INSTANCE, card).getOrThrow();
        setting.value = 0;
        host.pasteConfiguration(player, codec.parse(NbtOps.INSTANCE, saved).getOrThrow());
        assertEquals(27, setting.value);
        assertEquals(1, setting.publications);
        var next = new Host(new ReadOnly(10));
        card = next.copyConfiguration(player).left().orElseThrow();
        assertTrue(card.find(Example.TYPE).isEmpty());
        assertEquals(ConfigurationData.incompatible(), next.pasteConfiguration(player, card));
    }

    @Test
    void mixedRolesCollectInOrderAndOnlyApplyCompatibleEntries() {
        var passive = new BlockEntityComponent() {};
        var none = new Host(passive);
        assertEquals(ConfigurationData.feedback("unsupported"), none.copyConfiguration(player).right().orElseThrow());
        var source = new Host(new ExampleComponent(7), new BlockEntityComponent() {}, new ReadOnly(3));
        var saved = source.copyConfiguration(player).left().orElseThrow();
        assertEquals(List.of(new Example(7), new ParallelConfigurationData(3)), saved.entries());
        var sink = new WriteOnly();
        var target = new Host(sink);
        assertTrue(target.copyConfiguration(player).right().isPresent());
        target.pasteConfiguration(player, saved);
        assertEquals(3, sink.value);
        assertEquals(ConfigurationData.incompatible(), none.pasteConfiguration(player, saved));
    }

    @Test
    void collectionFailsOnDuplicateOrLateError() {
        var duplicate = new Host(new ExampleComponent(1), new ExampleComponent(2));
        var failed = new Host(new ExampleComponent(1), new ReadOnly(-1));
        for (var host : List.of(duplicate, failed)) {
            assertEquals(ConfigurationData.feedback("unavailable"), host.copyConfiguration(player).right().orElseThrow());
        }
    }

    @Test
    void lateRejectionPreventsAllWritesAndPublicationSeesAllOwners() {
        var first = new WriteOnly();
        var second = new ExampleComponent(9);
        var target = new Host(first, second);
        var parallel = new ParallelConfigurationData(6);
        assertEquals(ConfigurationData.feedback("out_of_range"), target.pasteConfiguration(player, ConfigurationSnapshot.of(parallel, new Example(-1))));
        assertEquals(0, first.value);
        assertEquals(9, second.value);
        assertEquals(0, second.publications);
        var early = new ExampleComponent(1);
        var later = new WriteOnly();
        early.onChange = () -> assertEquals(6, later.value);
        new Host(early, later).pasteConfiguration(player, ConfigurationSnapshot.of(parallel, new Example(2)));
        assertEquals(2, early.value);
        assertEquals(1, early.publications);
    }

    @Test
    void exclusiveTransactionCannotPartiallyCommitAlongsideAnotherOwner() {
        class Atomic implements BlockEntityComponent, ConfigurationTarget {

            @Override
            public Preparation prepareConfiguration(ServerPlayer player, ConfigurationSnapshot snapshot) {
                return new Exclusive(() -> fail("Must never commit"));
            }
        }
        var other = new WriteOnly();
        var card = ConfigurationSnapshot.of(new Example(2), new ParallelConfigurationData(7));
        for (var target : List.of(new Host(new Atomic(), other), new Host(new Atomic(), new Atomic()))) {
            assertEquals(ConfigurationData.incompatible(), target.pasteConfiguration(player, card));
            assertEquals(0, other.value);
        }
    }
}
