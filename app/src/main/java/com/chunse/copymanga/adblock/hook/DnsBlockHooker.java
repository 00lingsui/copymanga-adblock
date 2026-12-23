package com.chunse.copymanga.adblock.hook;

import com.chunse.copymanga.adblock.AdBlockModule;
import com.chunse.copymanga.adblock.Config;
import com.chunse.copymanga.adblock.rules.AdRules;
import com.chunse.copymanga.adblock.util.Reflect;
import com.chunse.copymanga.adblock.util.Stats;

import java.lang.reflect.Method;
import java.net.InetAddress;

import io.github.libxposed.api.XposedInterface;

/**
 * 可选：域名层拦截。hook {@code InetAddress#getAllByName}，
 * 命中广告域名时返回回环地址，连接会立刻被拒绝，广告请求直接失败。
 *
 * <p>优点：与 SDK 版本完全无关，很稳。</p>
 * <p>缺点：使用了 HTTPDNS 自建解析的 App 不走这个方法；另外会引入极短的连接失败重试。</p>
 *
 * <p>默认关闭，见 {@code Config#BLOCK_AD_HOSTS_DNS}。</p>
 */
public final class DnsBlockHooker {

    private DnsBlockHooker() {
    }

    public static void install(AdBlockModule module, ClassLoader cl) {
        Class<?> inetAddressClass = Reflect.findClass("java.net.InetAddress", cl);
        if (inetAddressClass == null) {
            return;
        }
        Method getAllByName = Reflect.findMethod(inetAddressClass, "getAllByName", String.class);
        if (getAllByName == null) {
            module.e("InetAddress#getAllByName not found", null);
            return;
        }
        try {
            getAllByName.setAccessible(true);
            module.hookMethod(getAllByName, XposedInterface.PRIORITY_HIGHEST,
                    new XposedInterface.Hooker() {
                        @Override
                        public Object intercept(XposedInterface.Chain chain) throws Throwable {
                            if (!Config.blockAdHostsDns()) {
                                return chain.proceed();
                            }
                            Object first = chain.getArg(0);
                            if (first instanceof String && AdRules.isBlockedHost((String) first)) {
                                Stats.hostBlocked();
                                module.d("[dns] blocked " + first);
                                return new InetAddress[]{InetAddress.getLoopbackAddress()};
                            }
                            return chain.proceed();
                        }
                    });
            module.d("[dns] InetAddress#getAllByName hooked");
        } catch (Throwable t) {
            module.e("hook InetAddress#getAllByName failed", t);
        }
    }
}
