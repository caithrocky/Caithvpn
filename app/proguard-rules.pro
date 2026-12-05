# Keep Firestore models and WireGuard JNI/native classes
-keepattributes *Annotation*
-keepclassmembers class * {
    @com.google.firebase.firestore.* <fields>;
    @com.google.firebase.firestore.* <methods>;
}
-keep class com.wireguard.** { *; }
-dontwarn com.wireguard.**
