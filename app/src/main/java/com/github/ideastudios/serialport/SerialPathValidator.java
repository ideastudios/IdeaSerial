package com.github.ideastudios.serialport;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;

/**
 * 板载串口设备路径安全校验与 Shell 转义（纯 Java 实现，便于跨平台 JVM 单元测试）。
 */
final class SerialPathValidator {

    private static final String FORBIDDEN_SHELL_CHARS = ";|&$`<>\\\"'*?[]{}!#~()";

    private SerialPathValidator() {
    }

    /**
     * 校验串口设备路径必须位于 /dev/ 下，不含路径穿越（..）、控制字符或危险 Shell 元字符。
     */
    @NonNull
    static String validateDevicePath(@Nullable String rawPath) throws IOException {
        if (rawPath == null) {
            throw new SerialPortException(
                    SerialPortException.Reason.PATH_EMPTY,
                    "Serial device path is empty");
        }
        String path = rawPath.trim();
        if (!path.startsWith("/dev/") || path.length() <= "/dev/".length()) {
            throw new SerialPortException(
                    SerialPortException.Reason.PATH_INVALID,
                    "Invalid serial device path: " + rawPath,
                    rawPath);
        }
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c <= 0x20 || c == 0x7F || FORBIDDEN_SHELL_CHARS.indexOf(c) >= 0) {
                throw new SerialPortException(
                        SerialPortException.Reason.PATH_ILLEGAL_CHAR,
                        "Serial device path contains illegal characters: " + rawPath,
                        rawPath);
            }
        }
        String[] segments = path.split("/");
        for (String seg : segments) {
            if (".".equals(seg) || "..".equals(seg)) {
                throw new SerialPortException(
                        SerialPortException.Reason.PATH_TRAVERSAL,
                        "Relative path traversal is not allowed: " + rawPath,
                        rawPath);
            }
        }
        return path;
    }

    /** POSIX Shell 单引号安全转义 */
    @NonNull
    static String shellSingleQuote(@NonNull String arg) {
        return "'" + arg.replace("'", "'\\''") + "'";
    }
}
