package com.lw.modularmachine.machine.recipe.command;

import com.lw.modularmachine.machine.controller.ownership.ControllerOwnershipSubject;

/**
 * Internal controller-owned command outbox, separate from resource
 * transactions.
 */
public interface ControllerCommandSubject extends ControllerOwnershipSubject {

    ControllerCommandState commandState();

    boolean commandExecutionAllowed();
}
