package com.github.ideastudios.serialport;

import androidx.annotation.NonNull;

import com.github.ideastudios.serial.SerialConfig;
import com.github.ideastudios.serial.SerialConnection;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 板载串口连接（native JNI，走 /dev/ttyS*，通常需要 root 权限）
 */
public class NativeSerialConnection implements SerialConnection {

    private final SerialConfig config;
    private volatile SerialPort serialPort;
    private volatile InputStream inputStream;
    private volatile OutputStream outputStream;

    public NativeSerialConnection(@NonNull SerialConfig config) {
        this.config = config;
    }

    @Override
    public void open() throws IOException {
        SerialPort port = new SerialPort(new File(config.devicePath), config.baudRate,
                config.dataBits, config.stopBits, config.parity, config.flowControl, 0);
        serialPort = port;
        inputStream = port.getInputStream();
        outputStream = port.getOutputStream();
    }

    @Override
    public int read(byte[] buffer) throws IOException {
        InputStream in = inputStream;
        if (in == null) {
            throw new SerialPortException(
                    SerialPortException.Reason.PORT_NOT_OPEN, "Serial port is not open");
        }
        int size = in.read(buffer);
        if (size < 0) {
            // EOF：设备被系统或其他进程关闭
            throw new SerialPortException(
                    SerialPortException.Reason.STREAM_ENDED, "Serial stream ended");
        }
        return size;
    }

    @Override
    public void write(byte[] data) throws IOException {
        OutputStream out = outputStream;
        if (out == null) {
            throw new SerialPortException(
                    SerialPortException.Reason.PORT_NOT_OPEN, "Serial port is not open");
        }
        out.write(data);
        out.flush();
    }

    @Override
    public synchronized void close() {
        inputStream = null;
        outputStream = null;
        if (serialPort != null) {
            serialPort.close();
            serialPort = null;
        }
    }
}
