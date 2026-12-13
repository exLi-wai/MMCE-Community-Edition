/**
 * Internal player ownership state, placement protection and ownership events.
 * ControllerOwnershipState owns persisted player identity; platform entities
 * expose it through ControllerOwnershipSubject. Public read-only queries live
 * in api.controller. Player ownership does not own machine resource accounts.
 */
package com.lw.modularmachine.machine.controller.ownership;
