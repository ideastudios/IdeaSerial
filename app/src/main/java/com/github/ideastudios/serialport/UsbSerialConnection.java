package com.github.ideastudios.serialport;

import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.github.ideastudios.R;
import com.github.ideastudios.serial.SerialConfig;
import com.github.ideastudios.serial.SerialConnection;
import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.hoho.android.usbserial.driver.UsbSerialProber;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * USB OTG 串口连接（基于 usb-serial-for-android，免 root）
 * 支持 CH340/CH341、CP210x、FTDI、PL2303、CDC/ACM 等芯片
 */
public class UsbSerialConnection implements SerialConnection {

    private static final int READ_TIMEOUT_MS = 100;
    private static final int WRITE_TIMEOUT_MS = 1000;

    private final Context appContext;
    private final UsbManager usbManager;
    private final SerialConfig config;
    private final UsbSerialPort port;
    private volatile UsbDeviceConnection deviceConnection;

    /**
     * @throws IOException 未找到匹配的 USB 串口设备
     */
    public UsbSerialConnection(@NonNull Context context, @NonNull SerialConfig config) throws IOException {
        this.appContext = context.getApplicationContext();
        this.usbManager = (UsbManager) this.appContext.getSystemService(Context.USB_SERVICE);
        if (this.usbManager == null) {
            throw new IOException(this.appContext.getString(R.string.err_usb_host_unsupported));
        }
        this.config = config;
        this.port = findPort(this.appContext, usbManager, config);
    }

    private static UsbSerialPort findPort(@NonNull Context context,
                                          @NonNull UsbManager usbManager,
                                          @NonNull SerialConfig config)
            throws IOException {
        UsbSerialDriver driver = findDriver(context, usbManager, config);
        List<UsbSerialPort> ports = driver.getPorts();
        if (ports.isEmpty()) {
            throw new IOException(context.getString(R.string.err_usb_no_ports));
        }
        int index = config.usbPortIndex;
        if (index < 0 || index >= ports.size()) {
            index = 0;
        }
        return ports.get(index);
    }

    private static UsbSerialDriver findDriver(@NonNull Context context,
                                              @NonNull UsbManager usbManager,
                                              @NonNull SerialConfig config)
            throws IOException {
        UsbSerialProber prober = UsbSerialProber.getDefaultProber();
        List<UsbSerialDriver> drivers = prober.findAllDrivers(usbManager);
        UsbSerialDriver fallback = null;
        boolean hasDevicePath = config.hasUsbDevicePath();
        for (UsbSerialDriver driver : drivers) {
            UsbDevice device = driver.getDevice();
            if (device.getVendorId() == config.usbVid && device.getProductId() == config.usbPid) {
                if (hasDevicePath && config.usbDevicePath.equals(device.getDeviceName())) {
                    return driver;
                }
                if (fallback == null) {
                    fallback = driver;
                }
            }
        }
        if (fallback != null) {
            return fallback;
        }
        throw new IOException(context.getString(R.string.err_usb_device_not_found,
                config.usbVid, config.usbPid));
    }

