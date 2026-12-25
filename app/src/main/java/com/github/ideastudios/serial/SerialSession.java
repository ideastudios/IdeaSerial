package com.github.ideastudios.serial;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.github.ideastudios.bean.ComBean;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * 串口会话层（单例）：持有全部端口的串口控制、收发日志与未读计数，
 * 生命周期独立于 Activity/Fragment——转屏重建 UI 时串口连接与日志不丢失。
 *
 * 数据流：SerialHelper 读线程 → {@link #log}（写入会话环形队列 → 通知当前 UI 监听者），
 * UI 侧只负责渲染，不再持有主数据。
 */
public final class SerialSession {

    public static final int PORT_COUNT = 4;
    /** 每端口日志上限（条），超出后从头部 O(1) 丢弃 */
    public static final int LOG_LIMIT = 5000;

    /** UI 层事件监听：数据帧回调与意外断连通知（均可能在后台线程触发） */
    public interface UiPortListener {
        void onSerialData(@NonNull ComBean bean);

        default void onPortDisconnected() {
        }
    }

    private static volatile SerialSession instance;

    @NonNull
    public static SerialSession get(@NonNull Context context) {
        if (instance == null) {
            synchronized (SerialSession.class) {
                if (instance == null) {
                    instance = new SerialSession(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private static final class PortState {
        final SerialControl control;
        /** 使用 ArrayDeque 替代 ArrayList，使满 5000 条后的头部淘汰从 O(N) 降为 O(1) */
        final ArrayDeque<ComBean> logs = new ArrayDeque<>(256);
        final Object lock = new Object();
        @Nullable UiPortListener uiListener;
        int unread;

        PortState(Context appContext) {
            control = new SerialControl(appContext);
        }
    }

    /** UI 层未读计数变化监听（后台线程触发） */
    public interface OnUnreadChangeListener {
        void onUnreadChanged(int portIndex, int unreadCount);
    }

    private final PortState[] ports = new PortState[PORT_COUNT];
    private volatile int selectedPort = 0;
    @Nullable
    private volatile OnUnreadChangeListener unreadListener;

    private SerialSession(Context appContext) {
        for (int i = 0; i < PORT_COUNT; i++) {
            final PortState st = new PortState(appContext);
            final int index = i;
            st.control.setListener(bean -> log(index, bean));
            st.control.setDisconnectListener(() -> notifyDisconnected(index));
            ports[i] = st;
        }
    }

    @NonNull
    public SerialControl getControl(int port) {
        return ports[port].control;
    }

    /** 写入一条日志（读线程 RX / 发送后 TX 均走此入口）：O(1) 裁剪入队、后台页累计未读并通知 UI 监听者 */
    public void log(int port, @NonNull ComBean bean) {
        PortState st = ports[port];
        UiPortListener l;
        int newUnread = -1;
        synchronized (st.lock) {
            while (st.logs.size() >= LOG_LIMIT) {
                st.logs.pollFirst();
            }
            st.logs.addLast(bean);
            l = st.uiListener;
        }
        if (port != selectedPort) {
            newUnread = bumpUnread(port);
        }
        if (l != null) {
            l.onSerialData(bean);
        }
        if (newUnread >= 0) {
            OnUnreadChangeListener ul = unreadListener;
            if (ul != null) {
                ul.onUnreadChanged(port, newUnread);
            }
        }
    }

    public void setSelectedPort(int port) {
        if (port >= 0 && port < PORT_COUNT) {
            this.selectedPort = port;
            markSeen(port);
        }
    }

    public void setUnreadListener(@Nullable OnUnreadChangeListener listener) {
        this.unreadListener = listener;
    }

    private void notifyDisconnected(int port) {
        PortState st = ports[port];
        UiPortListener l;
        synchronized (st.lock) {
            l = st.uiListener;
        }
        if (l != null) {
            l.onPortDisconnected();
        }
    }

    /**
     * 注册 UI 监听者并原子返回历史日志快照（UI 重建时恢复）。
     * 加锁覆盖"注册 + 拷贝"全过程：期间新到数据在 log() 中等待，
     * 释放后只会走监听者通道，保证不丢帧也不重复。
     */
    @NonNull
    public List<ComBean> attachUi(int port, @NonNull UiPortListener listener) {
        PortState st = ports[port];
        synchronized (st.lock) {
            st.uiListener = listener;
            return new ArrayList<>(st.logs);
        }
    }

    /** 获取指定端口当前历史日志的线程安全快照（用于 SAF 日志导出，跨转屏不丢失） */
    @NonNull
    public List<ComBean> getLogsSnapshot(int port) {
        PortState st = ports[port];
        synchronized (st.lock) {
            return new ArrayList<>(st.logs);
        }
    }

    public boolean hasLogs(int port) {
        PortState st = ports[port];
        synchronized (st.lock) {
            return !st.logs.isEmpty();
        }
    }

    /** 注销 UI 监听者；仅当当前监听者与传入实例一致时才清除（防旧页面销毁时误清新页面） */
    public void detachUi(int port, @NonNull UiPortListener listener) {
        PortState st = ports[port];
        synchronized (st.lock) {
            if (st.uiListener == listener) {
                st.uiListener = null;
            }
        }
    }

    public void clearLogs(int port) {
        PortState st = ports[port];
        synchronized (st.lock) {
            st.logs.clear();
        }
    }

    public synchronized int getUnread(int port) {
        return ports[port].unread;
    }

    public synchronized int bumpUnread(int port) {
        return ++ports[port].unread;
    }

    public synchronized void markSeen(int port) {
        ports[port].unread = 0;
    }
}
