package com.github.ideastudios.store;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.VisibleForTesting;

import com.github.ideastudios.R;
import com.github.ideastudios.bean.AppSettings;
import com.github.ideastudios.bean.QuickCommand;
import com.github.ideastudios.serial.SerialSession;
import com.github.ideastudios.serialport.SerialPortFinder;
import com.google.gson.Gson;

import java.util.ArrayList;
import java.util.Iterator;

/**
 * 设置持久化：Gson JSON 存入 SharedPreferences，替代旧的 Java 序列化 + Base64 方案
 */
public class SettingsStore {

    private static final String TAG = "SettingsStore";
    private static final String PREFS_NAME = "serial_settings";
    private static final String KEY_SETTINGS_JSON = "settings_json";

    private final Gson gson = new Gson();
    private final SharedPreferences prefs;
    private final Context appContext;

    public SettingsStore(@NonNull Context context) {
        appContext = context.getApplicationContext();
        prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 读取设置；无存档或解析失败时返回默认设置 */
    @NonNull
    public AppSettings load() {
        String json = prefs.getString(KEY_SETTINGS_JSON, null);
        if (json != null) {
            try {
                AppSettings settings = gson.fromJson(json, AppSettings.class);
                if (settings != null) {
                    return sanitize(settings);
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed to parse saved settings, falling back to default", e);
            }
        }
        return createDefault();
    }

    /** 防御旧存档缺字段、null 元素或非法参数范围 */
    @NonNull
    @VisibleForTesting
    public static AppSettings sanitize(@NonNull AppSettings settings) {
        AppSettings defaults = new AppSettings();
        if (settings.ports == null || settings.ports.length != SerialSession.PORT_COUNT) {
            settings.ports = defaults.ports;
        } else {
            for (int i = 0; i < settings.ports.length; i++) {
                if (settings.ports[i] == null) {
                    settings.ports[i] = defaults.ports[i];
                } else {
                    settings.ports[i].sanitize(i);
                }
            }
        }
        if (settings.commands == null) {
            settings.commands = new ArrayList<>();
        } else {
            Iterator<QuickCommand> it = settings.commands.iterator();
            while (it.hasNext()) {
                QuickCommand cmd = it.next();
                if (cmd == null) {
                    it.remove();
                } else {
                    if (cmd.name == null) {
                        cmd.name = "";
                    }
                    if (cmd.content == null) {
                        cmd.content = "";
                    }
                }
            }
        }
        if (settings.fileSendChunkSize <= 0) {
            settings.fileSendChunkSize = defaults.fileSendChunkSize;
        }
        if (settings.fileSendIntervalMs < 0) {
            settings.fileSendIntervalMs = defaults.fileSendIntervalMs;
        }
        return settings;
    }

    /** 全新默认设置：优先绑定当前设备实际存在的板载串口节点，预置命令名按当前应用语言本地化 */
    @NonNull
    private AppSettings createDefault() {
        AppSettings settings = new AppSettings();
        String[] detected = new SerialPortFinder().getAllDevicesPath();
        for (int i = 0; i < settings.ports.length && i < detected.length; i++) {
            settings.ports[i].devicePath = detected[i];
        }
        settings.commands.add(new QuickCommand("AT", "AT", false, true));
        settings.commands.add(new QuickCommand(
                appContext.getString(R.string.preset_reset), "FF 00 01", true, false));
        return settings;
    }

    public void save(@NonNull AppSettings settings) {
        prefs.edit().putString(KEY_SETTINGS_JSON, gson.toJson(settings)).apply();
    }
}
