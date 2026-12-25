package com.github.ideastudios.ui;

import android.hardware.usb.UsbDevice;

import androidx.annotation.NonNull;

import com.github.ideastudios.bean.AppSettings;
import com.github.ideastudios.serial.SerialControl;
import com.github.ideastudios.serialport.UsbSerialConnection;

import java.util.List;

/**
 * 串口子页面与宿主 Activity 的交互契约，解除 Fragment 对具体 Activity 类的强耦合。
 */
public interface PortHost {

    /** USB 权限请求结果回调 */
    interface UsbPermissionCallback {
        void onResult(boolean granted);
    }

    @NonNull
    AppSettings getSettings();

    @NonNull
    SerialControl getSerialControl(int portIndex);

    void saveSettings();

    @NonNull
    List<String> listNativeDevicePaths();

    @NonNull
    List<UsbSerialConnection.UsbPortInfo> listUsbPortInfos();

    void showPortError(@NonNull String title, @NonNull String message);

    void requestUsbPermission(@NonNull UsbDevice device, @NonNull UsbPermissionCallback callback);

    void updateTabDeviceInfo(int portIndex);

    void onUnreadChanged(int portIndex, int unread);

    /** 判断指定端口 Tab 是否为当前选中的可见标签页 */
    boolean isPortSelected(int portIndex);

    /** 全局共享配置（Hex 显示模式、快捷命令库等）变更后通知所有已挂载的串口页同步 */
    void notifyGlobalSettingsChanged();

    /** 启动后台文件分块发送任务 */
    void startFileSend(@NonNull byte[] data, int chunk, int interval);
}
