package com.lw.modularmachine.machine.controller.script;

import com.lw.modularmachine.machine.structure.StructureService;

/**
 * Internal owner contract; script edits are independent from physical sources.
 */
public interface ControllerScriptStateOwner extends StructureService.StructureSubject {

    ControllerScriptState scriptState();

    boolean scriptStateAvailable();

    boolean scriptStateEditingAllowed();

    boolean replaceControllerScriptState(ControllerScriptState expected, ControllerScriptState replacement);

    boolean clearControllerScriptState();
}
