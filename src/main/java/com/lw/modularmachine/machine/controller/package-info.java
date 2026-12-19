/**
 * Internal ordinary-controller state, search and execution coordination.
 * ControllerRunState owns paid runs; ControllerRecipeSearch owns candidates;
 * ControllerExecutionCoordinator preserves the ordered tick. query owns
 * read-only inspection, ownership owns player identity rules, script owns
 * controller script state, and registration owns startup controller identities.
 * Block entities retain platform identity, persistence entrypoints and
 * lifecycle wiring. ControllerBlueprintInventory owns the ordinary and factory
 * blueprint slot; command and pattern sidecars retain their separate state
 * owners.
 */
package com.lw.modularmachine.machine.controller;
