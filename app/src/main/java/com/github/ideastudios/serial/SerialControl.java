package com.github.ideastudios.serial;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.github.ideastudios.bean.ComBean;

/**
 * 带监听的串口控制类：读线程数据与连接意外断开事件转发给当前绑定的监听者。
 * 实例由 {@link SerialSession} 持有，生命周期独立于 Activity/Fragment，
 * 转屏重建 UI 时串口连接与收发状态不受影响。
 *
 * @author benjaminwan, ideastudios
 */
public class SerialControl extends SerialHelper {

    /** 串口数据监听（读线程回调） */
    public interface OnDataListener {
        void onSerialData(ComBean bean);
    }

    /** 串口意外断开监听（读线程回调） */
    public interface OnDisconnectListener {
        void onDisconnected();
    }

    private volatile OnDataListener listener;
    private volatile OnDisconnectListener disconnectListener;

    public SerialControl(@NonNull Context context) {
        super(context);
    }

    public void setListener(@Nullable OnDataListener listener) {
        this.listener = listener;
    }

    public void setDisconnectListener(@Nullable OnDisconnectListener disconnectListener) {
        this.disconnectListener = disconnectListener;
    }

    @Override
    protected void onDataReceived(ComBean bean) {
        OnDataListener l = listener;
        if (l != null) {
            l.onSerialData(bean);
        }
    }

    @Override
    protected void onConnectionLost() {
        OnDisconnectListener dl = disconnectListener;
        if (dl != null) {
            dl.onDisconnected();
        }
    }
}
