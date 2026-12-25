# Preserve source line numbers for crash diagnostics
-keepattributes SourceFile,LineNumberTable
-keepattributes Signature,*Annotation*

# JNI: SerialPort native methods and mFd field accessed from SerialPort.c
-keep class com.github.ideastudios.serialport.SerialPort {
    private java.io.FileDescriptor mFd;
    native <methods>;
}

# Gson serialized/deserialized models (fields accessed via reflection)
-keep class com.github.ideastudios.bean.** { <fields>; <init>(); }
-keep class com.github.ideastudios.serial.SerialConfig { <fields>; <init>(); }
-keep class com.github.ideastudios.util.UpdateChecker$Feed { <fields>; <init>(); }