    @Override
    public void open() throws IOException {
        UsbDeviceConnection conn = usbManager.openDevice(port.getDevice());
        if (conn == null) {
            throw new IOException(appContext.getString(R.string.err_usb_open_permission));
        }
        deviceConnection = conn;
        try {
            port.open(conn);
            port.setParameters(
                    config.baudRate,
                    mapDataBits(config.dataBits),
                    mapStopBits(config.stopBits),
                    mapParity(config.parity));
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    private static int mapDataBits(int dataBits) {
        switch (dataBits) {
            case 5: return UsbSerialPort.DATABITS_5;
            case 6: return UsbSerialPort.DATABITS_6;
            case 7: return UsbSerialPort.DATABITS_7;
            default: return UsbSerialPort.DATABITS_8;
        }
    }

    private static int mapStopBits(int stopBits) {
        return stopBits == 2 ? UsbSerialPort.STOPBITS_2 : UsbSerialPort.STOPBITS_1;
    }

    private static int mapParity(int parity) {
        switch (parity) {
            case SerialConfig.PARITY_ODD: return UsbSerialPort.PARITY_ODD;
            case SerialConfig.PARITY_EVEN: return UsbSerialPort.PARITY_EVEN;
            case SerialConfig.PARITY_MARK: return UsbSerialPort.PARITY_MARK;
            case SerialConfig.PARITY_SPACE: return UsbSerialPort.PARITY_SPACE;
            case SerialConfig.PARITY_NONE:
            default:
                return UsbSerialPort.PARITY_NONE;
        }
    }

    @Override
    public int read(byte[] buffer) throws IOException {
        return port.read(buffer, READ_TIMEOUT_MS);
    }

    @Override
    public void write(byte[] data) throws IOException {
        port.write(data, WRITE_TIMEOUT_MS);
    }

    @Override
    public synchronized void close() {
        try {
            port.close();
        } catch (IOException ignored) {
        }
        UsbDeviceConnection conn = deviceConnection;
        deviceConnection = null;
        if (conn != null) {
            conn.close();
        }
    }

    //----------------------------------------------------
    /** USB 串口描述信息，供 UI 枚举选择 */
    public static class UsbPortInfo {
        public final UsbDevice device;
        public final UsbSerialPort port;
        public final int portIndex;
        public final String displayName;
        public final boolean hasPermission;

        UsbPortInfo(UsbDevice device, UsbSerialPort port, int portIndex, boolean hasPermission) {
            this.device = device;
            this.port = port;
            this.portIndex = portIndex;
            this.hasPermission = hasPermission;
            String productName = device.getProductName();
            this.displayName = String.format(Locale.US, "%s VID=%04X PID=%04X [%d]",
                    productName != null ? productName : "USB", device.getVendorId(),
                    device.getProductId(), portIndex);
        }
    }

    /** 列出当前插着的所有 USB 串口 */
    @NonNull
    public static List<UsbPortInfo> listAvailablePorts(@NonNull Context context) {
        List<UsbPortInfo> result = new ArrayList<>();
        UsbManager usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (usbManager == null) {
            return result;
        }
        UsbSerialProber prober = UsbSerialProber.getDefaultProber();
        for (UsbSerialDriver driver : prober.findAllDrivers(usbManager)) {
            UsbDevice device = driver.getDevice();
            boolean permitted = usbManager.hasPermission(device);
            List<UsbSerialPort> ports = driver.getPorts();
            for (int i = 0; i < ports.size(); i++) {
                result.add(new UsbPortInfo(device, ports.get(i), i, permitted));
            }
        }
        return result;
    }

    /**
     * 在已枚举的 USB 端口列表中查找与配置最匹配的一项：
     * 优先匹配 VID + PID + portIndex + 系统设备路径；若重新插拔后总线路径变化，则回退匹配首个同 VID/PID/portIndex 设备。
     *
     * @return 匹配的下标，未找到返回 -1
     */
    public static int findMatchingPortIndex(@NonNull List<UsbPortInfo> infos,
                                            @NonNull SerialConfig config) {
        int fallbackIdx = -1;
        boolean hasDevicePath = config.hasUsbDevicePath();
        for (int i = 0; i < infos.size(); i++) {
            UsbPortInfo info = infos.get(i);
            if (info.device.getVendorId() == config.usbVid
                    && info.device.getProductId() == config.usbPid
                    && info.portIndex == config.usbPortIndex) {
                if (hasDevicePath && config.usbDevicePath.equals(info.device.getDeviceName())) {
                    return i;
                }
                if (fallbackIdx < 0) {
                    fallbackIdx = i;
                }
            }
        }
        return fallbackIdx;
    }

    @Nullable
    public static UsbPortInfo findMatchingPort(@NonNull List<UsbPortInfo> infos,
                                               @NonNull SerialConfig config) {
        int idx = findMatchingPortIndex(infos, config);
        return idx >= 0 ? infos.get(idx) : null;
    }

    /** 判断某 USB 设备当前是否已授权 */
    public static boolean hasPermission(@NonNull Context context, @Nullable UsbDevice device) {
        if (device == null) {
            return false;
        }
        UsbManager usbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        return usbManager != null && usbManager.hasPermission(device);
    }
}
