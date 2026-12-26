# métodos nativos são achados pelo nome (JNI): não renomear
-keep class com.example.procam.NativeCore { *; }
-keepclasseswithmembernames class * { native <methods>; }
