# The LSPosed edition's module (libxposed API 102, from the libxposed/api README).
-dontwarn io.github.libxposed.annotation.**
# Readable stack traces from the launcher process (names only; code is still shrunk and optimised).
-keepnames class moe.shiomi.hometint.hook.** { *; }
-keepnames class moe.shiomi.hometint.core.** { *; }
-adaptresourcefilecontents META-INF/xposed/java_init.list
-keep,allowoptimization,allowobfuscation public class * extends io.github.libxposed.api.XposedModule {
    public <init>();
}

# The hook reaches launcher internals by name only; nothing of ours is looked up reflectively. Kotlin's own classes are in
# HomeTint too: renamed there, R8 would write the new name into the hook's Class.forName("kotlin…") as well, and the
# launcher has no such class (ShrinkerRulesTest: every such name used in hook/ is listed here).
-keepnames class kotlin.Unit { *; }
-keepnames class kotlin.coroutines.Continuation { *; }
-keepnames class kotlin.coroutines.EmptyCoroutineContext { *; }
-keepnames class kotlin.jvm.functions.Function0 { *; }
-dontwarn de.robv.android.xposed.**

# Started by name with app_process as root on HyperOS (app.data.HyperOsIcons): its class and main kept as they are.
-keep class moe.shiomi.hometint.app.ThemeRefresh {
    public static void main(java.lang.String[]);
    public static final java.lang.String DONE;
}
