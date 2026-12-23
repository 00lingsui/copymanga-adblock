package com.chunse.copymanga.adblock.hook;

import com.chunse.copymanga.adblock.AdBlockModule;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Set;

import io.github.libxposed.api.XposedInterface;

/** Hook 安装的公共逻辑。 */
final class Hooks {

    private Hooks() {
    }

    /**
     * 把某个类里「名字在 names 里」的方法全部挂上同一个 hooker。
     *
     * <p>跳过 abstract / native / bridge / synthetic，因为这些挂上去要么报错要么重复触发。</p>
     *
     * @return 实际挂上的方法数
     */
    static int hookMethodsNamed(AdBlockModule module, Class<?> clazz, Set<String> names,
                                XposedInterface.Hooker hooker, int priority) {
        if (clazz == null || names == null || names.isEmpty()) {
            return 0;
        }
        Method[] methods;
        try {
            methods = clazz.getDeclaredMethods();
        } catch (Throwable t) {
            module.e("getDeclaredMethods failed: " + clazz.getName(), t);
            return 0;
        }

        int count = 0;
        for (Method m : methods) {
            if (!names.contains(m.getName())) {
                continue;
            }
            int mod = m.getModifiers();
            if (Modifier.isAbstract(mod) || Modifier.isNative(mod)) {
                continue;
            }
            if (m.isBridge() || m.isSynthetic()) {
                continue;
            }
            try {
                m.setAccessible(true);
                module.hookMethod(m, priority, hooker);
                count++;
            } catch (Throwable t) {
                module.e("hook failed: " + clazz.getName() + "#" + m.getName(), t);
            }
        }
        if (count > 0) {
            module.d("  + " + clazz.getName() + "  (" + count + " method hook" + (count > 1 ? "s" : "") + ")");
        }
        return count;
    }
}
