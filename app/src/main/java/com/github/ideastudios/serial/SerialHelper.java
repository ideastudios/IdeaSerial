package com.github.ideastudios.serial;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;

import com.github.ideastudios.bean.ComBean;
import com.github.ideastudios.serialport.NativeSerialConnection;
import com.github.ideastudios.serialport.UsbSerialConnection;
import com.github.ideastudios.util.MyFunc;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 串口辅助工具类：面向 {@link SerialConnection} 抽象，兼容板载串口与 USB OTG 串口。
 * 读线程按驱动特性读取（native 阻塞流 / USB 超时轮询），无固定休眠，高波特率不丢帧。
 *
 * @author benjaminwan, ideastudios
 */
public abstract class SerialHelper {

    private static final String TAG = "SerialHelper";
    private static final int READ_BUFFER_SIZE = 4096;

    private final Context appContext;
    /** 当前生效的配置快照：打开串口时深拷贝锁定，避免运行期 UI 改下次配置污染活动连接 */
    private volatile SerialConfig config = new SerialConfig();
    private volatile SerialConnection connection;
    private volatile ReadThread mReadThread;
    private volatile SendThread mSendThread;
    private volatile boolean _isOpen = false;
    private volatile byte[] _bLoopData = new byte[]{0x30};
    private volatile int iDelay = 500;
    private final AtomicLong rxCount = new AtomicLong();
    private final AtomicLong txCount = new AtomicLong();
    /** 写锁：自动发送线程、手动发送、文件发送可能并发写同一端口 */
    private final Object writeLock = new Object();

    public SerialHelper(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
    }

    public SerialHelper(@NonNull Context context, @NonNull SerialConfig config) {
        this(context);
        this.config = config.copy();
    }

    public synchronized void open() throws SecurityException, IOException {
        if (_isOpen) {
            return;
        }
        SerialConfig snapshot = config.copy();
        this.config = snapshot;
        SerialConnection conn = createConnection(snapshot);
        try {
            conn.open();
        } catch (IOException | RuntimeException e) {
            // 打开失败时清理半初始化的连接（如 USB 的 UsbDeviceConnection），避免泄漏
            conn.close();
            throw e;
        }
        connection = conn;
        _isOpen = true;
        mReadThread = new ReadThread(conn, snapshot);
        mReadThread.start();
        mSendThread = new SendThread();
        mSendThread.setSuspendFlag();
        mSendThread.start();
    }

    private SerialConnection createConnection(@NonNull SerialConfig cfg) throws IOException {
        if (cfg.driverType == SerialConfig.DRIVER_USB) {
            return new UsbSerialConnection(appContext, cfg);
        }
        return new NativeSerialConnection(cfg);
    }

    public synchronized void close() {
        _isOpen = false;
        ReadThread rt = mReadThread;
        mReadThread = null;
        if (rt != null) {
            rt.interrupt();
        }
        SendThread st = mSendThread;
        mSendThread = null;
        if (st != null) {
            st.setSuspendFlag();
            st.interrupt();
        }
        SerialConnection conn = connection;
        connection = null;
        if (conn != null) {
            conn.close();
        }
    }

    public boolean send(byte[] bOutArray) {
        if (!_isOpen || bOutArray == null || bOutArray.length == 0) {
            return false;
        }
        synchronized (writeLock) {
            SerialConnection conn = connection;
            if (!_isOpen || conn == null) {
                return false;
            }
            try {
                conn.write(bOutArray);
                txCount.addAndGet(bOutArray.length);
                return true;
            } catch (IOException e) {
                Log.w(TAG, "Serial write failed on " + config.devicePath, e);
                return false;
            }
        }
    }

    public void sendHex(String sHex) {
        send(MyFunc.HexToByteArr(sHex));
    }

    public void sendTxt(String sTxt) {
        if (sTxt != null) {
            send(sTxt.getBytes(StandardCharsets.UTF_8));
        }
    }

    private class ReadThread extends Thread {
        private final SerialConnection targetConn;
        private final SerialConfig activeConfig;

        ReadThread(@NonNull SerialConnection targetConn, @NonNull SerialConfig activeConfig) {
            super("serial-read-" + activeConfig.getShortDeviceName());
            this.targetConn = targetConn;
            this.activeConfig = activeConfig;
        }

