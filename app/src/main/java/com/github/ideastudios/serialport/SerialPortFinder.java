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

import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.LineNumberReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 串口设备搜索：优先直接扫描 /dev（覆盖 ttyS/ttyUSB/ttyACM/ttyHS/ttyMT/ttyMSM 等），
 * 扫描失败时回退解析 /proc/tty/drivers。
 */
public class SerialPortFinder {

    private static final String TAG = "SerialPortFinder";

    /** 常见板载与扩展串口设备名模式（自动排除虚拟终端 tty0..63 与内核调试台 ttyFIQ0） */
    private static final Pattern DEVICE_PATTERN = Pattern.compile(
            "^(ttyS|ttyUSB|ttyACM|ttyHS|ttyMT|ttyMSM|ttyHSL|ttyGS|ttyWK|ttyCH|ttyXRUSB|ttyAMA|ttymxc|ttySAC|ttyO|rfcomm)\\d+.*");
    private static final int MAX_PROBE_INDEX = 16;

    /** 扫描 /dev 下所有串口设备，返回绝对路径列表 */
    public String[] getAllDevicesPath() {
        List<String> devices = new ArrayList<>();
        File dev = new File("/dev");
        File[] files = dev.listFiles();
        if (files != null) {
            for (File file : files) {
                if (DEVICE_PATTERN.matcher(file.getName()).matches()) {
                    Log.d(TAG, "Found serial device: " + file);
                    devices.add(file.getAbsolutePath());
                }
            }
            if (!devices.isEmpty()) {
                Collections.sort(devices);
                return devices.toArray(new String[0]);
            }
        }

        // 兜底（SELinux 限制遍历 /dev 目录时）：从 /proc/tty/drivers 提取驱动前缀并按序号探测真实节点
        return listFromProcDrivers();
    }

    private String[] listFromProcDrivers() {
        List<String> prefixes = new ArrayList<>();
        try (LineNumberReader r = new LineNumberReader(new FileReader("/proc/tty/drivers"))) {
            String l;
            while ((l = r.readLine()) != null) {
                String drivername = l.length() >= 0x15 ? l.substring(0, 0x15).trim() : l.trim();
                if ("fiq-debugger".equals(drivername)) {
                    continue;
                }
                String[] w = l.trim().split(" +");
                if ((w.length >= 5) && "serial".equals(w[w.length - 1])) {
                    String devPrefix = w[w.length - 4];
                    if (!devPrefix.startsWith("/")) {
                        devPrefix = "/dev/" + devPrefix;
                    }
                    prefixes.add(devPrefix);
                }
            }
        } catch (IOException e) {
            Log.w(TAG, "Failed to read /proc/tty/drivers", e);
        }

        List<String> devices = new ArrayList<>();
        for (String prefix : prefixes) {
            for (int i = 0; i < MAX_PROBE_INDEX; i++) {
                File candidate = new File(prefix + i);
                if (candidate.exists()) {
                    devices.add(candidate.getAbsolutePath());
                }
            }
        }
        Collections.sort(devices);
        return devices.toArray(new String[0]);
    }
}
