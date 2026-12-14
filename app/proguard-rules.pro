# Keep kotlinx.serialization serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class pl.pogodnik.**$$serializer { *; }
-keepclassmembers class pl.pogodnik.** {
    *** Companion;
}
-keepclasseswithmembers class pl.pogodnik.** {
    kotlinx.serialization.KSerializer serializer(...);
}
