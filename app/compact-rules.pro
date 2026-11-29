# LSPosed loads this class by the name in META-INF/xposed/java_init.list.
-keep class com.flipduo.module.NativeModule { *; }

# DockConfigDelta compares the declared fields by their original names.
-keepclassmembers class com.flipduo.module.DockConfig { public <fields>; }
