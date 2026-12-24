package com.lw.modularmachine.machine.controller.ownership;

import com.lw.modularmachine.machine.structure.StructureService;

import java.util.UUID;

/** Internal one-time placement attribution; not a script transfer API. */
public interface ControllerOwnershipSubject extends StructureService.StructureSubject {

    ControllerOwnershipState ownershipState();

    void initializePlayerOwner(UUID playerId);
}
