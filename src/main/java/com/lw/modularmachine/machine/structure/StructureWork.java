package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.machine.structure.StructureService.Registration;

sealed interface StructureWork permits StructureAnchor, Registration {
}
