# WorkManager persists worker class names. Keep both the current class and
# the legacy fully-qualified name so work enqueued by older app versions can
# still be instantiated after this package refactor.
-keep class com.marcorx6.library.notification.BlogNotificationWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.marcorx6.library.BlogNotificationWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Preserve generic and annotation metadata used by AndroidX and Google APIs.
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod

# WorkManager stores worker class names for scheduled and resumable work.
-keep class com.marcorx6.library.data.ResumableDownloadWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Junrar 7.5.x discovers the SLF4J 1.7 binding by class name at runtime.
-keep class org.slf4j.impl.StaticLoggerBinder { *; }
-keep class org.slf4j.impl.NOPLoggerFactory { *; }

# Keep JNI entry points with their exact native symbol names.
-keep class com.marcorx6.library.security.NativeSecurityConfig { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
-keepattributes RuntimeVisibleAnnotations,RuntimeInvisibleAnnotations,AnnotationDefault
