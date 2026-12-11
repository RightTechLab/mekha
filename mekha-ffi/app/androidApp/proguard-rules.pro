# JNA reflects on Library, Callback, and Structure subclasses and is called via JNI from libjnidispatch.so.
-dontwarn com.sun.jna.**
-keepattributes Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations, *Annotation*
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.Library { *; }
-keep class * implements com.sun.jna.Callback { *; }
-keep class * extends com.sun.jna.Structure { *; }

# UniFFI generated bindings (JNA interfaces, structs, callbacks, and @Structure.FieldOrder metadata).
-keep class com.mekha.ffi.** { *; }

# Keep android.print callback shims in their package for PrintDocumentAdapter access.
-keep class android.print.** { *; }
