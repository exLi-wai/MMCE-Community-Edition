package com.lw.modularmachine.machine.controller;

import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.machine.controller.ownership.ControllerOwnershipSubject;

import java.util.Optional;

/** Controller facts captured on the server thread for events and read-only queries. */
public interface ControllerEventSource extends ControllerOwnershipSubject {

    enum Role {

        ORDINARY,
        FACTORY;

        public Optional<String> callbackThread(String logicalThread) {
            return this == FACTORY ? Optional.ofNullable(logicalThread) : Optional.empty();
        }
    }

    Role controllerRole();

    VerificationState verificationState();

    VerificationFailure verificationFailure();
}
