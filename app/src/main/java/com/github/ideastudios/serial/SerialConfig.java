package com.github.ideastudios.serial;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * 串口配置（驱动类型、设备、波特率、数据位、停止位、校验位、流控）
 */
public class SerialConfig {

    /** 板载串口（/dev/ttyS* 等，通常需要 root 权限） */
    public static final int DRIVER_NATIVE = 0;
    /** USB OTG 串口（CH340/CP210x/FTDI/PL2303/CDC，免 root） */
    public static final int DRIVER_USB = 1;

    /* 校验位常量，与 usb-serial-for-android 及 native 层保持一致 */
    public static final int PARITY_NONE = 0;
    public static final int PARITY_ODD = 1;
    public static final int PARITY_EVEN = 2;
    public static final int PARITY_MARK = 3;
    public static final int PARITY_SPACE = 4;

    /* 流控常量 */
    public static final int FLOW_NONE = 0;
    public static final int FLOW_RTSCTS = 1;
    public static final int FLOW_XONXOFF = 2;

    public int driverType = DRIVER_NATIVE;
    /** 板载设备路径（如 /dev/ttyS1）；USB 模式下存放显示摘要 */
    public String devicePath = "/dev/ttyS0";
    /** USB 设备标识（仅 USB 模式有效） */
    public int usbVid = -1;
    public int usbPid = -1;
    public int usbPortIndex = 0;
    /** USB 系统设备路径（如 /dev/bus/usb/001/002），用于区分同 VID/PID 的多块串口板 */
    public String usbDevicePath = "";
    /** USB 设备显示名（如 "CH340"） */
    public String usbDeviceName = "";

    public int baudRate = 115200;
    public int dataBits = 8;
    public int stopBits = 1;
    public int parity = PARITY_NONE;
    public int flowControl = FLOW_NONE;
    /** 自动发送间隔（毫秒） */
    public int autoSendIntervalMs = 500;

    /** 创建深拷贝快照：防止串口打开期间 UI 修改下次配置污染当前活动连接状态 */
    @NonNull
    public SerialConfig copy() {
        SerialConfig c = new SerialConfig();
        c.driverType = this.driverType;
        c.devicePath = this.devicePath;
        c.usbVid = this.usbVid;
        c.usbPid = this.usbPid;
        c.usbPortIndex = this.usbPortIndex;
        c.usbDevicePath = this.usbDevicePath;
        c.usbDeviceName = this.usbDeviceName;
        c.baudRate = this.baudRate;
        c.dataBits = this.dataBits;
        c.stopBits = this.stopBits;
        c.parity = this.parity;
        c.flowControl = this.flowControl;
        c.autoSendIntervalMs = this.autoSendIntervalMs;
        return c;
    }

    /** 校验并修正反序列化后可能越界或为空的字段 */
    public void sanitize(int defaultIndex) {
        if (driverType != DRIVER_NATIVE && driverType != DRIVER_USB) {
            driverType = DRIVER_NATIVE;
        }
        if (devicePath == null || devicePath.isEmpty()) {
            devicePath = "/dev/ttyS" + defaultIndex;
        }
        if (usbDevicePath == null) {
            usbDevicePath = "";
        }
        if (usbDeviceName == null) {
            usbDeviceName = "";
        }
        if (baudRate <= 0) {
            baudRate = 115200;
        }
        if (dataBits < 5 || dataBits > 8) {
            dataBits = 8;
        }
        if (stopBits != 1 && stopBits != 2) {
            stopBits = 1;
        }
        if (parity < PARITY_NONE || parity > PARITY_SPACE) {
            parity = PARITY_NONE;
        }
        if (flowControl < FLOW_NONE || flowControl > FLOW_XONXOFF) {
            flowControl = FLOW_NONE;
        }
        if (autoSendIntervalMs <= 0) {
            autoSendIntervalMs = 500;
        }
    }

    /** 是否配置了具体的系统级 USB 设备路径（用于区分多块同 VID/PID 串口板） */
    public boolean hasUsbDevicePath() {
        return usbDevicePath != null && !usbDevicePath.isEmpty();
    }

    /** 判断指定 USB 设备（VID/PID + 系统路径）是否与当前配置严格匹配（拔出检测用） */
    public boolean matchesUsbDevice(int vid, int pid, @Nullable String deviceName) {
        if (driverType != DRIVER_USB || usbVid != vid || usbPid != pid) {
            return false;
        }
        return !hasUsbDevicePath() || usbDevicePath.equals(deviceName);
    }

    /** Tab 上的设备短名：USB 用设备名，板载取路径末段（如 ttyS1） */
    @NonNull
    public String getShortDeviceName() {
        if (driverType == DRIVER_USB) {
            if (usbDeviceName != null && !usbDeviceName.isEmpty()) {
                return usbDeviceName;
            }
            return devicePath != null ? devicePath : "";
        }
        String path = devicePath == null ? "" : devicePath;
        int idx = path.lastIndexOf('/');
        return idx >= 0 ? path.substring(idx + 1) : path;
    }

    /** 状态栏展示的设备名 */
    @NonNull
    public String getDisplayDeviceName() {
        if (driverType == DRIVER_USB) {
            return usbDeviceName != null && !usbDeviceName.isEmpty()
                    ? usbDeviceName : (devicePath != null ? devicePath : "USB");
        }
        return devicePath != null ? devicePath : "";
    }

    /** 人类可读的参数摘要，如 "115200 8N1" */
    @NonNull
    public String describe() {
        char p;
        switch (parity) {
            case PARITY_ODD: p = 'O'; break;
            case PARITY_EVEN: p = 'E'; break;
            case PARITY_MARK: p = 'M'; break;
            case PARITY_SPACE: p = 'S'; break;
            default: p = 'N'; break;
        }
        // USB 串口当前驱动层不启用流控，仅板载模式展示流控后缀
        String flow = "";
        if (driverType == DRIVER_NATIVE) {
            flow = flowControl == FLOW_RTSCTS ? " RTS/CTS"
                    : flowControl == FLOW_XONXOFF ? " XON/XOFF" : "";
        }
        return String.format(Locale.US, "%d %d%s%d%s", baudRate, dataBits, p, stopBits, flow);
    }
}
