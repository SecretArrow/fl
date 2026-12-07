# --- JNI boundary: Rust core is called from com.secretarrow.fl.core.rust.FlCore.
# Keep the class and every member referenced by JNI (android/skills android-jni-security).
-keep class com.secretarrow.fl.core.rust.FlCore {
    private *;
    <methods>;
}

# Kotlinx serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.secretarrow.fl.**$$serializer { *; }
-keepclassmembers class com.secretarrow.fl.** { *** Companion; }
-keepclasseswithmembers class com.secretarrow.fl.** { kotlinx.serialization.KSerializer serializer(...); }

# ZXing (reflection-free but harmless to keep its entry points)
-keep class com.google.zxing.** { *; }
