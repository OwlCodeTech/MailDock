# Keep UniFFI / JNA native bindings, structs & callback interfaces
-keepattributes Signature,InnerClasses,EnclosingMethod
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { *; }
-keep class * implements com.sun.jna.Library { *; }
-keep class * implements com.sun.jna.Callback { *; }
-keep class * extends com.sun.jna.Structure { *; }
-keepclassmembers class * extends com.sun.jna.Structure {
    public <fields>;
    public <init>(...);
}
-keep class uniffi.maildock_uniffi.** { *; }
-keepclassmembers class uniffi.maildock_uniffi.** { *; }

# Keep WorkManager worker instantiated reflectively
-keep class com.maildock.android.sync.MailSyncWorker { *; }

# Optional runtime reflection / third-party warnings
-dontwarn com.google.android.gms.**
-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
