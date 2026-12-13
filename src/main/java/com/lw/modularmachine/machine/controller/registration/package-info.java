/**
 * Internal startup manifest for dedicated controller and blueprint identities.
 * DedicatedControllerCatalog freezes enabled roles and appearance resources
 * before platform registration. Runtime definition reloads do not recreate
 * registered objects or change their machine identity.
 */
package com.lw.modularmachine.machine.controller.registration;
