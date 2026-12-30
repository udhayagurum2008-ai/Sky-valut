# SkyVault R8 / ProGuard rules
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# Keep Firestore document models
-keep @androidx.annotation.Keep class * { *; }
-keep class com.example.data.VaultFileDoc { *; }

# Suppress benign warnings from optional/reflection dependencies
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
