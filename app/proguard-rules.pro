# libxposed 注解在编译期由 api aar 提供，运行时不需要
-dontwarn io.github.libxposed.annotation.**

# ⚠ release 刻意不开启 minify（app/build.gradle.kts 里 isMinifyEnabled = false）。
#   原因：libxposed api 是 compileOnly，R8 的 classpath 里没有 XposedModule 父类，
#   一旦开启混淆，框架回调方法、模块元数据都有被改写的风险；
#   模块在 LSPosed 里加载失败时排查成本极高（要真机 + 框架日志）。
#   代价可接受：模块已是零第三方依赖，关闭 minify 只多出几十 KB（v1.6.0）。
#   v1.5.0 之前体积之所以到 4.5 MB，是因为引入了 Material Components；现已移除。

# 入口类名若被混淆，同步改写 java_init.list 里的类名
-adaptresourcefilecontents META-INF/xposed/java_init.list,META-INF/xposed/module.prop,META-INF/xposed/scope.list

# 保留模块入口类及其公开无参构造
-keep,allowoptimization,allowobfuscation public class * extends io.github.libxposed.api.XposedModule {
    public <init>();
}

# 入口类 + hook 实现类整体保留，避免被裁掉
-keep class com.chunse.copymanga.adblock.AdBlockModule { *; }
-keep class com.chunse.copymanga.adblock.hook.** { *; }
-keep class com.chunse.copymanga.adblock.rules.** { *; }
-keep class com.chunse.copymanga.adblock.util.** { *; }