        @Override
        public void run() {
            byte[] buffer = new byte[READ_BUFFER_SIZE];
            while (!isInterrupted() && _isOpen && connection == targetConn) {
                try {
                    // native 阻塞读：无数据时挂起，天然背压；
                    // USB 超时轮询：无数据返回 0，100ms 一次，不忙等也不丢帧
                    int size = targetConn.read(buffer);
                    if (size > 0) {
                        rxCount.addAndGet(size);
                        onDataReceived(new ComBean(activeConfig.devicePath, buffer, size,
                                ComBean.DIR_RX, System.currentTimeMillis()));
                    }
                } catch (Throwable e) {
                    boolean unexpected = _isOpen && connection == targetConn;
                    if (unexpected) {
                        Log.w(TAG, "Serial connection lost on " + activeConfig.devicePath, e);
                        handleUnexpectedDisconnect(targetConn);
                    }
                    return;
                }
            }
        }
    }

    private void handleUnexpectedDisconnect(@NonNull SerialConnection failedConn) {
        boolean shouldNotify = false;
        synchronized (this) {
            if (_isOpen && connection == failedConn) {
                close();
                shouldNotify = true;
            }
        }
        if (shouldNotify) {
            onConnectionLost();
        }
    }

    private class SendThread extends Thread {
        private volatile boolean suspendFlag = true;

        SendThread() {
            super("serial-auto-send");
        }

        @Override
        public void run() {
            while (!isInterrupted() && _isOpen) {
                synchronized (this) {
                    while (suspendFlag && !isInterrupted() && _isOpen) {
                        try {
                            wait();
                        } catch (InterruptedException e) {
                            return;
                        }
                    }
                }
                if (isInterrupted() || !_isOpen) {
                    return;
                }
                byte[] payload = getbLoopData();
                if (payload != null && payload.length > 0) {
                    send(payload);
                }
                int delay = iDelay;
                if (delay > 0) {
                    try {
                        Thread.sleep(delay);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }

        public void setSuspendFlag() {
            this.suspendFlag = true;
        }

        public synchronized void setResume() {
            this.suspendFlag = false;
            notify();
        }

        public boolean isLoopActive() {
            return !suspendFlag;
        }
    }

    public boolean isOpen() {
        return _isOpen;
    }

    @NonNull
    public SerialConfig getConfig() {
        return config;
    }

    /** 关闭状态下才能更换配置（内部保存深拷贝快照） */
    public synchronized boolean setConfig(@NonNull SerialConfig config) {
        if (_isOpen) {
            return false;
        }
        this.config = config.copy();
        return true;
    }

    public long getRxCount() {
        return rxCount.get();
    }

    public long getTxCount() {
        return txCount.get();
    }

    public byte[] getbLoopData() {
        return _bLoopData;
    }

    public void setbLoopData(byte[] bLoopData) {
        this._bLoopData = bLoopData != null ? bLoopData : new byte[0];
    }

    public void setTxtLoopData(String sTxt) {
        this._bLoopData = sTxt != null ? sTxt.getBytes(StandardCharsets.UTF_8) : new byte[0];
    }

    public void setHexLoopData(String sHex) {
        this._bLoopData = MyFunc.HexToByteArr(sHex);
    }

    public int getiDelay() {
        return iDelay;
    }

    public void setiDelay(int iDelay) {
        this.iDelay = Math.max(1, iDelay);
    }

    public void startSend() {
        SendThread st = mSendThread;
        if (st != null) {
            st.setResume();
        }
    }

    public void stopSend() {
        SendThread st = mSendThread;
        if (st != null) {
            st.setSuspendFlag();
        }
    }

    /** 自动发送循环是否处于运行状态（UI 重建后恢复开关状态用） */
    public boolean isAutoSending() {
        SendThread t = mSendThread;
        return _isOpen && t != null && t.isLoopActive();
    }

    /** 底层读流意外断开（如设备松动、EOF、驱动异常关闭）时回调 */
    protected void onConnectionLost() {
    }

    protected abstract void onDataReceived(ComBean comRecData);
}
