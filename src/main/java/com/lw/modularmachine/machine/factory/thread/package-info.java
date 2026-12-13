/**
 * Internal factory thread configuration, scheduling and persistence.
 * FactoryThreadConfiguration owns the scheduler and configuration revision.
 * Search and execution consume the same thread states; paid runs remain owned
 * by factory.run rather than duplicated in the scheduler.
 */
package com.lw.modularmachine.machine.factory.thread;
