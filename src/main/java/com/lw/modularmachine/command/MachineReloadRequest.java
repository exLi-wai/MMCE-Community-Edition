package com.lw.modularmachine.command;

import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.MachineRecipeService.PublishedCounts;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.server.MinecraftServer;

import java.util.AbstractCollection;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;

/**
 * Carries the selected packs and publication result through one vanilla reload.
 */
public final class MachineReloadRequest extends AbstractCollection<String> {

    private final List<String> selectedPacks;
    private long previousRevision = -1;
    private Result result = new Result(Optional.empty(), Optional.empty());

    record Result(Optional<String> definitionRejection, Optional<PublishedCounts> counts) {}

    MachineReloadRequest(Collection<String> selectedPacks) {
        this.selectedPacks = List.copyOf(selectedPacks);
    }

    @Override
    public Iterator<String> iterator() {
        return selectedPacks.iterator();
    }

    @Override
    public int size() {
        return selectedPacks.size();
    }

    /**
     * Called when the queue actually starts this request, not when it is enqueued.
     */
    public void begin(MinecraftServer server) {
        ServerThreadGuard.require(server, "Machine reload request");
        if (previousRevision != -1) {
            throw new IllegalStateException("Machine reload request was already started");
        }
        previousRevision = MachineRecipeService.publicationRevision(server);
    }

    public void recordResult(MinecraftServer server) {
        ServerThreadGuard.require(server, "Machine reload result");
        var rejection = StructureService.definitionReloadRejection(server.getRecipeManager());
        var counts = rejection.isPresent() || previousRevision < 0 ? Optional
                .<PublishedCounts>empty() : MachineRecipeService.publishedCounts(server, previousRevision);
        result = new Result(rejection, counts);
    }

    Result result() {
        return result;
    }
}
