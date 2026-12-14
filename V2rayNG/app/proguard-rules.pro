# Allow R8 shrinking and bytecode optimization while keeping DEX names readable.
# Preserve source locations; archive each release mapping for Retrace after method inlining.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# Guava uses this optional J2ObjC annotation only for Objective-C memory management, not on Android.
-dontwarn com.google.j2objc.annotations.RetainedWith

# Gson reads generic signatures, annotations and TypeToken subclasses at runtime.
-keepattributes Signature,RuntimeVisibleAnnotations,AnnotationDefault,InnerClasses,EnclosingMethod
-keep class com.google.gson.reflect.TypeToken
-keep class * extends com.google.gson.reflect.TypeToken

# JSON protocol models, including nested beans stored in Any-typed fields.
# Preserve reflective construction and fields, not unrelated model methods.
-keep class com.v2ray.ang.dto.core.V2rayConfig {
    <init>(...);
    !static !transient <fields>;
}
-keep class com.v2ray.ang.dto.core.V2rayConfig$** {
    <init>(...);
    !static !transient <fields>;
}
-keep class com.v2ray.ang.dto.share.V2rayNShareItem {
    <init>(...);
    !static !transient <fields>;
}
-keep class com.v2ray.ang.dto.share.V2rayNShareItem$** {
    <init>(...);
    !static !transient <fields>;
}
-keep class com.v2ray.ang.dto.share.VmessQRCode {
    <init>(...);
    !static !transient <fields>;
}
-keep class com.v2ray.ang.dto.update.GitHubRelease {
    <init>(...);
    !static !transient <fields>;
}
-keep class com.v2ray.ang.dto.update.GitHubRelease$Asset {
    <init>(...);
    !static !transient <fields>;
}
-keep class com.v2ray.ang.dto.network.IPAPIInfo {
    <init>(...);
    !static !transient <fields>;
}
-keep class com.v2ray.ang.dto.network.IPAPIInfo$LocationBean {
    <init>(...);
    !static !transient <fields>;
}
-keep class com.v2ray.ang.dto.network.CertSha256Request {
    <init>(...);
    !static !transient <fields>;
}
-keep class com.v2ray.ang.dto.network.CertSha256Result {
    <init>(...);
    !static !transient <fields>;
}
-keep class com.v2ray.ang.dto.about.TranslatorsCredit {
    <init>(...);
    !static !transient <fields>;
}
-keep class com.v2ray.ang.dto.about.Contributor {
    <init>(...);
    !static !transient <fields>;
}

# Import spools, routing exports, dedupe hashes and stored WebDAV settings use Gson.
-keep class com.v2ray.ang.dto.profile.ProfileImportRecord {
    <init>(...);
    !static !transient <fields>;
}
-keep class com.v2ray.ang.data.entities.ProfileItem {
    <init>(...);
    !static !transient <fields>;
}
-keep enum com.v2ray.ang.enums.profile.EConfigType { *; }
-keep class com.v2ray.ang.data.entities.RulesetItem {
    <init>(...);
    !static !transient <fields>;
}
-keep class com.v2ray.ang.data.entities.WebDavConfig {
    <init>(...);
    !static !transient <fields>;
}

# Cross-process Intent messages and saved-state objects use Java serialization.
-keep class com.v2ray.ang.** implements java.io.Serializable {
    !static !transient <fields>;
    static final long serialVersionUID;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    private void readObjectNoData();
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# Native code resolves generated Go bindings and calls Java callback methods via JNI.
-keep class go.** { *; }
-keep class libv2ray.** { *; }
-keepclassmembers class * implements libv2ray.CoreCallbackHandler { public <methods>; }
-keepclassmembers class * implements libv2ray.ProcessFinder { public <methods>; }
-keepclasseswithmembers class com.v2ray.ang.service.TProxyService {
    native <methods>;
}
-keepclasseswithmembers class com.v2ray.ang.service.TProxyService$Companion {
    native <methods>;
}

# Room instantiates the generated implementation reflectively.
-keep class com.v2ray.ang.data.AppDatabase_Impl { <init>(); }

# WorkManager persists this class name; Hilt supplies its assisted constructor.
-keep class com.v2ray.ang.handler.SubscriptionUpdateWorker {
    public <init>(...);
}
