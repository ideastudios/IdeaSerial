package com.github.ideastudios.ui;

import android.content.Context;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.github.ideastudios.R;
import com.github.ideastudios.bean.AppSettings;
import com.github.ideastudios.bean.QuickCommand;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * 快捷命令新增/编辑对话框构建器（从 PortFragment 拆出）。
 */
public final class QuickCommandDialogHelper {

    private QuickCommandDialogHelper() {
    }

    public static void show(@NonNull Context context,
                            @NonNull PortHost host,
                            @Nullable final QuickCommand existing,
                            @NonNull Runnable onChanged) {
        final AppSettings settings = host.getSettings();
        int pad = (int) (16 * context.getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);

        final EditText etName = new EditText(context);
        etName.setHint(context.getString(R.string.cmd_name_hint));
        final EditText etContent = new EditText(context);
        etContent.setHint(context.getString(R.string.cmd_content_hint));
        final CheckBox cbHex = new CheckBox(context);
        cbHex.setText(context.getString(R.string.cmd_hex_label));
        final CheckBox cbNew = new CheckBox(context);
        cbNew.setText(context.getString(R.string.cmd_newline_label));
        box.addView(etName);
        box.addView(etContent);
        box.addView(cbHex);
        box.addView(cbNew);

        if (existing != null) {
            etName.setText(existing.name);
            etContent.setText(existing.content);
            cbHex.setChecked(existing.isHex);
            cbNew.setChecked(existing.appendNewline);
        }

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(existing == null ? R.string.cmd_add : R.string.cmd_edit))
                .setView(box)
                .setPositiveButton(context.getString(R.string.dialog_save), (dialog, which) -> {
                    QuickCommand cmd = existing != null ? existing : new QuickCommand();
                    cmd.name = etName.getText().toString().trim();
                    cmd.content = etContent.getText().toString();
                    if (cmd.name.isEmpty()) {
                        cmd.name = cmd.content.length() > 8
                                ? cmd.content.substring(0, 8) : cmd.content;
                    }
                    cmd.isHex = cbHex.isChecked();
                    cmd.appendNewline = cbNew.isChecked();
                    if (existing == null) {
                        settings.commands.add(cmd);
                    }
                    host.saveSettings();
                    onChanged.run();
                    host.notifyGlobalSettingsChanged();
                })
                .setNegativeButton(context.getString(R.string.dialog_cancel), null);

        if (existing != null) {
            builder.setNeutralButton(context.getString(R.string.dialog_delete), (dialog, which) -> {
                settings.commands.remove(existing);
                host.saveSettings();
                onChanged.run();
                host.notifyGlobalSettingsChanged();
            });
        }
        builder.show();
    }
}
