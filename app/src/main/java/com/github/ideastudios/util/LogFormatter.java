package com.github.ideastudios.util;

import androidx.annotation.NonNull;

import com.github.ideastudios.bean.ComBean;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 串口日志文本格式化工具（独立于 UI Adapter，线程安全，可供界面渲染与后台导出复用）。
 */
public final class LogFormatter {

    public static final String PREFIX_TX = "[TX] ";
    public static final String PREFIX_RX = "[RX] ";
    private static final String TIME_PATTERN = "HH:mm:ss.SSS";

    private static final ThreadLocal<TimeHolder> TIME_HOLDER = new ThreadLocal<TimeHolder>() {
        @Override
        protected TimeHolder initialValue() {
            return new TimeHolder();
        }
    };

    private static final class TimeHolder {
        final SimpleDateFormat format = new SimpleDateFormat(TIME_PATTERN, Locale.getDefault());
        final Date date = new Date();

        String format(long timeMillis) {
            date.setTime(timeMillis);
            return format.format(date);
        }
    }

    private LogFormatter() {
    }

    /** 格式化毫秒级时间戳（线程安全，零多余对象分配） */
    @NonNull
    public static String formatTime(long timeMillis) {
        TimeHolder holder = TIME_HOLDER.get();
        return holder != null ? holder.format(timeMillis)
                : new SimpleDateFormat(TIME_PATTERN, Locale.getDefault())
                        .format(new Date(timeMillis));
    }

    /** 将字节载荷按 Hex 或 UTF-8 文本解码 */
    @NonNull
    public static String formatPayload(byte[] data, boolean hexMode) {
        if (data == null || data.length == 0) {
            return "";
        }
        return hexMode ? MyFunc.ByteArrToHex(data) : new String(data, StandardCharsets.UTF_8);
    }

    /** 单条日志转为纯文本（用于复制、分享、导出） */
    @NonNull
    public static String formatEntry(@NonNull ComBean entry, boolean showTimestamp, boolean hexMode) {
        StringBuilder sb = new StringBuilder();
        appendEntry(sb, entry, showTimestamp, hexMode);
        return sb.toString();
    }

    /** 批量导出日志列表为多行文本（CRLF 分隔） */
    @NonNull
    public static String exportAll(@NonNull Iterable<ComBean> entries,
                                   boolean showTimestamp, boolean hexMode) {
        StringBuilder sb = new StringBuilder();
        for (ComBean entry : entries) {
            appendEntry(sb, entry, showTimestamp, hexMode);
            sb.append("\r\n");
        }
        return sb.toString();
    }

    private static void appendEntry(@NonNull StringBuilder sb, @NonNull ComBean entry,
                                    boolean showTimestamp, boolean hexMode) {
        sb.append(entry.direction == ComBean.DIR_TX ? PREFIX_TX : PREFIX_RX);
        if (showTimestamp) {
            sb.append(formatTime(entry.timeMillis)).append(' ');
        }
        sb.append(formatPayload(entry.bRec, hexMode));
    }
}
