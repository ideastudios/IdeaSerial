package com.github.ideastudios;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.ActionMenuView;
import androidx.appcompat.widget.ListPopupWindow;
import androidx.appcompat.widget.TooltipCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.fragment.app.Fragment;

import com.github.ideastudios.bean.AppSettings;
import com.github.ideastudios.bean.ComBean;
import com.github.ideastudios.databinding.ActivityMainBinding;
import com.github.ideastudios.serial.FileSendTask;
import com.github.ideastudios.serial.SerialConfig;
import com.github.ideastudios.serial.SerialControl;
import com.github.ideastudios.serial.SerialSession;
import com.github.ideastudios.serialport.SerialPortFinder;
import com.github.ideastudios.serialport.UsbSerialConnection;
import com.github.ideastudios.store.SettingsStore;
import com.github.ideastudios.ui.FileSendConfigDialogFragment;
import com.github.ideastudios.ui.FileSendDialogFragment;
import com.github.ideastudios.ui.PortFragment;
import com.github.ideastudios.ui.PortHost;
import com.github.ideastudios.ui.PortPagerAdapter;
import com.github.ideastudios.util.LogFormatter;
import com.github.ideastudios.util.UpdateChecker;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 串口调试助手主界面：TabLayout + ViewPager2，4 个串口页后台持续收发。
 * 串口支持板载（root）与 USB OTG（免 root）两种模式。
 *
 * @author benjaminwan, ideastudios
 */
public class ComAssistantActivity extends AppCompatActivity implements PortHost {

    private static final String TAG = "ComAssistantActivity";
    private static final String ACTION_USB_PERMISSION = "com.github.ideastudios.USB_PERMISSION";
    private static final String STATE_FULLSCREEN = "fullscreen";
    private static final String STATE_SAVING_PORT = "saving_port_index";
    /** 单次发送文件大小上限（16 MB），防止误选超大文件导致堆内存溢出 */
    private static final int MAX_FILE_SEND_MB = 16;
    private static final int MAX_FILE_SEND_BYTES = MAX_FILE_SEND_MB * 1024 * 1024;

    private ActivityMainBinding binding;
    private AppSettings settings;
    private SettingsStore store;
    private SerialPortFinder finder;
    /** 会话层单例：串口连接/日志/未读计数跨转屏保留，UI 只负责渲染 */
    private SerialSession session;
    private final TextView[] tabBadges = new TextView[PortPagerAdapter.PORT_COUNT];
    private final TextView[] tabDevices = new TextView[PortPagerAdapter.PORT_COUNT];
    private final boolean[] badgePostPending = new boolean[PortPagerAdapter.PORT_COUNT];

    private ActivityResultLauncher<String> filePicker;
    private ActivityResultLauncher<String> logSaver;
    /** 正在导出日志的端口下标（经 savedInstanceState 保留，解决 SAF 选择器期间转屏写空文件问题） */
    private int pendingSavePortIndex = -1;
    /** 应用级全屏开关：隐藏系统状态栏/导航栏（边缘滑动临时唤出），由菜单切换 */
    private boolean fullscreenMode;
    private MenuItem fullscreenMenuItem;
    /** 复用的轻量级右上角弹出菜单：避免每次点击重建 PopupWindow、重解析 5 行布局及多层展开动画掉帧 */
    @Nullable
    private ListPopupWindow fastOverflowPopup;
    @Nullable
    private ArrayAdapter<String> fastOverflowAdapter;
    private final int[] overflowActionIds = {
            R.id.action_fullscreen,
            R.id.action_send_file,
            R.id.action_save_log,
            R.id.action_clear_log,
            R.id.action_check_update
    };
    private long lastBackPressTime;
    /** 更新检查进行中标记：防止重复点击发起多个请求 */
    private boolean updateChecking;
    @Nullable
    private PortHost.UsbPermissionCallback pendingUsbCallback;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new SettingsStore(this);
        settings = store.load();
        finder = new SerialPortFinder();
        session = SerialSession.get(getApplicationContext());

