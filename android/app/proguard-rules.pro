# JNI: native methods are looked up by name (Java_org_innoextract_android_NativeLib_*).
-keepclasseswithmembernames class org.innoextract.android.NativeLib {
    native <methods>;
}
# JNI calls these callback methods by name and signature (GetMethodID in innoextract_jni.cpp).
-keep interface org.innoextract.android.NativeLib$Callback { *; }
-keepclassmembers class * implements org.innoextract.android.NativeLib$Callback {
    public void onLine(java.lang.String, boolean);
    public void onProgress(float, java.lang.String);
}

# Keep class names readable in crash logs.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
