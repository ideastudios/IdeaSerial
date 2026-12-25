package com.github.ideastudios.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.github.ideastudios.R;
import com.github.ideastudios.bean.AppSettings;
import com.github.ideastudios.bean.ComBean;
import com.github.ideastudios.bean.QuickCommand;
import com.github.ideastudios.databinding.FragmentPortBinding;
import com.github.ideastudios.serial.SerialConfig;
import com.github.ideastudios.serial.SerialControl;
import com.github.ideastudios.serial.SerialSession;
import com.github.ideastudios.serialport.SerialPortException;
import com.github.ideastudios.serialport.UsbSerialConnection;
import com.github.ideastudios.util.MyFunc;
import com.google.android.material.chip.Chip;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 单个串口页：状态行 + 快捷命令 + TX/RX 着色日志 + 发送区 + 自动发送
 */
public class PortFragment extends Fragment {

    private static final String ARG_INDEX = "port_index";
    private static final String STATE_SEND_TEXT = "send_text";
    private static final String STATE_FOCUS_MODE = "focus_mode";
    private static final int MAX_ENTRIES = SerialSession.LOG_LIMIT;
    private static final int PENDING_DRAIN_THRESHOLD = 200;
    private static final long FLUSH_INTERVAL_MS = 120;

    private int portIndex;
    private FragmentPortBinding binding;
    private PortHost host;
    private LogAdapter adapter;
    private AppSettings settings;
    private SerialControl helper;
    /** 会话层单例：日志/未读跨转屏保留 */
    private SerialSession session;
    private final List<ComBean> pending = new ArrayList<>();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private Runnable flushRunnable;
    private boolean autoScroll = true;
    private boolean focusMode;
    private boolean syncingHex;
    private boolean syncingAuto;
    private long lastRenderedRx = -1;
    private long lastRenderedTx = -1;

    /** UI 数据与断连监听者（同一实例，attach/detach 需做身份比对） */
    private final SerialSession.UiPortListener uiListener = new SerialSession.UiPortListener() {
        @Override
        public void onSerialData(@NonNull ComBean bean) {
            handleIncomingBean(bean);
        }

        @Override
        public void onPortDisconnected() {
            uiHandler.post(() -> {
                if (binding != null) {
                    refreshPortState();
                }
            });
        }
    };

