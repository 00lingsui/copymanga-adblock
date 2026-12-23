package com.chunse.copymanga.adblock.hook;

import com.chunse.copymanga.adblock.AdBlockModule;
import com.chunse.copymanga.adblock.Config;
import com.chunse.copymanga.adblock.rules.AdRules;
import com.chunse.copymanga.adblock.util.Reflect;
import com.chunse.copymanga.adblock.util.Stats;

import java.lang.reflect.Executable;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;

/**
 * 激进模式之一：拦截广告 SDK 初始化。
 *
 * <p>SDK 没初始化 → 后面所有 load/show 都拿不到广告。</p>
 *
 * <p><b>风险</b>：部分 App 会写 {@code SdkManager.getInstance().createAdNative(ctx)} 这种链式调用，
 * SDK 未初始化时 getInstance() 返回 null，会直接空指针。所以这个开关默认关闭。</p>
 */
public final class SdkInitHooker {

    private SdkInitHooker() {
    }

    public static void install(AdBlockModule module, ClassLoader cl) {
        module.d("[init] installing sdk-init blockers");
        int total = 0;
        for (String className : AdRules.INIT_TARGET_CLASSES) {
            Class<?> clazz = Reflect.findClass(className, cl);
            if (clazz == null) {
                continue;
            }
            total += Hooks.hookMethodsNamed(module, clazz, AdRules.INIT_METHODS,
                    new XposedInterface.Hooker() {
                        @Override
                        public Object intercept(XposedInterface.Chain chain) throws Throwable {
                            // 运行期开关：关掉本层时等价于没有这个 hook
                            if (!Config.blockSdkInit()) {
                                return chain.proceed();
                            }
                            Executable ex = chain.getExecutable();
                            module.d("[init] blocked " + ex.getDeclaringClass().getName()
                                    + "#" + ex.getName());
                            // 不调用 chain.proceed()：原方法体完全不执行
                            return AdRules.defaultValue(returnTypeOf(ex));
                        }
                    },
                    XposedInterface.PRIORITY_HIGHEST);
        }
        module.d("[init] total " + total + " init method(s) blocked");
    }

    static Class<?> returnTypeOf(Executable ex) {
        return ex instanceof Method ? ((Method) ex).getReturnType() : void.class;
    }
}
