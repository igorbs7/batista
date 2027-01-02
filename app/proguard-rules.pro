# ===== Proteção explícita contra ofuscação (ProGuard / R8) =====

# Preserva todas as classes e membros anotados com @androidx.annotation.Keep
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# Preserva DTOs de resposta da IA (oferta/turno), listagem dinâmica de modelos, catálogo local e Soffia Web
-keep class com.plantaoalerta.domain.ai.dto.** { *; }
-keep class com.plantaoalerta.domain.model.** { *; }
-keep class com.plantaoalerta.data.local.backup.** { *; }
-keep class com.plantaoalerta.soffia.SoffiaExtractedCardDto { *; }
-keep class com.plantaoalerta.soffia.SoffiaScrapePayloadDto { *; }
-keepclassmembers class com.plantaoalerta.soffia.SoffiaWebMonitor$SoffiaJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.plantaoalerta.**$$serializer { *; }
-keepclassmembers class com.plantaoalerta.** {
    *** Companion;
}
-keepclasseswithmembers class com.plantaoalerta.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# LiteRT / MediaPipe LLM Inference API (JNI nativo)
-keep class com.google.mediapipe.** { *; }
-keep class org.tensorflow.lite.** { *; }
-dontwarn com.google.mediapipe.**
-dontwarn org.tensorflow.lite.**

# Shizuku API, Provider e AIDL UserService
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep class com.plantaoalerta.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**

# Room Database
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
