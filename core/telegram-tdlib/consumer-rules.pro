# TDLib's Java binding uses JNI and reflection-free native calls. Keep the binding classes.
-keep class org.drinkless.tdlib.** { *; }
-dontwarn org.drinkless.tdlib.**
