# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.

# Keep JCIFS-NG classes
-keep class jcifs.** { *; }
-dontwarn jcifs.**

# JCIFS resolves these two services by name on its bundled Bouncy Castle provider.
# The provider loads each Mappings class and builds the SPI name from the outer class name.
-keep class org.bouncycastle.jcajce.provider.digest.MD4
-keep class org.bouncycastle.jcajce.provider.digest.MD4$Mappings { public *; }
-keep class org.bouncycastle.jcajce.provider.digest.MD4$Digest { public <init>(); }
-keep class org.bouncycastle.jcajce.provider.symmetric.AES
-keep class org.bouncycastle.jcajce.provider.symmetric.AES$Mappings { public *; }
-keep class org.bouncycastle.jcajce.provider.symmetric.AES$AESCMAC { public <init>(); }

# JCIFS uses the SLF4J facade. Debug builds supply a logging provider.
-keep class org.slf4j.** { *; }
-dontwarn org.slf4j.**

# Keep Hilt generated classes
-keep class dagger.hilt.** { *; }
-keep class javax.inject.** { *; }

# Keep Room classes
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Keep Gson classes
-keepattributes Signature
-keepattributes *Annotation*
-keep class com.google.gson.** { *; }

# Keep Glide classes
-keep public class * implements com.bumptech.glide.module.GlideModule
-keep class * extends com.bumptech.glide.module.AppGlideModule {
 <init>(...);
}
-keep public enum com.bumptech.glide.load.ImageHeaderParser$** {
  **[] $VALUES;
  public *;
}

# Keep WorkManager classes
-keep class * extends androidx.work.Worker
-keep class * extends androidx.work.ListenableWorker {
    public <init>(...);
}

# Jetpack Security
-keep class androidx.security.crypto.** { *; }

# Gson field names are persisted in Room plans and user preferences between versions.
-keep class com.sambasync.tool.core.sync.PlannedFile { *; }
-keepclassmembers class com.sambasync.tool.data.model.** { <fields>; }
-keepclassmembers enum com.sambasync.tool.data.model.** { *; }

# Release diagnostics are generated from typed outcomes. Legacy Android log calls can contain paths.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
}
