/*
 * Copyright 2009 Cedric Priscal
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.github.ideastudios.serialport;

import android.util.Log;

import androidx.annotation.NonNull;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

public class SerialPort {

    private static final String TAG = "SerialPort";

    /*
     * Do not remove or rename the field mFd: it is used by native method close();
     */
    private FileDescriptor mFd;
    private final FileInputStream mFileInputStream;
    private final FileOutputStream mFileOutputStream;

    /**
     * 完整参数构造：数据位/停止位/校验位/流控
     *
     * @param parity      0=无 1=奇 2=偶 3=标 4=空（与 usb-serial-for-android 常量一致）
     * @param flowcontrol 0=无 1=RTS/CTS 2=XON/XOFF
     */
    public SerialPort(@NonNull File device, int baudrate, int databits, int stopbits,
                      int parity, int flowcontrol, int flags)
            throws SecurityException, IOException {

        String absPath = SerialPathValidator.validateDevicePath(device.getPath().replace('\\', '/'));

        /* Check access permission */
        if (!device.canRead() || !device.canWrite()) {
            grantReadWriteViaSu(device, absPath);
        }

        mFd = open(absPath, baudrate, databits, stopbits, parity, flowcontrol, flags);
        if (mFd == null) {
            Log.e(TAG, "native open returns null for " + absPath);
            throw new SerialPortException(
                    SerialPortException.Reason.NATIVE_OPEN_FAILED,
                    "Cannot open serial device: " + absPath,
                    absPath);
        }
        mFileInputStream = new FileInputStream(mFd);
        mFileOutputStream = new FileOutputStream(mFd);
    }

    /** 兼容旧接口：默认 8N1、无流控 */
    public SerialPort(@NonNull File device, int baudrate, int flags)
            throws SecurityException, IOException {
        this(device, baudrate, 8, 1, 0, 0, flags);
    }

    private static final String[] SU_CANDIDATES = {
            "/system/xbin/su",
            "/system/bin/su",
            "/sbin/su",
            "/vendor/bin/su",
            "/su/bin/su"
    };

    @NonNull
    private static String resolveSuBinary() {
        for (String candidate : SU_CANDIDATES) {
            File f = new File(candidate);
            if (f.exists()) {
                return candidate;
            }
        }
        return "su";
    }

    private static void grantReadWriteViaSu(@NonNull File device, @NonNull String absPath)
            throws SecurityException {
        Process su = null;
        try {
            su = Runtime.getRuntime().exec(resolveSuBinary());
            String cmd = "chmod 666 " + SerialPathValidator.shellSingleQuote(absPath) + "\nexit\n";
            try (OutputStream suOut = su.getOutputStream()) {
                suOut.write(cmd.getBytes(StandardCharsets.UTF_8));
                suOut.flush();
            }
            if ((su.waitFor() != 0) || !device.canRead() || !device.canWrite()) {
                throw new SecurityException("su chmod failed for " + absPath);
            }
        } catch (SecurityException e) {
            throw e;
        } catch (Exception e) {
            Log.w(TAG, "Failed to request root permission for " + absPath, e);
            throw new SecurityException("Unable to acquire serial port permission");
        } finally {
            if (su != null) {
                su.destroy();
            }
        }
    }

    public InputStream getInputStream() {
        return mFileInputStream;
    }

    public OutputStream getOutputStream() {
        return mFileOutputStream;
    }

    // JNI
    private static native FileDescriptor open(String path, int baudrate, int databits,
                                              int stopbits, int parity, int flowcontrol,
                                              int flags);

    /**
     * 关闭底层文件描述符（先将 mFd.descriptor 置为 -1 再 close，唤醒阻塞中的 read 线程且防止 GC 二次关闭）。
     */
    public native void close();

    static {
        System.loadLibrary("serialport");
    }
}
