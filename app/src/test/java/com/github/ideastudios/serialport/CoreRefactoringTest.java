package com.github.ideastudios.serialport;

import com.github.ideastudios.bean.AppSettings;
import com.github.ideastudios.bean.ComBean;
import com.github.ideastudios.serial.SerialConfig;
import com.github.ideastudios.store.SettingsStore;
import com.github.ideastudios.util.LogFormatter;
import com.github.ideastudios.util.MyFunc;
import com.github.ideastudios.util.UpdateChecker;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 覆盖重构后核心逻辑的单元测试：路径防注入校验、配置快照隔离、脏存档清洗、日志格式化、版本比较与 Hex 边界。
 */
public class CoreRefactoringTest {

    @Test
    public void serialPathValidator_acceptsValidDevNodes() throws IOException {
        assertEquals("/dev/ttyS0", SerialPathValidator.validateDevicePath("/dev/ttyS0"));
        assertEquals("/dev/ttyUSB1", SerialPathValidator.validateDevicePath("  /dev/ttyUSB1  "));
        assertEquals("/dev/serial/by-path/usb-0:1.2:1.0-port0",
                SerialPathValidator.validateDevicePath("/dev/serial/by-path/usb-0:1.2:1.0-port0"));
    }

    @Test
    public void serialPathValidator_rejectsTraversalAndCommandInjection() {
        String[] malicious = new String[]{
                null,
                "",
                "/dev/",
                "/etc/passwd",
                "/dev/../data/local/tmp/x",
                "/dev/./ttyS0",
                "/dev/ttyS0;reboot",
                "/dev/ttyS0 && id",
                "/dev/ttyS0\nid",
                "/dev/ttyS0`id`",
                "/dev/ttyS0$(id)"
        };
        for (String input : malicious) {
            try {
                SerialPathValidator.validateDevicePath(input);
                fail("Expected IOException for path: " + input);
            } catch (IOException expected) {
                // expected
            }
        }
        assertEquals("'/dev/tty'\\''S0'", SerialPathValidator.shellSingleQuote("/dev/tty'S0"));
    }

    @Test
    public void serialConfig_copyIsolatesMutationsAndUsbMatchingWorks() {
        SerialConfig original = new SerialConfig();
        original.driverType = SerialConfig.DRIVER_USB;
        original.usbVid = 0x1A86;
        original.usbPid = 0x7523;
        original.usbDevicePath = "/dev/bus/usb/001/002";
        original.usbDeviceName = "CH340";
        original.flowControl = SerialConfig.FLOW_RTSCTS;

        SerialConfig snapshot = original.copy();
        assertNotSame(original, snapshot);

        // 模拟打开串口后用户在设置中修改原配置对象为板载串口
        original.driverType = SerialConfig.DRIVER_NATIVE;
        original.devicePath = "/dev/ttyS2";

        // 快照仍保持已打开的 USB 设备身份，确保拔出广播能准确识别
        assertEquals(SerialConfig.DRIVER_USB, snapshot.driverType);
        assertTrue(snapshot.matchesUsbDevice(0x1A86, 0x7523, "/dev/bus/usb/001/002"));
        assertFalse(snapshot.matchesUsbDevice(0x1A86, 0x7523, "/dev/bus/usb/001/009"));
        // USB 模式不展示未生效的流控后缀
        assertEquals("115200 8N1", snapshot.describe());
        assertEquals("CH340", snapshot.getShortDeviceName());
        assertEquals("ttyS2", original.getShortDeviceName());
    }

    @Test
    public void settingsStore_sanitizeRepairsCorruptedFields() {
        AppSettings dirty = new AppSettings();
        dirty.ports = new SerialConfig[]{new SerialConfig(), null, null, null};
        dirty.ports[0].driverType = 99;
        dirty.ports[0].devicePath = "";
        dirty.ports[0].baudRate = -1;
        dirty.ports[0].dataBits = 99;
        dirty.ports[0].stopBits = 3;
        dirty.ports[0].parity = -5;
        dirty.ports[0].flowControl = 9;
        dirty.ports[0].autoSendIntervalMs = 0;
        dirty.commands.add(null);
        dirty.fileSendChunkSize = -10;
        dirty.fileSendIntervalMs = -1;

        SettingsStore.sanitize(dirty);

        assertEquals(4, dirty.ports.length);
        assertEquals(SerialConfig.DRIVER_NATIVE, dirty.ports[0].driverType);
        assertEquals("/dev/ttyS0", dirty.ports[0].devicePath);
        assertEquals(115200, dirty.ports[0].baudRate);
        assertEquals(8, dirty.ports[0].dataBits);
        assertEquals(1, dirty.ports[0].stopBits);
        assertEquals(SerialConfig.PARITY_NONE, dirty.ports[0].parity);
        assertEquals(SerialConfig.FLOW_NONE, dirty.ports[0].flowControl);
        assertEquals(500, dirty.ports[0].autoSendIntervalMs);
        assertEquals("/dev/ttyS1", dirty.ports[1].devicePath);
        assertTrue(dirty.commands.isEmpty());
        assertEquals(256, dirty.fileSendChunkSize);
        assertEquals(20, dirty.fileSendIntervalMs);
    }

    @Test
    public void logFormatter_formatsTxtAndHexConsistently() {
        byte[] payload = "OK".getBytes(StandardCharsets.UTF_8);
        ComBean tx = ComBean.fromOwnedBytes("/dev/ttyS0", payload, ComBean.DIR_TX, 1_700_000_000_123L);
        ComBean rx = new ComBean("/dev/ttyS0", new byte[]{0x0A, (byte) 0xFF, 0x00}, 2,
                ComBean.DIR_RX, 1_700_000_000_456L);

        assertEquals("[TX] OK", LogFormatter.formatEntry(tx, false, false));
        assertEquals("[RX] 0A FF ", LogFormatter.formatEntry(rx, false, true));

        List<ComBean> list = Arrays.asList(tx, rx);
        String exported = LogFormatter.exportAll(list, false, false);
        assertTrue(exported.startsWith("[TX] OK\r\n[RX] "));
    }

    @Test
    public void myFunc_fastHexCodec_matchesExpectedOutput() {
        assertEquals("0A FF 00 ", MyFunc.ByteArrToHex(new byte[]{0x0A, (byte) 0xFF, 0x00}));
        assertEquals("", MyFunc.ByteArrToHex(new byte[0]));
        assertEquals("0F", MyFunc.Byte2Hex((byte) 0x0F));
        assertArrayEquals(new byte[]{0x01, 0x23}, MyFunc.HexToByteArr("1 23"));
        assertArrayEquals(new byte[0], MyFunc.HexToByteArr("   \t\n  "));
    }

    @Test
    public void updateChecker_compareVersions_handlesMultiDigitAndPreReleaseSuffix() {
        assertTrue(UpdateChecker.isNewer("v0.10.0", "0.9.9"));
        assertTrue(UpdateChecker.isNewer("v0.2.4-rc1", "0.2.3"));
        assertFalse(UpdateChecker.isNewer("v0.2.3", "0.2.3"));
        assertFalse(UpdateChecker.isNewer("v0.2.2", "0.2.3"));
    }
}
