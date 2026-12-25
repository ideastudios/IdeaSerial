package com.github.ideastudios.ui;

import android.content.Context;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.github.ideastudios.R;
import com.github.ideastudios.bean.ComBean;
import com.github.ideastudios.util.LogFormatter;

import java.util.ArrayList;
import java.util.List;

/**
 * 串口日志列表适配器：TX/RX 方向着色、时间戳开关、Hex/Txt 渲染。
 * 采用追加式 notify（日志场景只增不改，无需 DiffUtil）。
 */
public class LogAdapter extends RecyclerView.Adapter<LogAdapter.ViewHolder> {

    public static final int MODE_TXT = 0;
    public static final int MODE_HEX = 1;

    public interface OnEntryLongClickListener {
        void onEntryLongClick(@NonNull ComBean entry);
    }

    private final List<ComBean> items = new ArrayList<>();
    private int displayMode = MODE_TXT;
    private boolean showTimestamp = true;
    @Nullable
    private final OnEntryLongClickListener longClickListener;

    private boolean colorsInitialized;
    @ColorInt
    private int colorTx;
    @ColorInt
    private int colorTime;

    public LogAdapter(@Nullable OnEntryLongClickListener longClickListener) {
        this.longClickListener = longClickListener;
    }

    private void ensureColors(@NonNull Context context) {
        if (!colorsInitialized) {
            colorTx = ContextCompat.getColor(context, R.color.log_tx);
            colorTime = ContextCompat.getColor(context, R.color.log_time);
            colorsInitialized = true;
        }
    }

    /** 追加一批日志，增量刷新 */
    public void append(@NonNull List<ComBean> batch) {
        if (batch.isEmpty()) {
            return;
        }
        int start = items.size();
        items.addAll(batch);
        notifyItemRangeInserted(start, batch.size());
    }

    /** 裁剪到 max 条（从头部移除） */
    public void trimTo(int max) {
        int overflow = items.size() - max;
        if (overflow > 0) {
            items.subList(0, overflow).clear();
            notifyItemRangeRemoved(0, overflow);
        }
    }

    public void clear() {
        if (!items.isEmpty()) {
            items.clear();
            notifyDataSetChanged();
        }
    }

    public void setDisplayMode(int mode) {
        if (mode != displayMode) {
            displayMode = mode;
            notifyDataSetChanged();
        }
    }

    public void setShowTimestamp(boolean show) {
        if (show != showTimestamp) {
            showTimestamp = show;
            notifyDataSetChanged();
        }
    }

    /** 条目转为纯文本（导出/分享用） */
    @NonNull
    public String entryToText(@NonNull ComBean e) {
        return LogFormatter.formatEntry(e, showTimestamp, displayMode == MODE_HEX);
    }

    /** 全部日志导出为文本 */
    @NonNull
    public String exportAllText() {
        return LogFormatter.exportAll(items, showTimestamp, displayMode == MODE_HEX);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ensureColors(parent.getContext());
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_log_entry, parent, false);
        ViewHolder holder = new ViewHolder(view);
        // 在 ViewHolder 创建时一次性绑定长按监听，避免每次 onBindViewHolder 分配新闭包
        holder.text.setOnLongClickListener(v -> {
            if (longClickListener == null) {
                return false;
            }
            int pos = holder.getAdapterPosition();
            if (pos != RecyclerView.NO_POSITION && pos < items.size()) {
                longClickListener.onEntryLongClick(items.get(pos));
                return true;
            }
            return false;
        });
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        ComBean entry = items.get(position);
        holder.text.setText(buildSpan(entry));
    }

    @NonNull
    private CharSequence buildSpan(@NonNull ComBean e) {
        String prefix = e.direction == ComBean.DIR_TX
                ? LogFormatter.PREFIX_TX : LogFormatter.PREFIX_RX;
        SpannableStringBuilder sb = new SpannableStringBuilder(prefix);
        if (e.direction == ComBean.DIR_TX) {
            sb.setSpan(new ForegroundColorSpan(colorTx),
                    0, prefix.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (showTimestamp) {
            int timeStart = sb.length();
            sb.append(LogFormatter.formatTime(e.timeMillis)).append(' ');
            sb.setSpan(new ForegroundColorSpan(colorTime),
                    timeStart, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        sb.append(LogFormatter.formatPayload(e.bRec, displayMode == MODE_HEX));
        return sb;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final TextView text;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            text = itemView.findViewById(R.id.textLog);
        }
    }
}
