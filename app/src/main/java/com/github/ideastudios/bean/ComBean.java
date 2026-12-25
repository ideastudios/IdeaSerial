package com.github.ideastudios.bean;

import androidx.annotation.NonNull;

import com.github.ideastudios.util.LogFormatter;

/**
 * 串口数据帧（一条日志）
 *
 * @author benjaminwan, ideastudios
 */
public class ComBean {
    /** 接收方向 */
    public static final int DIR_RX = 0;
    /** 发送方向 */
    public static final int DIR_TX = 1;

    public int direction = DIR_RX;
    public byte[] bRec;
    public long timeMillis;
    public String sComPort;

    /** 从缓冲区切片拷贝构造（适用于复用读缓冲区的场景） */
    public ComBean(String sPort, byte[] buffer, int size, int direction, long timeMillis) {
        this.sComPort = sPort != null ? sPort : "";
        int safeSize = buffer == null ? 0 : Math.max(0, Math.min(size, buffer.length));
        this.bRec = new byte[safeSize];
        if (safeSize > 0) {
            System.arraycopy(buffer, 0, this.bRec, 0, safeSize);
        }
        this.direction = direction;
        this.timeMillis = timeMillis;
    }

    private ComBean(String sPort, byte[] ownedBytes, int direction, long timeMillis, boolean takeOwnership) {
        this.sComPort = sPort != null ? sPort : "";
        this.bRec = ownedBytes != null ? ownedBytes : new byte[0];
        this.direction = direction;
        this.timeMillis = timeMillis;
    }

    /** 直接接管调用方已独立分配的字节数组，避免二次拷贝 */
    @NonNull
    public static ComBean fromOwnedBytes(String sPort, byte[] ownedBytes, int direction, long timeMillis) {
        return new ComBean(sPort, ownedBytes, direction, timeMillis, true);
    }

    /** 毫秒级时间戳文本 */
    @NonNull
    public String getFormattedTime() {
        return LogFormatter.formatTime(timeMillis);
    }
}
