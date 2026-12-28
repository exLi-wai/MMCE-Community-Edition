package com.lw.modularmachine;

import com.lw.modularmachine.api.component.ResourceType;

import java.net.URL;
import java.net.URLClassLoader;

/** Give a startup test private MMCE registries while sharing the worker's Minecraft bootstrap. */
public class IsolatedModClasses extends URLClassLoader {

    public IsolatedModClasses() {
        super(new URL[] { IsolatedModClasses.class.getProtectionDomain().getCodeSource().getLocation(),
                ResourceType.class.getProtectionDomain().getCodeSource().getLocation() }, IsolatedModClasses.class.getClassLoader());
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (!name.startsWith("com.lw.modularmachine.")) {
            return super.loadClass(name, resolve);
        }
        Class<?> type = findLoadedClass(name);
        if (type == null) {
            type = findClass(name);
        }
        if (resolve) {
            resolveClass(type);
        }
        return type;
    }
}
