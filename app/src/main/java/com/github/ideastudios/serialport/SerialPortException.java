package com.github.ideastudios.serialport;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;

/**
 * 串口驱动结构化异常：携带机器可读的 {@link Reason}，便于 UI 层按当前语言本地化展示，
 * 同时保持纯 Java 无 Android 依赖，便于主机 JVM 单元测试。
 */
public class SerialPortException extends IOException {

    public enum Reason {
        PATH_EMPTY,
        PATH_INVALID,
        PATH_ILLEGAL_CHAR,
        PATH_TRAVERSAL,
        NATIVE_OPEN_FAILED,
        PORT_NOT_OPEN,
        STREAM_ENDED
    }

    @NonNull
    private final Reason reason;
    @Nullable
    private final String detail;

    public SerialPortException(@NonNull Reason reason, @NonNull String message, @Nullable String detail) {
        super(message);
        this.reason = reason;
        this.detail = detail;
    }

    public SerialPortException(@NonNull Reason reason, @NonNull String message) {
        this(reason, message, null);
    }

    @NonNull
    public Reason getReason() {
        return reason;
    }

    @Nullable
    public String getDetail() {
        return detail;
    }
}