    @NonNull
    public static PortFragment newInstance(int index) {
        PortFragment fragment = new PortFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_INDEX, index);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onAttach(@NonNull Context context) {
        super.onAttach(context);
        if (!(context instanceof PortHost)) {
            throw new IllegalStateException("Host activity must implement PortHost");
        }
        host = (PortHost) context;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        portIndex = requireArguments().getInt(ARG_INDEX);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentPortBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        settings = host.getSettings();
        session = SerialSession.get(requireContext().getApplicationContext());
        helper = host.getSerialControl(portIndex);

        // 日志列表
        adapter = new LogAdapter(this::showEntryMenu);
        adapter.setDisplayMode(settings.hexMode ? LogAdapter.MODE_HEX : LogAdapter.MODE_TXT);
        adapter.setShowTimestamp(settings.showTimestamp);
        LinearLayoutManager layoutManager = new LinearLayoutManager(requireContext());
        binding.recyclerLog.setLayoutManager(layoutManager);
        binding.recyclerLog.setAdapter(adapter);
        binding.recyclerLog.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                LinearLayoutManager lm = (LinearLayoutManager) recyclerView.getLayoutManager();
                if (lm != null) {
                    int last = lm.findLastCompletelyVisibleItemPosition();
                    autoScroll = last == RecyclerView.NO_POSITION
                            || last >= adapter.getItemCount() - 1;
                }
            }
        });

        // 挂接会话层：原子注册监听 + 恢复历史日志（转屏重建不丢数据）
        List<ComBean> history = session.attachUi(portIndex, uiListener);
        adapter.append(history);
        if (!history.isEmpty() && autoScroll) {
            binding.recyclerLog.scrollToPosition(history.size() - 1);
        }

        // 状态行
        binding.buttonOpen.setOnClickListener(v -> togglePort());
        binding.buttonConfig.setOnClickListener(v ->
                PortConfigDialogHelper.show(requireContext(), host, portIndex,
                        helper.isOpen(), this::updatePortInfo));
        updatePortInfo();
        updateOpenState(helper.isOpen());
        updateCountersIfNeeded(true);

        // Hex 模式（全局显示选项）
        binding.switchHex.setChecked(settings.hexMode);
        binding.switchHex.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (syncingHex) {
                return;
            }
            settings.hexMode = isChecked;
            adapter.setDisplayMode(isChecked ? LogAdapter.MODE_HEX : LogAdapter.MODE_TXT);
            if (helper.isOpen() && binding.switchAuto.isChecked()) {
                updateLoopData();
            }
            host.saveSettings();
            host.notifyGlobalSettingsChanged();
        });

        // 发送 / 清屏 / 专注模式
        binding.buttonSend.setOnClickListener(v -> sendCurrent());
        binding.buttonClearLog.setOnClickListener(v -> clearLog());
        binding.buttonFocus.setOnClickListener(v -> setFocusMode(!focusMode));

        // 自动发送
        binding.editTextInterval.setText(
                String.valueOf(settings.ports[portIndex].autoSendIntervalMs));
        binding.switchAuto.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (syncingAuto) {
                return;
            }
            if (isChecked) {
                if (!helper.isOpen()) {
                    setAutoSwitchCheckedSilently(false);
                    toast(getString(R.string.port_not_open));
                    return;
                }
                String sendText = binding.editTextSend.getText() != null
                        ? binding.editTextSend.getText().toString() : "";
                if (binding.switchHex.isChecked() && !MyFunc.isValidHex(sendText)) {
                    setAutoSwitchCheckedSilently(false);
                    toast(getString(R.string.invalid_hex));
                    return;
                }
                updateLoopData();
                helper.setiDelay(parseInterval());
                helper.startSend();
            } else {
                helper.stopSend();
            }
        });
        binding.editTextSend.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (binding != null && binding.switchAuto.isChecked()) {
                    updateLoopData();
                }
            }
        });
        binding.editTextInterval.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (binding == null) {
                    return;
                }
                int delay = parseInterval();
                settings.ports[portIndex].autoSendIntervalMs = delay;
                if (binding.switchAuto.isChecked()) {
                    helper.setiDelay(delay);
                }
            }
        });

        buildChips();

        // 恢复转屏前的瞬态：发送框内容、专注模式
        if (savedInstanceState != null) {
            binding.editTextSend.setText(savedInstanceState.getString(STATE_SEND_TEXT, ""));
            setFocusMode(savedInstanceState.getBoolean(STATE_FOCUS_MODE, false));
        }
        refreshPortState();
    }

    @Override
    public void onResume() {
        super.onResume();
        markSeen();
        syncGlobalSettings();
        refreshPortState();
        startFlush();
    }

    /** 同步多 Tab 共享的全局配置（Hex 模式、时间戳显示、快捷命令库） */
    public void syncGlobalSettings() {
        if (binding == null || settings == null) {
            return;
        }
        if (binding.switchHex.isChecked() != settings.hexMode) {
            syncingHex = true;
            try {
                binding.switchHex.setChecked(settings.hexMode);
            } finally {
                syncingHex = false;
            }
            if (helper != null && helper.isOpen() && binding.switchAuto.isChecked()) {
                updateLoopData();
            }
        }
        adapter.setDisplayMode(settings.hexMode ? LogAdapter.MODE_HEX : LogAdapter.MODE_TXT);
        adapter.setShowTimestamp(settings.showTimestamp);
        buildChips();
    }

    @Override
    public void onPause() {
        stopFlush();
        super.onPause();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (binding != null && binding.editTextSend.getText() != null) {
            outState.putString(STATE_SEND_TEXT, binding.editTextSend.getText().toString());
        }
        outState.putBoolean(STATE_FOCUS_MODE, focusMode);
    }

    @Override
    public void onDestroyView() {
        stopFlush();
        // 身份比对式注销：转屏时旧页面销毁晚于新页面挂接，不能误清新页面的监听
        if (session != null) {
            session.detachUi(portIndex, uiListener);
        }
        binding = null;
        super.onDestroyView();
    }

    @Override
    public void onDetach() {
        host = null;
        super.onDetach();
    }

    //----------------------------------------------------
    // 数据接收（读线程回调：bean 已由会话层写入日志）
    //----------------------------------------------------
    private void handleIncomingBean(@NonNull ComBean bean) {
        List<ComBean> drain = null;
        synchronized (pending) {
            pending.add(bean);
            // 后台页（非当前 Tab）flush 暂停时防止无限积压，达到阈值直接排水入列表
            if (pending.size() >= PENDING_DRAIN_THRESHOLD) {
                drain = new ArrayList<>(pending);
                pending.clear();
            }
        }
        if (drain != null) {
            final List<ComBean> batch = drain;
            uiHandler.post(() -> {
                if (binding != null) {
                    adapter.append(batch);
                    adapter.trimTo(MAX_ENTRIES);
                    updateCountersIfNeeded(false);
                }
            });
        }
    }

    //----------------------------------------------------
    // 批量刷新（合并高频数据到列表，并实时刷新自动发送 TX 计数）
    //----------------------------------------------------
    private void startFlush() {
        stopFlush();
        flushRunnable = new Runnable() {
            @Override
            public void run() {
                if (binding == null) {
                    return;
                }
                List<ComBean> batch = null;
                synchronized (pending) {
                    if (!pending.isEmpty()) {
                        batch = new ArrayList<>(pending);
                        pending.clear();
                    }
                }
                if (batch != null) {
                    adapter.append(batch);
                    adapter.trimTo(MAX_ENTRIES);
                    if (autoScroll) {
                        binding.recyclerLog.scrollToPosition(
                                Math.max(adapter.getItemCount() - 1, 0));
                    }
                }
                // 自动发送在后台写串口时可能无日志入队，需独立检查字节计数变化
                updateCountersIfNeeded(false);
                uiHandler.postDelayed(this, FLUSH_INTERVAL_MS);
            }
        };
        uiHandler.post(flushRunnable);
    }

    private void stopFlush() {
        if (flushRunnable != null) {
            uiHandler.removeCallbacks(flushRunnable);
            flushRunnable = null;
        }
    }

    //----------------------------------------------------
    // 打开/关闭串口（含 USB 权限引导）
    //----------------------------------------------------
    private void togglePort() {
        if (host == null) {
            return;
        }
        if (helper.isOpen()) {
            helper.close();
            refreshPortState();
            return;
        }
        SerialConfig config = settings.ports[portIndex];
        helper.setConfig(config);
        if (config.driverType == SerialConfig.DRIVER_USB) {
            UsbSerialConnection.UsbPortInfo info =
                    UsbSerialConnection.findMatchingPort(host.listUsbPortInfos(), config);
            if (info == null) {
                toast(getString(R.string.usb_no_match));
                return;
            }
            if (!info.hasPermission) {
                host.requestUsbPermission(info.device, granted -> {
                    if (!isAdded() || host == null) {
                        return;
                    }
                    if (granted) {
                        doOpen();
                    } else {
                        toast(getString(R.string.usb_permission_denied));
                    }
                });
                return;
            }
        }
        doOpen();
    }

    private void doOpen() {
        if (host == null) {
            return;
        }
        try {
            helper.open();
            updateOpenState(true);
            updateCountersIfNeeded(true);
            toast(getString(R.string.open_ok));
        } catch (SecurityException e) {
            host.showPortError(
                    getString(R.string.open_fail),
                    getString(R.string.err_no_rw_permission));
        } catch (SerialPortException e) {
            host.showPortError(
                    getString(R.string.open_fail),
                    localizeSerialError(e));
        } catch (IOException e) {
            host.showPortError(
                    getString(R.string.open_fail),
                    e.getMessage() != null ? e.getMessage() : getString(R.string.err_unknown));
        }
    }

    @NonNull
    private String localizeSerialError(@NonNull SerialPortException e) {
        String detail = e.getDetail() != null ? e.getDetail() : "";
        switch (e.getReason()) {
            case PATH_EMPTY:
                return getString(R.string.err_path_empty);
            case PATH_INVALID:
                return getString(R.string.err_path_invalid, detail);
            case PATH_ILLEGAL_CHAR:
                return getString(R.string.err_path_illegal_char, detail);
            case PATH_TRAVERSAL:
                return getString(R.string.err_path_traversal, detail);
            case NATIVE_OPEN_FAILED:
                return getString(R.string.err_native_open_failed, detail);
            case PORT_NOT_OPEN:
                return getString(R.string.port_not_open);
            case STREAM_ENDED:
                return getString(R.string.err_stream_ended);
            default:
                return e.getMessage() != null ? e.getMessage() : getString(R.string.err_unknown);
        }
    }

    private void updateOpenState(boolean open) {
        binding.buttonOpen.setText(open ? R.string.close_port : R.string.open_port);
        int color = MaterialColors.getColor(binding.buttonOpen,
                open ? com.google.android.material.R.attr.colorError
                        : com.google.android.material.R.attr.colorPrimary);
        binding.buttonOpen.setTextColor(color);
    }

    private void updatePortInfo() {
        if (binding == null || settings == null) {
            return;
        }
        SerialConfig c = settings.ports[portIndex];
        binding.textPortInfo.setText(
                String.format(Locale.US, "%s · %s", c.getDisplayDeviceName(), c.describe()));
    }

    private void updateCountersIfNeeded(boolean force) {
        if (binding == null || helper == null) {
            return;
        }
        long rx = helper.getRxCount();
        long tx = helper.getTxCount();
        if (force || rx != lastRenderedRx || tx != lastRenderedTx) {
            lastRenderedRx = rx;
            lastRenderedTx = tx;
            binding.textCounter.setText(String.format(Locale.US, "RX %d / TX %d", rx, tx));
        }
    }

    //----------------------------------------------------
    // 发送
    //----------------------------------------------------
    private void sendCurrent() {
        CharSequence raw = binding.editTextSend.getText();
        String text = raw != null ? raw.toString() : "";
        if (text.isEmpty()) {
            return;
        }
        if (!helper.isOpen()) {
            toast(getString(R.string.port_not_open));
            return;
        }
        if (binding.switchHex.isChecked() && !MyFunc.isValidHex(text)) {
            toast(getString(R.string.invalid_hex));
            return;
        }
        byte[] data = binding.switchHex.isChecked()
                ? MyFunc.HexToByteArr(text) : text.getBytes(StandardCharsets.UTF_8);
        if (data.length == 0) {
            return;
        }
        if (helper.send(data)) {
            logTx(data);
        }
    }

    private void sendCommand(@NonNull QuickCommand cmd) {
        if (!helper.isOpen()) {
            toast(getString(R.string.port_not_open));
            return;
        }
        if (cmd.isHex && !MyFunc.isValidHex(cmd.content)) {
            toast(getString(R.string.invalid_hex));
            return;
        }
        byte[] data = cmd.isHex
                ? MyFunc.HexToByteArr(cmd.content)
                : cmd.content.getBytes(StandardCharsets.UTF_8);
        if (cmd.appendNewline) {
            byte[] withNewline = new byte[data.length + 2];
            System.arraycopy(data, 0, withNewline, 0, data.length);
            withNewline[data.length] = 0x0D;
            withNewline[data.length + 1] = 0x0A;
            data = withNewline;
        }
        if (data.length == 0) {
            return;
        }
        if (helper.send(data)) {
            logTx(data);
        }
    }

    /** 发送完成后补一条 TX 日志（走会话层：转屏后由新页面渲染） */
    public void logTx(@NonNull byte[] ownedData) {
        session.log(portIndex, ComBean.fromOwnedBytes(
                helper.getConfig().devicePath, ownedData,
                ComBean.DIR_TX, System.currentTimeMillis()));
    }

    private void updateLoopData() {
        CharSequence raw = binding.editTextSend.getText();
        String text = raw != null ? raw.toString() : "";
        if (binding.switchHex.isChecked()) {
            helper.setHexLoopData(text);
        } else {
            helper.setTxtLoopData(text);
        }
    }

    private int parseInterval() {
        CharSequence raw = binding.editTextInterval.getText();
        if (raw == null) {
            return 500;
        }
        try {
            int value = Integer.parseInt(raw.toString());
            return value > 0 ? value : 500;
        } catch (NumberFormatException e) {
            return 500;
        }
    }

    private void setAutoSwitchCheckedSilently(boolean checked) {
        if (binding == null || binding.switchAuto.isChecked() == checked) {
            return;
        }
        syncingAuto = true;
        try {
            binding.switchAuto.setChecked(checked);
        } finally {
            syncingAuto = false;
        }
    }

    //----------------------------------------------------
    // 快捷命令条
    //----------------------------------------------------
    private void buildChips() {
        if (binding == null || host == null) {
            return;
        }
        binding.chipGroupCommands.removeAllViews();
        Context ctx = requireContext();
        for (final QuickCommand cmd : settings.commands) {
            Chip chip = new Chip(ctx);
            chip.setText(cmd.name);
            chip.setCloseIconVisible(false);
            chip.setOnClickListener(v -> sendCommand(cmd));
            chip.setOnLongClickListener(v -> {
                if (host != null) {
                    QuickCommandDialogHelper.show(ctx, host, cmd, this::buildChips);
                }
                return true;
            });
            binding.chipGroupCommands.addView(chip);
        }
        Chip addChip = new Chip(ctx);
        addChip.setText(R.string.chip_add);
        addChip.setCloseIconVisible(false);
        addChip.setOnClickListener(v -> {
            if (host != null) {
                QuickCommandDialogHelper.show(ctx, host, null, this::buildChips);
            }
        });
        binding.chipGroupCommands.addView(addChip);
    }

    //----------------------------------------------------
    // 日志条目菜单（复制/分享）
    //----------------------------------------------------
    private void showEntryMenu(@NonNull ComBean entry) {
        String text = adapter.entryToText(entry);
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.log_entry))
                .setItems(new CharSequence[]{getString(R.string.copy), getString(R.string.share)},
                        (dialog, which) -> {
                            if (which == 0) {
                                ClipboardManager cm = (ClipboardManager)
                                        requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
                                if (cm != null) {
                                    cm.setPrimaryClip(ClipData.newPlainText("serial", text));
                                    toast(getString(R.string.copied));
                                }
                            } else {
                                Intent send = new Intent(Intent.ACTION_SEND);
                                send.setType("text/plain");
                                send.putExtra(Intent.EXTRA_TEXT, text);
                                startActivity(Intent.createChooser(send, getString(R.string.share_log)));
                            }
                        })
                .show();
    }

    //----------------------------------------------------
    // 供 Activity 调用的接口
    //----------------------------------------------------
    public boolean isPortOpen() {
        return helper != null && helper.isOpen();
    }

    /** 页面重新可见 / Tab 切回时清零未读计数 */
    public void markSeen() {
        if (session != null) {
            session.markSeen(portIndex);
        }
        if (host != null) {
            host.onUnreadChanged(portIndex, 0);
        }
    }

    /** 外部事件（如 USB 拔出、意外断连、转屏重建）后，无副作用地同步按钮与自动发送开关状态 */
    public void refreshPortState() {
        if (binding == null) {
            return;
        }
        boolean open = helper != null && helper.isOpen();
        updateOpenState(open);
        boolean autoActive = open && helper.isAutoSending();
        setAutoSwitchCheckedSilently(autoActive);
        updateCountersIfNeeded(false);
    }

    @NonNull
    public String exportLogText() {
        return adapter != null ? adapter.exportAllText() : "";
    }

    public void clearLog() {
        synchronized (pending) {
            pending.clear();
        }
        session.clearLogs(portIndex);
        adapter.clear();
    }

    /** 专注模式：隐藏状态/命令/发送区，日志占满整屏；仅切换可见性，收发不受影响 */
    private void setFocusMode(boolean enabled) {
        focusMode = enabled;
        int gone = enabled ? View.GONE : View.VISIBLE;
        binding.rowStatus.setVisibility(gone);
        binding.scrollCommands.setVisibility(gone);
        binding.rowSend.setVisibility(gone);
        binding.rowAutoSend.setVisibility(gone);
        if (binding.sidePanel != null) {
            binding.sidePanel.setVisibility(gone);
        }
        binding.buttonFocus.setText(enabled ? R.string.focus_mode_exit : R.string.focus_mode);
        binding.buttonFocus.setIconResource(
                enabled ? R.drawable.ic_fullscreen_exit : R.drawable.ic_fullscreen);
    }

    private void toast(@NonNull String msg) {
        if (isAdded()) {
            Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show();
        }
    }

    /** 简化版 TextWatcher */
    private abstract static class SimpleTextWatcher implements TextWatcher {
        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void afterTextChanged(Editable s) {
        }
    }
}
