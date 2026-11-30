# Keep Xposed / LSPosed API references (provided at runtime by LSPosed framework)
-dontwarn de.robv.android.xposed.**
-keep class de.robv.android.xposed.** { *; }

# Keep LSPosed entry point declared in assets/xposed_init and hooked bridge/provider targets
-keep class com.hollow.mount.isolation.hook.StorageIsolationHook { *; }
-keep class com.hollow.mount.isolation.hook.IsoVaultHookBridge { *; }
-keep class com.hollow.mount.isolation.hook.IsoVaultHookBridge$* { *; }
-keep class com.hollow.mount.isolation.hook.SandboxMediaQueryEngine { *; }
-keep class com.hollow.mount.isolation.hook.SandboxMediaQueryEngine$* { *; }
-keep class com.hollow.mount.MainActivity {
    public static boolean isLsposedModuleActiveReal();
    public static void markLsposedModuleActiveFromHook();
    private static volatile boolean xposedSelfHookVerified;
}
-keep class com.hollow.mount.MainActivity$Companion {
    public boolean isLsposedModuleActiveReal();
    public void markLsposedModuleActiveFromHook();
}
-keep class com.hollow.mount.isolation.provider.IsoVaultConfigProvider { *; }

# Keep Room database, DAOs, entities, converters, and isolation model classes
-keep class com.hollow.mount.isolation.data.IsoVaultDatabase* { *; }
-keep class com.hollow.mount.isolation.data.IsoVaultConverters { *; }
-keep class com.hollow.mount.isolation.data.dao.** { *; }
-keep class com.hollow.mount.isolation.data.entity.** { *; }
-keep class com.hollow.mount.isolation.model.** { *; }

# Standard AndroidX @Keep annotation support
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep <fields>;
    @androidx.annotation.Keep <methods>;
}

