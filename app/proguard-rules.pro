# WebRTC native bindings
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**

# ViewModels instantiated via reflection
-keepclassmembers class * extends androidx.lifecycle.AndroidViewModel {
    public <init>(android.app.Application);
}

# WFT/1 protocol models & kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keep class com.wifitransfer.app.core.protocol.** { *; }
-keepclassmembers class com.wifitransfer.app.core.protocol.** { *; }
-keep,includedescriptorclasses class com.wifitransfer.app.core.protocol.**$$serializer { *; }
-keepclassmembers class com.wifitransfer.app.core.protocol.**$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room entities & database
-keep class * extends androidx.room.RoomDatabase
-keep class com.wifitransfer.app.data.history.** { *; }

# OkHttp / TLS optional providers
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
