package com.chunse.copymanga.adblock.hook;

import com.chunse.copymanga.adblock.AdBlockModule;
import com.chunse.copymanga.adblock.Config;
import com.chunse.copymanga.adblock.rules.AdRules;
import com.chunse.copymanga.adblock.util.Reflect;
import com.chunse.copymanga.adblock.util.Stats;

import java.lang.reflect.Executable;
import java.util.HashSet;
import java.util.Set;

import io.github.libxposed.api.XposedInterface;

/**
 * 激进模式之二：拦截广告对象的加载（load*）与展示（show*）。
 *
 * <p>只对「广告 SDK 里的具体实现类」生效，用名字精确匹配，不会误伤业务代码。</p>
 *
 * <p><b>风险</b>：把 show 吞掉之后，某些 App 的「等 onAdDismiss 再进主页」流程会一直等下去。
 * 默认只拦 load，不拦 show。</p>
 *
 * <p><b>v1.9.0：</b>load 与 show 两类方法都常驻挂载，是否拦截在 intercept 里按
 * 运行期开关判断 —— 拨开关不用重启拷贝漫画。show 类方法还要额外看
 * {@link Config#blockAdShow()}。</p>
 */
public final class AdLoadHooker {

    private AdLoadHooker() {
    }

    public static void install(AdBlockModule module, ClassLoader cl) {
        // load + show 全部挂上，运行时再决定放行谁
        Set<String> names = new HashSet<>(AdRules.LOAD_METHODS);
        names.addAll(AdRules.SHOW_METHODS);
        module.d("[load] installing ad load blockers, methods=" + names);

        int total = 0;
        for (String className : AdRules.LOAD_TARGET_CLASSES) {
            Class<?> clazz = Reflect.findClass(className, cl);
            if (clazz == null) {
                continue;
            }
            total += Hooks.hookMethodsNamed(module, clazz, names,
                    new XposedInterface.Hooker() {
                        @Override
                        public Object intercept(XposedInterface.Chain chain) throws Throwable {
                            if (!Config.blockAdLoad()) {
                                return chain.proceed();
                            }
                            String name = chain.getExecutable().getName();
                            if (AdRules.SHOW_METHODS.contains(name) && !Config.blockAdShow()) {
                                // 只拦 load 不拦 show（默认）
                                return chain.proceed();
                            }
                            Executable ex = chain.getExecutable();
                            module.d("[load] blocked " + ex.getDeclaringClass().getName()
                                    + "#" + ex.getName());
                            Stats.hostBlocked();
                            return AdRules.defaultValue(SdkInitHooker.returnTypeOf(ex));
                        }
                    },
                    XposedInterface.PRIORITY_HIGHEST);
        }
        module.d("[load] total " + total + " load/show method(s) hooked");
    }
}
