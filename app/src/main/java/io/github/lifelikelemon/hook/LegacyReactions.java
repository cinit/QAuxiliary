/*
 * QAuxiliary - An Xposed module for QQ/TIM
 * Copyright (C) 2019-2026 QAuxiliary developers
 * https://github.com/cinit/QAuxiliary
 *
 * This software is an opensource software: you can redistribute it
 * and/or modify it under the terms of the General Public License
 * as published by the Free Software Foundation; either
 * version 3 of the License, or any later version as published
 * by QAuxiliary contributors.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the General Public License for more details.
 *
 * You should have received a copy of the General Public License
 * along with this software.
 * If not, see
 * <https://github.com/cinit/QAuxiliary/blob/master/LICENSE.md>.
 */

package io.github.lifelikelemon.hook;

import static io.github.lifelikelemon.hook.ReactionPicker.*;
import static io.github.qauxv.util.xpcompat.XposedHelpers.*;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;

import io.github.qauxv.util.xpcompat.XC_MethodHook;
import io.github.qauxv.util.xpcompat.XposedBridge;

import java.lang.reflect.Method;
import java.util.*;
import java.util.function.BooleanSupplier;

/**
 * QQ's original half-sheet predates AIOEmoReplyMoreAdapter. Keep its window and message callback.
 */
