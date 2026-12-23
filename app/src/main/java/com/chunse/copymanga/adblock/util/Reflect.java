package com.chunse.copymanga.adblock.util;

import java.lang.reflect.Method;

/**
 * 极简反射工具。所有查找都「找不到就返回 null」，绝不抛异常，
 * 因为不同版本的 App / SDK 类名会变，模块必须能安静降级。
 */
public final class Reflect {

    private Reflect() {
    }

    /** 按名字加载类，失败返回 null。 */
    public static Class<?> findClass(String name, ClassLoader cl) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        try {
            return Class.forName(name, false, cl);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 在类（含父类）里找方法，找不到返回 null。 */
    public static Method findMethod(Class<?> clazz, String name, Class<?>... paramTypes) {
        if (clazz == null || name == null) {
            return null;
        }
        Class<?> current = clazz;
        while (current != null) {
            try {
                return current.getDeclaredMethod(name, paramTypes);
            } catch (NoSuchMethodException ignored) {
                current = current.getSuperclass();
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    /** 安全地取 ClassLoader，失败返回 null（boot classloader 会返回 null，属于正常情况）。 */
    public static ClassLoader classLoaderOf(Object obj) {
        try {
            return obj.getClass().getClassLoader();
        } catch (Throwable ignored) {
            return null;
        }
    }
}
