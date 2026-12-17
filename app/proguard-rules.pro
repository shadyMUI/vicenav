# MapLibre Native uses JNI callbacks and reflection on some model classes.
-keep class org.maplibre.android.** { *; }
-keep class org.maplibre.geojson.** { *; }
-dontwarn org.maplibre.android.**

# kotlinx.serialization keeps generated serializers through @Serializable models.
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class com.vicemaps.vicenav.** {
    *** Companion;
}
-keepclasseswithmembers class com.vicemaps.vicenav.** {
    kotlinx.serialization.KSerializer serializer(...);
}
