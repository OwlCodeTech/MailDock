# Keep UniFFI / JNA native bindings & callback interfaces
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { *; }
-keep class uniffi.maildock_uniffi.** { *; }
-keepclassmembers class uniffi.maildock_uniffi.** { *; }
-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
