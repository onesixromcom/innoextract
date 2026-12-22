# JNI: native methods are looked up by name (Java_com_onesixrom_innoextract_NativeLib_*).
-keepclasseswithmembernames class com.onesixrom.innoextract.NativeLib {
    native <methods>;
}
# JNI calls these callback methods by name and signature (GetMethodID in innoextract_jni.cpp).
-keep interface com.onesixrom.innoextract.NativeLib$Callback { *; }
-keepclassmembers class * implements com.onesixrom.innoextract.NativeLib$Callback {
    public void onLine(java.lang.String, boolean);
    public void onProgress(float, java.lang.String);
}

# Keep class names readable in crash logs.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
