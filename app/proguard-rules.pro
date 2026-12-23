# FORJA — Reguli R8 / ProGuard sigure pentru producție și Google Play Console.
# Păstrăm intacte toate clasele, metodele și modelele FORJA (Firestore POJO, Room, JSON, servicii Android),
# în timp ce R8 elimină codul mort din bibliotecile externe (ex. iconițele nefolosite din material-icons-extended)
# și generează automat BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map în FORJA.aab.

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations

# Codul aplicației FORJA — protejat integral împotriva ștergerii/redenumirii prin reflecție (Firestore, Room, Serialization, JNI)
-keep class com.forja.app.** { *; }
-keepclassmembers class com.forja.app.** { *; }

# Kotlinx Serialization & Coroutines
-keepclassmembers class kotlinx.serialization.json.** { *; }
-dontwarn kotlinx.serialization.**
-dontwarn kotlinx.coroutines.**

# Firebase, Google Play Services, ML Kit Barcode & MapLibre Native JNI
-keep class com.google.firebase.** { *; }
-keep class org.maplibre.** { *; }
-keep class com.google.mlkit.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.maplibre.**
-dontwarn com.google.android.gms.**
-dontwarn com.google.mlkit.**
