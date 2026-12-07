# Add project specific ProGuard / R8 rules here.
# Włączanie R8: w app/build.gradle.kts -> buildTypes -> release ustaw
# isMinifyEnabled = true oraz isShrinkResources = true.

# Zachowaj informacje o liniach w stosach błędów
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Modele domenowe, encje Room i klasy DTO parsera WYDOT
-keep class com.wyoroad.conditions.data.model.** { *; }
-keep class com.wyoroad.conditions.data.local.** { *; }
-keep class com.wyoroad.conditions.data.remote.** { *; }
-keep interface com.wyoroad.conditions.data.source.RoadDataSource { *; }
-keep class com.wyoroad.conditions.data.source.** { *; }

# Serializacja Kotlinx / Room
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keepclassmembers class * {
    @androidx.room.ColumnInfo <fields>;
    @androidx.room.PrimaryKey <fields>;
    @android.webkit.JavascriptInterface <methods>;
}
-keep class * extends androidx.room.RoomDatabase
-dontwarn org.jsoup.**
-keep class org.jsoup.nodes.** { *; }

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**

# OpenStreetMap (osmdroid)
-dontwarn org.osmdroid.**
-keep class org.osmdroid.** { *; }
