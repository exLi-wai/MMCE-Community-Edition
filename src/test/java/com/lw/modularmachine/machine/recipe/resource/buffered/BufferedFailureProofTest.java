package com.lw.modularmachine.machine.recipe.resource.buffered;

import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.Run;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickStatus;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning.Status.*;
import static com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BufferedFailureProofTest {

    private abstract static class Hatch extends MMBaseBlockEntity implements RecipeBufferComponent.Host {

        private Hatch() {
            super(null, BlockPos.ZERO, null, ClientSync.VISUAL);
        }
    }

    private final AtomicInteger reads = new AtomicInteger();
    private final List<Optional<BlockPos>> positions = new ArrayList<>();
    private ServerLevel level;
    private ServerChunkCache chunks;
    private LevelChunk chunk;
    private RecipeExecutionTicket ticket;

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void setup() {
        var server = mock(MinecraftServer.class);
        when(server.isSameThread()).thenReturn(true);
        level = mock(ServerLevel.class);
        when(level.getServer()).thenReturn(server);
        chunks = mock(ServerChunkCache.class);
        chunk = mock(LevelChunk.class);
        when(level.getChunkSource()).thenReturn(chunks);
        when(chunks.getChunkNow(0, 0)).thenReturn(chunk);
        ticket = mock(RecipeExecutionTicket.class);
        when(ticket.level()).thenReturn(level);
        when(ticket.preparationContextCurrent()).thenReturn(true);
        when(ticket.indexedComponentCandidates(Blocks.STONE)).thenAnswer(ignored -> positions.iterator());
    }

    private RecipeBufferComponent port(RecipeResourceType<?> type) {
        return port(type, 100);
    }

    private RecipeBufferComponent port(RecipeResourceType<?> type, long capacity) {
        var pos = new BlockPos(0, positions.size(), 0);
        positions.add(Optional.of(pos));
        var entity = mock(Hatch.class);
        when(entity.getLevel()).thenReturn(level);
        when(entity.getBlockPos()).thenReturn(pos);
        when(level.hasChunkAt(pos)).thenReturn(true);
        when(level.getBlockEntity(pos)).thenReturn(entity);
        when(chunk.getBlockEntity(pos)).thenReturn(entity);
        when(chunk.getBlockState(pos)).thenReturn(Blocks.STONE.defaultBlockState());
        when(ticket.componentSelector(pos)).thenReturn("");
        var buffer = new RecipeBufferComponent(entity, type, capacity, "unchanged_key", true, Long.MAX_VALUE, () -> {
            reads.incrementAndGet();
            return capacity;
        });
        when(entity.recipeBuffer()).thenReturn(buffer);
        return buffer;
    }

    @Test
    void typedNativeHostsDoNotDeriveIdentityFromTheirStorageKey() {
        var types = List.of(MANA, LIFE_ESSENCE, HEAT, AURA, EMBER, LASER);
        for (var type : types) {
            var buffer = port(type);
            for (var requested : types) {
                assertSame(type == requested ? buffer : null, RecipeBufferComponent.resolve(buffer.owner(), requested, false));
            }
            assertNull(RecipeBufferComponent.resolve(buffer.owner(), type, true));
            assertEquals(7, buffer.receive(7, false));
            var tag = new CompoundTag();
            buffer.save(tag, null);
            assertEquals(Set.of("unchanged_key"), tag.getAllKeys());
            assertEquals(7, tag.getLong("unchanged_key"));
        }
        assertThrows(IllegalArgumentException.class, () -> port(mock(RecipeResourceType.class)));
    }

    @Test
    void separatelyPaidRunsCanConsumeMoreThanLongMaxAcrossTwoPorts() {
        long each = 1L << 62;
        var first = port(MANA, Long.MAX_VALUE);
        var second = port(MANA, Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, first.receive(Long.MAX_VALUE, false));
        var data = new BufferedAmountRecipeData(List.of(), List.of(), List.of(new BufferedAmountRecipeData.Amount(each, "")), List.of());
        var claims = List.of(paid(data), paid(data));
        var tick = BufferedTickPlanning.tick(MANA, () -> Set.of(Blocks.STONE), Set::of);
        var owner = mock(StructureService.StructureSubject.class);
        when(owner.structureLevel()).thenReturn(level);
        when(ticket.sameTickStampCurrent()).thenReturn(true);
        try (var captures = mockStatic(RecipeExecutionTicket.class)) {
            captures.when(() -> RecipeExecutionTicket.captureComponents(owner)).thenReturn(Optional.of(ticket));
            assertEquals(TickStatus.INSUFFICIENT, tick.prepare(owner, claims).status());
            assertEquals(Long.MAX_VALUE, first.stored());
            assertEquals(7, second.receive(7, false));
            var ready = tick.prepare(owner, claims);
            assertEquals(TickStatus.READY, ready.status());
            var payment = ready.prepared();
            payment.acquire();
            payment.resolve(true);
            payment.publish();
            assertEquals(0, first.stored());
            assertEquals(6, second.stored());
        } finally {
            TickOutputWork.forget(owner);
        }
    }

    private Run<BufferedAmountRecipeData> paid(BufferedAmountRecipeData data) {
        var run = mock(FrozenRecipeRun.class);
        when(run.runId()).thenReturn(UUID.randomUUID());
        when(run.matchesInputGroups(ticket)).thenReturn(true);
        when(ticket.forRun(run)).thenReturn(Optional.of(ticket));
        return new Run<>(run, data);
    }

    @Test
    void partialRefillDuringSingleUnitProofConstructionRefreshesOnlyTheChangedPort() {
        var first = port(MANA);
        for (int index = 1; index < 24; index++) {
            port(MANA);
        }
        var strategy = BufferedRecipeExecution.scalar(MANA, () -> Set.of(Blocks.STONE), Set::of);
        RecipeSearchResource.FailureProof proof;
        try (var plan = strategy.inputs(ticket, new BufferedAmountRecipeData(7, 0))) {
            // Each initial observation registers a watch and takes one snapshot.
            for (int step = 0; reads.get() < 2 * positions.size() && step < 100; step++) {
                int before = reads.get();
                assertEquals(PENDING, plan.advance(1).status());
                assertTrue(reads.get() - before <= 2);
            }
            assertEquals(2 * positions.size(), reads.get());
            assertEquals(PENDING, plan.advance(1).status()); // exhaust the candidates
            assertEquals(1, first.receive(1, false));
            int before = reads.get();
            int steps = 0;
            while (plan.status() == PENDING && steps < 100) {
                assertEquals(1, plan.advance(1).workUsed());
                steps++;
            }
            assertEquals(1, steps, "A changed port must update its own proof without rescanning all candidates");
            assertEquals(REJECTED, plan.status());
            assertEquals(1, reads.get() - before, "Only the changed port should be recaptured");
            proof = ((RecipeSearchResource.FailureWitness) plan).failureProof();
        }
        assertTrue(proof.current(), "Partial refill left an obsolete first port in the rejection proof");
        assertEquals(6, first.receive(6, false));
        assertFalse(proof.current(), "Payment must still recheck the final stock");
    }

    @Test
    void hostMountedAfterItsCandidateWasCapturedInvalidatesTheMiss() {
        var buffer = port(MANA);
        assertEquals(7, buffer.receive(7, false));
        when(chunks.getChunkNow(0, 0)).thenReturn(null);
        var strategy = BufferedRecipeExecution.scalar(MANA, () -> Set.of(Blocks.STONE), Set::of);
        RecipeSearchResource.FailureProof proof;
        try (var plan = strategy.inputs(ticket, new BufferedAmountRecipeData(7, 0))) {
            for (int step = 0; plan.status() == PENDING && step < 16; step++) {
                plan.advance(1);
            }
            assertEquals(REJECTED, plan.status());
            proof = ((RecipeSearchResource.FailureWitness) plan).failureProof();
        }
        assertTrue(proof.current(), "The unloaded candidate should remain a current miss");
        when(chunks.getChunkNow(0, 0)).thenReturn(chunk);
        assertFalse(proof.current(), "Mounting the better recipe's host must supersede the fallback choice");
    }
}