final class LegacyReactions extends BaseAdapter {
    static void install(ClassLoader loader, BooleanSupplier enabled)
            throws ReflectiveOperationException {
        Class<?> api = loader.loadClass("com.tencent.qqnt.aio.adapter.api.impl.AIOEmoReplyApiImpl");
        Class<?> msg = loader.loadClass("com.tencent.qqnt.kernel.nativeinterface.MsgRecord");
        Method show =
                ReactionTargets.unique(
                        api.getDeclaredMethods(),
                        m -> {
                            Class<?>[] a = m.getParameterTypes();
                            return m.getName().equals("showAIOEmoReplyPanel")
                                    && a.length == 4
                                    && a[0] == Context.class
                                    && a[1] == msg
                                    && a[3] == String.class;
                        });
        Class<?> listener = show.getParameterTypes()[2];
        Class<?> sheet = api.getDeclaredMethod("getDialog").getReturnType();
        if (!Dialog.class.isAssignableFrom(sheet)) throw new NoSuchMethodException(sheet.getName());
        String getContent = ReactionTargets.method(sheet, View.class);
        String callback = ReactionTargets.field(sheet, listener);
        String select = ReactionTargets.method(listener, void.class, int.class, int.class);
        String history = ReactionTargets.field(sheet, List.class);
        XposedBridge.hookMethod(
                show,
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        if (p.hasThrowable() || !enabled.getAsBoolean()) return;
                        try {
                            Dialog dialog = (Dialog) callMethod(p.thisObject, "getDialog");
                            Activity host = activity((Context) p.args[0]);
                            if (dialog == null || !dialog.isShowing() || host == null) return;
                            ViewGroup parent = (ViewGroup) callMethod(dialog, getContent);
                            Object cb = getObjectField(dialog, callback);
                            if (cb == null || parent == null) return;
                            LegacyReactions grid =
                                    new LegacyReactions(
                                            host, dialog, p.args[1], cb, select, enabled);
                            grid.attach(parent, (List<?>) getObjectField(dialog, history));
                        } catch (Throwable error) {
                            log(error);
                        }
                    }
                });
    }

    private final Activity host;
    private final Dialog sheet;
    private final Object record, callback;
    private final String select;
    private final BooleanSupplier enabled;
    private final Catalog data = new Catalog();
    private final ListView list;
    private final EditText search;
    private final int ink;
    private List<Object> rows;
    private static final String TAG = "qauxv.reaction.legacy";

    private LegacyReactions(
            Activity host,
            Dialog sheet,
            Object record,
            Object callback,
            String select,
            BooleanSupplier enabled) {
        this.host = host;
        this.sheet = sheet;
        this.record = record;
        this.callback = callback;
        this.select = select;
        this.enabled = enabled;
        list = new ListView(host);
        search = new EditText(host);
        ink = night() ? 0xffeeeeee : 0xff222222;
    }

    private boolean night() {
        return (host.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private int dp(int n) {
        return Math.round(host.getResources().getDisplayMetrics().density * n);
    }

    private void attach(ViewGroup parent, List<?> history) {
        int count =
                Math.max(5, Math.min(9, host.getResources().getConfiguration().screenWidthDp / 48));
        data.extend(Collections.emptyList(), count, prefs(host));
        if (history != null)
            for (Object obj : history) {
                if (!info.isInstance(obj)) continue;
                int type = getIntField(obj, "emotionType"), code = getIntField(obj, "code");
                if (code < 0) continue;
                if (type == 2) code = previewCode(code, data.codes);
                else if (type == 1) code = (int) callStaticMethod(faces, "convertToServer", code);
                Item item = data.index.get(type + "-" + code);
                if (item != null && !data.legacyRecent.contains(item)) data.legacyRecent.add(item);
            }
        rows = data.render("", prefs(host));
        if (data.unicode.isEmpty() || data.qq.isEmpty()) return;
        LinearLayout root = new LinearLayout(host);
        root.setTag(TAG);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(night() ? 0xff191919 : 0xffffffff);
        LinearLayout line = new LinearLayout(host);
        line.setVisibility(View.GONE);
        search.setSingleLine(true);
        search.setHint("搜索表情、编号或 Emoji");
        search.setTextColor(ink);
        search.setHintTextColor(night() ? 0xffaaaaaa : 0xff777777);
        search.addTextChangedListener(
                new TextWatcher() {
                    public void beforeTextChanged(
                            CharSequence s, int start, int count, int after) {}

                    public void onTextChanged(CharSequence s, int start, int before, int count) {}

                    public void afterTextChanged(Editable s) {
                        refresh();
                        list.setSelection(0);
                    }
                });
        line.addView(search, new LinearLayout.LayoutParams(0, -1, 1));
        TextView close = new TextView(host);
        close.setText("×");
        close.setTextSize(24);
        close.setTextColor(ink);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription("结束搜索");
        close.setOnClickListener(
                v -> {
                    host.getSystemService(InputMethodManager.class)
                            .hideSoftInputFromWindow(search.getWindowToken(), 0);
                    data.searching = false;
                    line.setVisibility(View.GONE);
                    search.setText("");
                });
        line.addView(close, dp(48), -1);
        root.addView(line, -1, dp(48));
        list.setDivider(null);
        list.setItemsCanFocus(true);
        list.setAdapter(this);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        View old = parent.findViewWithTag(TAG);
        if (old != null && old.getParent() == parent) parent.removeView(old);
        parent.addView(root, new ViewGroup.LayoutParams(-1, -1));
    }

    private void refresh() {
        rows = data.render(search.getText().toString(), prefs(host));
        notifyDataSetChanged();
    }

    public int getCount() {
        return rows.size() / data.columns;
    }

    public Object getItem(int i) {
        return rows.get(i * data.columns);
    }

    public long getItemId(int i) {
        return i;
    }

    public boolean isEnabled(int i) {
        return false;
    }

    public boolean areAllItemsEnabled() {
        return false;
    }

    public View getView(int position, View recycled, ViewGroup parent) {
        LinearLayout row =
                recycled instanceof LinearLayout ? (LinearLayout) recycled : new LinearLayout(host);
        row.removeAllViews();
        int start = position * data.columns;
        if (start == data.searchAt) {
            bindSearch(
                    row,
                    new Object[0],
                    v -> {
                        data.searching = true;
                        ((View) search.getParent()).setVisibility(View.VISIBLE);
                        refresh();
                        list.setSelection(0);
                        search.requestFocus();
                        search.post(
                                () ->
                                        host.getSystemService(InputMethodManager.class)
                                                .showSoftInput(search, 0));
                    });
        } else if (getIntField(rows.get(start), "emotionType") == 3) {
            TextView title = new TextView(host);
            title.setTextColor(ink);
            title.setGravity(Gravity.CENTER_VERTICAL);
            title.setPadding(dp(12), 0, 0, 0);
            title.setText((String) getObjectField(rows.get(start), "title"));
            row.addView(title, -1, dp(36));
        } else
            for (int i = 0; i < data.columns; i++) {
                Item item = data.extra.get(start + i);
                TextView cell = new TextView(host);
                cell.setTextSize(24);
                cell.setGravity(Gravity.CENTER);
                cell.setTextColor(ink);
                if (item != null) {
                    View icon = cell;
                    if (item.type == 1) {
                        ImageView image = new ImageView(host);
                        image.setPadding(dp(7), dp(7), dp(7), dp(7));
                        android.graphics.drawable.Drawable face = drawable(item, image);
                        if (face != null) {
                            image.setImageDrawable(face);
                            icon = image;
                        } else {
                            cell.setTextSize(10);
                            cell.setText(item.name);
                        }
                    } else cell.setText(item.name);
                    icon.setContentDescription(item.name);
                    icon.setOnClickListener(v -> choose(v, item));
                    icon.setOnLongClickListener(
                            v -> {
                                if (enabled.getAsBoolean() && sheet.isShowing()) {
                                    toggle(host, item);
                                    refresh();
                                }
                                return true;
                            });
                    row.addView(icon, new LinearLayout.LayoutParams(0, dp(46), 1));
                } else row.addView(cell, new LinearLayout.LayoutParams(0, dp(46), 1));
            }
        return row;
    }

    private void choose(View view, Item item) {
        if (!enabled.getAsBoolean()
                || !sheet.isShowing()
                || !view.isAttachedToWindow()
                || host.isFinishing()
                || host.isDestroyed()) return;
        try {
            if (item.type == 1) callMethod(callback, select, item.type, item.code);
            else {
                item.extended = !data.mapped.contains(item.id);
                sendEmoji(host, record, item, !reacted(record, item.id));
            }
            sheet.dismiss();
        } catch (Throwable error) {
            log(error);
            toast(host, "操作回应失败");
        }
    }
}
