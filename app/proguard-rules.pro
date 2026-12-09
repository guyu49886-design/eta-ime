# 本工程没有反射、没有序列化框架、没有 JNI，默认不需要额外规则。
# 若要开启 R8（isMinifyEnabled = true），保留入口与 Provider 即可：

-keep class com.eta.ime.EtaImeApp { *; }
-keep class com.eta.ime.ImeService { *; }
-keep class com.eta.ime.ui.** { *; }
-keep class com.eta.ime.update.ApkProvider { *; }

# org.json 是系统实现
-dontwarn org.json.**
-keep class org.json.** { *; }

# Kotlin 元数据保留（调试栈好看一点）
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
-keep class kotlin.Metadata { *; }