        if (savedInstanceState != null) {
            fullscreenMode = savedInstanceState.getBoolean(STATE_FULLSCREEN, false);
            pendingSavePortIndex = savedInstanceState.getInt(STATE_SAVING_PORT, -1);
        }

        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        setSupportActionBar(binding.toolbar);
        suppressToolbarOverflowTooltip();

        setupEdgeToEdgeInsets();
        setupActivityResultLaunchers();
        setupTabsAndPager();
        registerUsbReceivers();
        setupDoubleBackExit();
    }

    private void setupEdgeToEdgeInsets() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        final int barTypes = WindowInsetsCompat.Type.systemBars()
                | WindowInsetsCompat.Type.displayCutout();
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (v, windowInsets) -> {
            Insets bars = windowInsets.getInsets(barTypes);
            Insets ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, 0, bars.right, Math.max(bars.bottom, ime.bottom));
            return windowInsets;
        });
        ViewCompat.setOnApplyWindowInsetsListener(binding.toolbar, (v, windowInsets) -> {
            Insets bars = windowInsets.getInsets(barTypes);
            int top = fullscreenMode ? 0 : bars.top;
            v.setPadding(v.getPaddingLeft(), top, v.getPaddingRight(), v.getPaddingBottom());
            return windowInsets;
        });
    }

    private void setupActivityResultLaunchers() {
        filePicker = registerForActivityResult(new ActivityResultContracts.GetContent(),
                uri -> {
                    if (uri != null) {
                        onFilePicked(uri);
                    }
                });
        logSaver = registerForActivityResult(new ActivityResultContracts.CreateDocument("text/plain"),
                uri -> {
                    if (uri != null) {
                        onSaveLogTarget(uri);
                    } else {
                        pendingSavePortIndex = -1;
                    }
                });
    }

    private void setupTabsAndPager() {
        binding.viewPager.setAdapter(new PortPagerAdapter(this));
        // 会话层（SerialSession）已独立持有全部串口连接、日志队列与后台未读计数，
        // 无需预加载全部 4 个复杂页面视图（减少 70% 常驻 View 节点，显著降低弹窗与布局测量耗时）
        session.setUnreadListener((portIndex, unreadCount) -> {
            synchronized (badgePostPending) {
                if (badgePostPending[portIndex]) {
                    return;
                }
                badgePostPending[portIndex] = true;
            }
            runOnUiThread(() -> {
                synchronized (badgePostPending) {
                    badgePostPending[portIndex] = false;
                }
                if (!isFinishing() && !isDestroyed()) {
                    updateTabBadge(portIndex);
                }
            });
        });
        new TabLayoutMediator(binding.tabLayout, binding.viewPager,
                (tab, position) -> {
                    View custom = getLayoutInflater().inflate(R.layout.tab_port,
                            binding.tabLayout, false);
                    TextView title = custom.findViewById(R.id.textTabTitle);
                    TextView badge = custom.findViewById(R.id.textTabBadge);
                    TextView device = custom.findViewById(R.id.textTabDevice);
                    title.setText(portLabel(position));
                    tabBadges[position] = badge;
                    tabDevices[position] = device;
                    tab.setCustomView(custom);
                    updateTabBadge(position);
                    updateTabDeviceInfo(position);
                }).attach();
        session.setSelectedPort(binding.viewPager.getCurrentItem());
        binding.tabLayout.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(@NonNull TabLayout.Tab tab) {
                int pos = tab.getPosition();
                session.setSelectedPort(pos);
                PortFragment fragment = findPortFragment(pos);
                if (fragment != null) {
                    fragment.markSeen();
                }
                updateTabBadge(pos);
            }

            @Override
            public void onTabUnselected(@NonNull TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(@NonNull TabLayout.Tab tab) {
            }
        });
    }

    private void setupDoubleBackExit() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                long now = System.currentTimeMillis();
                if (now - lastBackPressTime < 2000) {
                    finish();
                } else {
                    lastBackPressTime = now;
                    Toast.makeText(ComAssistantActivity.this,
                            getString(R.string.exit_confirm_hint), Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private static String portLabel(int position) {
        return "COM " + (char) ('A' + position);
    }

    @Override
    public void updateTabDeviceInfo(int position) {
        TextView device = position >= 0 && position < tabDevices.length
                ? tabDevices[position] : null;
        if (device == null) {
            return;
        }
        String name = settings.ports[position].getShortDeviceName();
        if (name.isEmpty()) {
            device.setVisibility(View.GONE);
        } else {
            device.setVisibility(View.VISIBLE);
            device.setText(name);
        }
    }

    @Override
    public void onUnreadChanged(int portIndex, int count) {
        if (portIndex < 0 || portIndex >= PortPagerAdapter.PORT_COUNT) {
            return;
        }
        updateTabBadge(portIndex);
    }

    @Override
    public boolean isPortSelected(int portIndex) {
        return binding != null && binding.viewPager.getCurrentItem() == portIndex;
    }

    @Override
    public void notifyGlobalSettingsChanged() {
        for (int i = 0; i < PortPagerAdapter.PORT_COUNT; i++) {
            PortFragment fragment = findPortFragment(i);
            if (fragment != null && fragment.isAdded()) {
                fragment.syncGlobalSettings();
            }
        }
    }

    private void updateTabBadge(int position) {
        TextView badge = tabBadges[position];
        if (badge == null) {
            return;
        }
        int count = session.getUnread(position);
        if (count > 0) {
            badge.setText(String.valueOf(count));
            badge.setVisibility(View.VISIBLE);
        } else {
            badge.setVisibility(View.GONE);
        }
    }

    //----------------------------------------------------
    // PortHost 接口实现
    //----------------------------------------------------
    @NonNull
    @Override
    public AppSettings getSettings() {
        return settings;
    }

    @NonNull
    @Override
    public SerialControl getSerialControl(int index) {
        return session.getControl(index);
    }

    @Override
    public void saveSettings() {
        store.save(settings);
    }

    @NonNull
    @Override
    public List<String> listNativeDevicePaths() {
        return Arrays.asList(finder.getAllDevicesPath());
    }

    @NonNull
    @Override
    public List<UsbSerialConnection.UsbPortInfo> listUsbPortInfos() {
        return UsbSerialConnection.listAvailablePorts(this);
    }

    @Override
    public void showPortError(@NonNull String title, @NonNull String message) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    @Override
    public void requestUsbPermission(@NonNull UsbDevice device,
                                     @NonNull PortHost.UsbPermissionCallback callback) {
        pendingUsbCallback = callback;
        UsbManager usbManager = (UsbManager) getSystemService(USB_SERVICE);
        if (usbManager == null) {
            pendingUsbCallback = null;
            callback.onResult(false);
            return;
        }
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        Intent permissionIntent = new Intent(ACTION_USB_PERMISSION).setPackage(getPackageName());
        PendingIntent pi = PendingIntent.getBroadcast(this, 0, permissionIntent, flags);
        usbManager.requestPermission(device, pi);
    }

    //----------------------------------------------------
    // USB 权限/拔出广播
    //----------------------------------------------------
    private void registerUsbReceivers() {
        IntentFilter permissionFilter = new IntentFilter(ACTION_USB_PERMISSION);
        IntentFilter detachFilter = new IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(usbPermissionReceiver, permissionFilter, Context.RECEIVER_NOT_EXPORTED);
            registerReceiver(usbDetachReceiver, detachFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(usbPermissionReceiver, permissionFilter);
            registerReceiver(usbDetachReceiver, detachFilter);
        }
    }

    @SuppressWarnings("deprecation")
    @Nullable
    private static UsbDevice getUsbDeviceExtra(@NonNull Intent intent) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice.class);
        }
        return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
    }

    private final BroadcastReceiver usbPermissionReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!ACTION_USB_PERMISSION.equals(intent.getAction())) {
                return;
            }
            UsbDevice device = getUsbDeviceExtra(intent);
            if (device == null) {
                return;
            }
            boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
            PortHost.UsbPermissionCallback callback = pendingUsbCallback;
            if (callback != null) {
                pendingUsbCallback = null;
                callback.onResult(granted);
            }
        }
    };

    private final BroadcastReceiver usbDetachReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            UsbDevice device = getUsbDeviceExtra(intent);
            if (device == null) {
                return;
            }
            boolean closedAny = false;
            for (int i = 0; i < PortPagerAdapter.PORT_COUNT; i++) {
                SerialControl control = session.getControl(i);
                SerialConfig activeConfig = control.getConfig();
                if (control.isOpen() && activeConfig.matchesUsbDevice(
                        device.getVendorId(), device.getProductId(), device.getDeviceName())) {
                    control.close();
                    closedAny = true;
                }
            }
            if (closedAny) {
                runOnUiThread(() -> {
                    Toast.makeText(ComAssistantActivity.this,
                            getString(R.string.usb_detached), Toast.LENGTH_SHORT).show();
                    for (int i = 0; i < PortPagerAdapter.PORT_COUNT; i++) {
                        PortFragment fragment = findPortFragment(i);
                        if (fragment != null) {
                            fragment.refreshPortState();
                        }
                    }
                });
            }
        }
    };

    //----------------------------------------------------
    // 菜单：全屏模式 / 发送文件 / 保存日志 / 清空日志 / 检查更新
    //----------------------------------------------------
    @Override
    public boolean onCreateOptionsMenu(@NonNull Menu menu) {
        getMenuInflater().inflate(R.menu.menu_main, menu);
        fullscreenMenuItem = menu.findItem(R.id.action_fullscreen);
        updateFullscreenItemTitle();
        binding.toolbar.post(() -> clearActionMenuTooltips(binding.toolbar));
        return true;
    }

    /**
     * 禁用 Toolbar 右上角溢出按钮（三个点）的系统黑色 Tooltip（"更多选项"）：
     * AppCompat 的 OverflowMenuButton 默认同时挂载了 TooltipCompat 与 ForwardingListener，
     * 在鼠标悬停或触控稍慢（达 400ms 阈值）时会先闪出黑色背景的"更多选项"浮层，随即又被弹出的菜单顶掉。
     */
    private void suppressToolbarOverflowTooltip() {
        ViewGroup.OnHierarchyChangeListener listener = new ViewGroup.OnHierarchyChangeListener() {
            @Override
            public void onChildViewAdded(View parent, View child) {
                if (child instanceof ActionMenuView) {
                    ((ActionMenuView) child).setOnHierarchyChangeListener(this);
                }
                if (parent instanceof ActionMenuView) {
                    configureOverflowButton(child);
                } else if (child instanceof ViewGroup) {
                    clearActionMenuTooltips((ViewGroup) child);
                }
            }

            @Override
            public void onChildViewRemoved(View parent, View child) {
            }
        };
        binding.toolbar.setOnHierarchyChangeListener(listener);
        clearActionMenuTooltips(binding.toolbar);
    }

    private void clearActionMenuTooltips(@NonNull ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (group instanceof ActionMenuView) {
                configureOverflowButton(child);
            }
            if (child instanceof ViewGroup) {
                clearActionMenuTooltips((ViewGroup) child);
            }
        }
    }

    /**
     * 优化右上角三个点按钮：
     * 1) 清除 TooltipCompat 与长按属性，彻底消除黑色"更多选项"闪现；
     * 2) 接管点击事件为实例复用的零动画 ListPopupWindow，消除工控板每次新建窗口与展开过渡动画的掉帧卡顿。
     */
    private void configureOverflowButton(@NonNull View view) {
        TooltipCompat.setTooltipText(view, null);
        view.setLongClickable(false);
        // 仅对无 MenuItem ID 的溢出按钮（OverflowMenuButton）接管快速菜单
        if (view.getId() == View.NO_ID) {
            view.setOnTouchListener(null);
            // 替换 Android 12 高开销的 35 帧噪点着色器水波纹（RippleShader），避免点击瞬间抢占 GPU 导致菜单卡顿
            GradientDrawable pressedCircle = new GradientDrawable();
            pressedCircle.setShape(GradientDrawable.OVAL);
            int baseColor = MaterialColors.getColor(binding.toolbar,
                    com.google.android.material.R.attr.colorOnSurface);
            pressedCircle.setColor((baseColor & 0x00FFFFFF) | 0x1F000000);
            StateListDrawable bg = new StateListDrawable();
            bg.addState(new int[]{android.R.attr.state_pressed}, pressedCircle);
            bg.addState(new int[]{android.R.attr.state_hovered}, pressedCircle);
            bg.addState(new int[0], new ColorDrawable(Color.TRANSPARENT));
            view.setBackground(bg);
            view.setOnClickListener(this::showFastOverflowMenu);
        }
    }

    private void showFastOverflowMenu(@NonNull View anchor) {
        String[] labels = {
                getString(fullscreenMode ? R.string.menu_exit_fullscreen : R.string.menu_fullscreen),
                getString(R.string.menu_send_file),
                getString(R.string.menu_save_log),
                getString(R.string.menu_clear_log),
                getString(R.string.menu_check_update)
        };
        float density = getResources().getDisplayMetrics().density;
        if (fastOverflowPopup == null || fastOverflowAdapter == null) {
            final int hPad = (int) (18 * density);
            final int vPad = (int) (13 * density);
            final int textColor = MaterialColors.getColor(binding.toolbar,
                    com.google.android.material.R.attr.colorOnSurface);
            List<String> items = new java.util.ArrayList<>(Arrays.asList(labels));
            fastOverflowAdapter = new ArrayAdapter<String>(this, 0, items) {
                @NonNull
                @Override
                public View getView(int position, @Nullable View convertView,
                                    @NonNull ViewGroup parent) {
                    TextView tv;
                    if (convertView instanceof TextView) {
                        tv = (TextView) convertView;
                    } else {
                        tv = new TextView(parent.getContext());
                        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                        tv.setTextColor(textColor);
                        tv.setSingleLine(true);
                        tv.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                        tv.setPadding(hPad, vPad, hPad, vPad);
                    }
                    tv.setText(getItem(position));
                    return tv;
                }
            };

            ListPopupWindow popup = new ListPopupWindow(this);
            popup.setAdapter(fastOverflowAdapter);
            popup.setModal(true);
            popup.setDropDownGravity(Gravity.END);
            popup.setAnimationStyle(0);

            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(12 * density);
            bg.setColor(MaterialColors.getColor(binding.toolbar,
                    com.google.android.material.R.attr.colorSurface));
            bg.setStroke(Math.max(1, (int) density), MaterialColors.getColor(binding.toolbar,
                    com.google.android.material.R.attr.colorOutlineVariant));
            popup.setBackgroundDrawable(bg);

            Paint paint = new Paint();
            paint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 15, getResources().getDisplayMetrics()));
            float maxTextWidth = 0;
            for (String label : labels) {
                maxTextWidth = Math.max(maxTextWidth, paint.measureText(label));
            }
            int minWidth = (int) (168 * density);
            popup.setContentWidth(Math.max(minWidth, (int) Math.ceil(maxTextWidth) + hPad * 2 + (int) (16 * density)));
            popup.setHorizontalOffset((int) (-8 * density));

            popup.setOnItemClickListener((parent, view, position, id) -> {
                popup.dismiss();
                if (position >= 0 && position < overflowActionIds.length) {
                    handleMenuAction(overflowActionIds[position]);
                }
            });
            fastOverflowPopup = popup;
        } else {
            fastOverflowAdapter.clear();
            fastOverflowAdapter.addAll(labels);
            fastOverflowAdapter.notifyDataSetChanged();
        }
        fastOverflowPopup.setAnchorView(anchor);
        fastOverflowPopup.show();
    }

    @SuppressLint("NonConstantResourceId")
    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (handleMenuAction(item.getItemId())) {
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private boolean handleMenuAction(int id) {
        if (id == R.id.action_fullscreen) {
            fullscreenMode = !fullscreenMode;
            updateFullscreenItemTitle();
            applyFullscreen();
            ViewCompat.requestApplyInsets(binding.toolbar);
            return true;
        } else if (id == R.id.action_send_file) {
            filePicker.launch("*/*");
            return true;
        } else if (id == R.id.action_save_log) {
            saveCurrentLog();
            return true;
        } else if (id == R.id.action_clear_log) {
            PortFragment fragment = currentFragment();
            if (fragment != null) {
                fragment.clearLog();
            }
            return true;
        } else if (id == R.id.action_check_update) {
            checkForUpdate();
            return true;
        }
        return false;
    }

    //----------------------------------------------------
    // 检查更新
    //----------------------------------------------------
    private void checkForUpdate() {
        if (updateChecking) {
            return;
        }
        updateChecking = true;
        Toast.makeText(this, getString(R.string.update_checking), Toast.LENGTH_SHORT).show();
        UpdateChecker.check(this, new UpdateChecker.Listener() {
            @Override
            public void onNewVersion(@NonNull UpdateChecker.ReleaseInfo release) {
                updateChecking = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                String current = UpdateChecker.currentVersion(ComAssistantActivity.this);
                new MaterialAlertDialogBuilder(ComAssistantActivity.this)
                        .setTitle(getString(R.string.update_found_title, release.version))
                        .setMessage(getString(R.string.update_found_message,
                                current, release.version))
                        .setPositiveButton(R.string.update_download,
                                (dialog, which) -> openDownloadPage(release.url))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
            }

            @Override
            public void onUpToDate() {
                updateChecking = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                Toast.makeText(ComAssistantActivity.this,
                        getString(R.string.update_latest), Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(@NonNull String message) {
                updateChecking = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                Toast.makeText(ComAssistantActivity.this,
                        getString(R.string.update_check_failed), Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void openDownloadPage(@NonNull String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.update_no_browser),
                    Toast.LENGTH_SHORT).show();
        }
    }

    //----------------------------------------------------
    // 应用级全屏
    //----------------------------------------------------
    private void applyFullscreen() {
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (fullscreenMode) {
            controller.setSystemBarsBehavior(
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars());
        }
    }

    private void updateFullscreenItemTitle() {
        if (fullscreenMenuItem != null) {
            fullscreenMenuItem.setTitle(fullscreenMode
                    ? R.string.menu_exit_fullscreen : R.string.menu_fullscreen);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyFullscreen();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_FULLSCREEN, fullscreenMode);
        outState.putInt(STATE_SAVING_PORT, pendingSavePortIndex);
    }

    @Nullable
    private PortFragment findPortFragment(int position) {
        Fragment f = getSupportFragmentManager().findFragmentByTag("f" + position);
        return f instanceof PortFragment ? (PortFragment) f : null;
    }

    @Nullable
    private PortFragment currentFragment() {
        return findPortFragment(binding.viewPager.getCurrentItem());
    }

    @NonNull
    private SerialControl currentControl() {
        return session.getControl(binding.viewPager.getCurrentItem());
    }

    //----------------------------------------------------
    // 发送文件（SAF 选择 + 大小保护 + 分块发送）
    //----------------------------------------------------
    private void onFilePicked(@NonNull Uri uri) {
        if (!currentControl().isOpen()) {
            Toast.makeText(this, R.string.port_not_open, Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(() -> {
            byte[] data;
            boolean tooLarge = false;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) {
                    throw new IOException("Unable to open input stream");
                }
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int total = 0;
                int n;
                while ((n = in.read(buffer)) > 0) {
                    total += n;
                    if (total > MAX_FILE_SEND_BYTES) {
                        tooLarge = true;
                        break;
                    }
                    bos.write(buffer, 0, n);
                }
                data = tooLarge ? null : bos.toByteArray();
            } catch (IOException | OutOfMemoryError e) {
                Log.w(TAG, "Failed to read picked file", e);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, getString(R.string.file_read_failed),
                                Toast.LENGTH_SHORT).show();
                    }
                });
                return;
            }
            final boolean exceeded = tooLarge;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || getSupportFragmentManager().isStateSaved()) {
                    return;
                }
                if (exceeded) {
                    Toast.makeText(this, getString(R.string.file_too_large, MAX_FILE_SEND_MB),
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                if (data == null || data.length == 0) {
                    Toast.makeText(this, getString(R.string.file_empty), Toast.LENGTH_SHORT).show();
                    return;
                }
                FileSendConfigDialogFragment.setPendingData(data);
                FileSendConfigDialogFragment dialog = new FileSendConfigDialogFragment();
                Bundle args = new Bundle();
                args.putInt(FileSendConfigDialogFragment.ARG_CHUNK, settings.fileSendChunkSize);
                args.putInt(FileSendConfigDialogFragment.ARG_INTERVAL, settings.fileSendIntervalMs);
                dialog.setArguments(args);
                dialog.show(getSupportFragmentManager(), "file_send_config");
            });
        }, "file-read").start();
    }

    /** 由 FileSendConfigDialogFragment 在参数确认后调用 */
    @Override
    public void startFileSend(@NonNull byte[] data, int chunk, int interval) {
        SerialControl control = currentControl();
        if (!control.isOpen()) {
            Toast.makeText(this, R.string.port_not_open, Toast.LENGTH_SHORT).show();
            return;
        }
        FileSendTask task = FileSendTask.start(this, control,
                binding.viewPager.getCurrentItem(), data, chunk, interval);
        if (task == null) {
            Toast.makeText(this, getString(R.string.file_send_busy), Toast.LENGTH_SHORT).show();
            return;
        }
        new FileSendDialogFragment().show(getSupportFragmentManager(), "file_send");
    }

    //----------------------------------------------------
    // 保存日志（SAF）：基于会话层快照导出，跨转屏重建不丢失
    //----------------------------------------------------
    private void saveCurrentLog() {
        int portIndex = binding.viewPager.getCurrentItem();
        if (!session.hasLogs(portIndex)) {
            Toast.makeText(this, getString(R.string.log_empty), Toast.LENGTH_SHORT).show();
            return;
        }
        pendingSavePortIndex = portIndex;
        String name = "serial_log_"
                + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
                        .format(new Date()) + ".txt";
        logSaver.launch(name);
    }

    private void onSaveLogTarget(@NonNull Uri uri) {
        final int portIndex = pendingSavePortIndex >= 0 && pendingSavePortIndex < PortPagerAdapter.PORT_COUNT
                ? pendingSavePortIndex : binding.viewPager.getCurrentItem();
        pendingSavePortIndex = -1;
        final boolean showTimestamp = settings.showTimestamp;
        final boolean hexMode = settings.hexMode;
        new Thread(() -> {
            List<ComBean> snapshot = session.getLogsSnapshot(portIndex);
            String text = LogFormatter.exportAll(snapshot, showTimestamp, hexMode);
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) {
                    throw new IOException("Unable to open output stream");
                }
                out.write(text.getBytes(StandardCharsets.UTF_8));
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, getString(R.string.save_ok),
                                Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (IOException e) {
                Log.w(TAG, "Failed to export log", e);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, getString(R.string.save_failed),
                                Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }, "log-save").start();
    }

    @Override
    protected void onPause() {
        saveSettings();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (fastOverflowPopup != null && fastOverflowPopup.isShowing()) {
            fastOverflowPopup.dismiss();
        }
        fastOverflowPopup = null;
        session.setUnreadListener(null);
        // 转屏重建（isFinishing=false）时保持串口连接，由会话层持有；
        // 真正退出应用（isFinishing=true）时关闭并释放端口，避免后台进程占用设备
        if (isFinishing()) {
            FileSendConfigDialogFragment.clearPendingData();
            for (int i = 0; i < PortPagerAdapter.PORT_COUNT; i++) {
                session.getControl(i).close();
            }
        }
        saveSettings();
        try {
            unregisterReceiver(usbPermissionReceiver);
            unregisterReceiver(usbDetachReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        super.onDestroy();
    }
}
