package com.lw.modularmachine.block;

import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.component.PortSpec;

/**
 * Internal, read-only definition. Live slot counts and permissions belong to
 * the host.
 */
public interface PortBlock {

    PortSpec spec();

    default PortKind kind() {
        return spec().kind();
    }
}
