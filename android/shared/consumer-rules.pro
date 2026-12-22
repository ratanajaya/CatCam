# The WebRTC AAR loads Java classes and methods by name from JNI, including
# during JNI_OnLoad. Both apps need these entry points in optimized APKs.
-keep class org.webrtc.** { *; }
-keepclasseswithmembers class org.jni_zero.** {
    @org.jni_zero.CalledByNative <methods>;
}
