package com.github.ideastudios.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.widget.ArrayAdapter;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.github.ideastudios.R;
import com.github.ideastudios.databinding.DialogPortConfigBinding;
import com.github.ideastudios.serial.SerialConfig;
import com.github.ideastudios.serialport.UsbSerialConnection;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 串口参数配置对话框构建器（从 PortFragment 拆出，保持单一职责）。
 */
public final class PortConfigDialogHelper {

    private PortConfigDialogHelper() {
    }

    public static void show(@NonNull Context context,
                            @NonNull PortHost host,
                            int portIndex,
                            boolean isPortCurrentlyOpen,
                            @NonNull Runnable onSaved) {
        final SerialConfig config = host.getSettings().ports[portIndex];
        DialogPortConfigBinding d = DialogPortConfigBinding.inflate(LayoutInflater.from(context));

        d.radioNative.setChecked(config.driverType == SerialConfig.DRIVER_NATIVE);
        d.radioUsb.setChecked(config.driverType == SerialConfig.DRIVER_USB);

        final List<String> nativePaths = new ArrayList<>(host.listNativeDevicePaths());
        if (config.driverType == SerialConfig.DRIVER_NATIVE
                && config.devicePath != null
                && !config.devicePath.isEmpty()
                && !nativePaths.contains(config.devicePath)
                && (nativePaths.isEmpty() || new File(config.devicePath).exists())) {
            nativePaths.add(0, config.devicePath);
        }
        final List<UsbSerialConnection.UsbPortInfo> usbInfos = host.listUsbPortInfos();
        List<String> usbNames = new ArrayList<>(usbInfos.size());
        for (UsbSerialConnection.UsbPortInfo info : usbInfos) {
            usbNames.add(info.displayName);
        }
        if (usbNames.isEmpty()) {
            usbNames.add(context.getString(R.string.usb_none));
        }
        final ArrayAdapter<String> nativeAdapter =
                spinnerAdapter(context, nativePaths.toArray(new String[0]));
        final ArrayAdapter<String> usbAdapter =
                spinnerAdapter(context, usbNames.toArray(new String[0]));

        Runnable applyModeUi = () -> {
            boolean usb = d.radioUsb.isChecked();
            d.spinnerDevice.setAdapter(usb ? usbAdapter : nativeAdapter);
            d.editTextManualPath.setEnabled(!usb);
            // 当前 usb-serial-for-android 3.4.6 驱动层未暴露流控开关，USB 模式下禁用以免误导
            d.spinnerFlow.setEnabled(!usb);
            if (usb) {
                d.spinnerFlow.setSelection(SerialConfig.FLOW_NONE);
            }
        };
        applyModeUi.run();

        if (config.driverType == SerialConfig.DRIVER_NATIVE) {
            int sel = nativePaths.indexOf(config.devicePath);
            if (sel >= 0) {
                d.spinnerDevice.setSelection(sel);
            }
        } else {
            int usbSel = UsbSerialConnection.findMatchingPortIndex(usbInfos, config);
            if (usbSel >= 0) {
                d.spinnerDevice.setSelection(usbSel);
            }
        }
        d.radioGroupMode.setOnCheckedChangeListener((group, checkedId) -> applyModeUi.run());

        // 波特率
        final String[] bauds = context.getResources().getStringArray(R.array.baudrates_value);
        d.spinnerBaud.setAdapter(spinnerAdapter(context, bauds));
        String currentBaud = String.valueOf(config.baudRate);
        for (int i = 0; i < bauds.length; i++) {
            if (bauds[i].equals(currentBaud)) {
                d.spinnerBaud.setSelection(i);
                break;
            }
        }

        // 数据位 / 校验位 / 停止位 / 流控
        d.spinnerDataBits.setAdapter(spinnerAdapter(context, new String[]{"5", "6", "7", "8"}));
        d.spinnerDataBits.setSelection(Math.max(0, Math.min(3, config.dataBits - 5)));
        d.spinnerParity.setAdapter(
                spinnerAdapter(context, context.getResources().getStringArray(R.array.parity_options)));
        d.spinnerParity.setSelection(Math.max(0, Math.min(4, config.parity)));
        d.spinnerStopBits.setAdapter(spinnerAdapter(context, new String[]{"1", "2"}));
        d.spinnerStopBits.setSelection(config.stopBits == 2 ? 1 : 0);
        d.spinnerFlow.setAdapter(
                spinnerAdapter(context, context.getResources().getStringArray(R.array.flow_options)));
        if (config.driverType == SerialConfig.DRIVER_NATIVE) {
            d.spinnerFlow.setSelection(Math.max(0, Math.min(2, config.flowControl)));
        } else {
            d.spinnerFlow.setSelection(SerialConfig.FLOW_NONE);
        }

        new MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.dialog_port_settings))
                .setView(d.getRoot())
                .setPositiveButton(context.getString(R.string.dialog_ok), (dialog, which) -> {
                    config.driverType = d.radioUsb.isChecked()
                            ? SerialConfig.DRIVER_USB : SerialConfig.DRIVER_NATIVE;
                    if (config.driverType == SerialConfig.DRIVER_NATIVE) {
                        String manual = d.editTextManualPath.getText().toString().trim();
                        int pos = d.spinnerDevice.getSelectedItemPosition();
                        if (!manual.isEmpty()) {
                            config.devicePath = manual;
                        } else if (!nativePaths.isEmpty() && pos >= 0 && pos < nativePaths.size()) {
                            config.devicePath = nativePaths.get(pos);
                        }
                    } else {
                        int pos = d.spinnerDevice.getSelectedItemPosition();
                        if (!usbInfos.isEmpty() && pos >= 0 && pos < usbInfos.size()) {
                            UsbSerialConnection.UsbPortInfo info = usbInfos.get(pos);
                            config.usbVid = info.device.getVendorId();
                            config.usbPid = info.device.getProductId();
                            config.usbPortIndex = info.portIndex;
                            config.usbDevicePath = info.device.getDeviceName();
                            String name = info.device.getProductName();
                            config.usbDeviceName = name != null ? name : info.displayName;
                            config.devicePath = info.displayName;
                        }
                    }
                    int baudPos = d.spinnerBaud.getSelectedItemPosition();
                    if (baudPos >= 0 && baudPos < bauds.length) {
                        try {
                            config.baudRate = Integer.parseInt(bauds[baudPos]);
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    config.dataBits = d.spinnerDataBits.getSelectedItemPosition() + 5;
                    config.parity = d.spinnerParity.getSelectedItemPosition();
                    config.stopBits = d.spinnerStopBits.getSelectedItemPosition() == 1 ? 2 : 1;
                    config.flowControl = config.driverType == SerialConfig.DRIVER_NATIVE
                            ? d.spinnerFlow.getSelectedItemPosition()
                            : SerialConfig.FLOW_NONE;

                    host.saveSettings();
                    host.updateTabDeviceInfo(portIndex);
                    onSaved.run();
                    if (isPortCurrentlyOpen) {
                        Toast.makeText(context, context.getString(R.string.config_saved),
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(context.getString(R.string.dialog_cancel), null)
                .show();
    }

    @NonNull
    private static ArrayAdapter<String> spinnerAdapter(@NonNull Context context,
                                                       @NonNull String[] items) {
        ArrayAdapter<String> adapter =
                new ArrayAdapter<>(context, android.R.layout.simple_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }
}
