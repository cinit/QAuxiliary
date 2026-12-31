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

import static io.github.qauxv.util.xpcompat.XposedHelpers.*;

import android.app.*;
import android.content.*;
import android.graphics.drawable.Drawable;
import android.icu.lang.*;
import android.text.*;
import android.view.*;
import android.widget.*;

import io.github.qauxv.util.xpcompat.*;

import java.util.*;

final class ReactionPicker {
    static final String UI = "com.tencent.qqnt.aio.menu.emoreply.ui.AIOEmoReply";
    static Class<?> faces;
    private static ReactionTargets targets;
    private static ReactionTargets.Preview preview;
    private static java.lang.reflect.Method send;

    // Session-only fallback for successful Unicode reactions that QQ drops from its catalog.
    static final List<Integer> confirmed = new java.util.concurrent.CopyOnWriteArrayList<>();

    static void remember(int cp) {
        confirmed.remove(Integer.valueOf(cp));
        confirmed.add(0, cp);
        if (confirmed.size() > 8) confirmed.remove(confirmed.size() - 1);
    }

    // QQ's reaction API takes the decimal Unicode code point, not the gallery index.
    static void sendEmoji(Activity activity, Object record, Item item, boolean add)
            throws Exception {
        ClassLoader loader = record.getClass().getClassLoader();
        Class<?> api = findClass("com.tencent.qqnt.aio.adapter.api.IAIOEmoReplyApi", loader);
        Class<?> callback = send.getParameterTypes()[4];
        Class<?> route = findClass("com.tencent.mobileqq.qroute.QRoute", loader);
        Object service = route.getMethod("api", Class.class).invoke(null, api);
        Context app = activity.getApplicationContext();
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        java.util.concurrent.atomic.AtomicBoolean done =
                new java.util.concurrent.atomic.AtomicBoolean();
        Runnable timeout =
                () -> {
                    if (!done.get()) toast(app, "未收到 QQ 回调，请先检查原消息");
                };
        Object listener =
                java.lang.reflect.Proxy.newProxyInstance(
                        callback.getClassLoader(),
                        new Class<?>[] {callback},
                        (proxy, method, args) -> {
                            switch (method.getName()) {
                                case "equals":
                                    return proxy == args[0];
                                case "hashCode":
                                    return System.identityHashCode(proxy);
                                case "toString":
                                    return "EmojiReactionCallback";
                                case "onSetMsgEmojiLikes":
                                    if (!done.compareAndSet(false, true)) return null;
                                    main.removeCallbacks(timeout);
                                    int result = (int) args[0];
                                    String text =
                                            result == 0
                                                    ? (add ? "QQ 已接受回应" : "QQ 已接受取消回应")
                                                    : "QQ 返回错误码 " + result;
                                    main.post(
                                            () -> {
                                                if (result == 0 && add && item.extended)
                                                    remember(item.id);
                                                toast(app, item.name + " · " + text);
                                            });
                                    break;
                            }
                            return null;
                        });
        send.invoke(service, record, Integer.toString(item.id), 2, add, listener);
        if (!done.get()) main.postDelayed(timeout, 12000);
    }

    static boolean reacted(Object record, int id) {
        Object list = getObjectField(record, "emojiLikesList");
        if (list instanceof List)
            for (Object entry : (List<?>) list) {
                if (entry != null
                        && ((Number) callMethod(entry, "getEmojiType")).intValue() == 2
                        && Integer.toString(id).equals(callMethod(entry, "getEmojiId")))
                    return (boolean) callMethod(entry, "getIsClicked");
            }
        return false;
    }

    static Activity activity(Context context) {
        for (int i = 0; context instanceof ContextWrapper && i < 16; i++) {
            if (context instanceof Activity) return (Activity) context;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    // Only the native adapter is extended. QQ owns the popup, its anchor and animations.
    private static final Map<Object, Catalog> catalogs =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final String TAG = "io.github.lifelikelemon.hook.cell";
    static Class<?> info;

    static void install(
            ClassLoader loader, Context context, java.util.function.BooleanSupplier enabled)
            throws ReflectiveOperationException {
        info = findClass("com.tencent.mobileqq.emoticonview.SystemAndEmojiEmoticonInfo", loader);
        faces = findClass("com.tencent.mobileqq.emoticon.QQSysFaceUtil", loader);
        send = ReactionTargets.sender(loader);
        if (findClassIfExists(UI + "MoreAdapter", loader) == null) {
            LegacyReactions.install(loader, enabled);
        } else {
            targets = new ReactionTargets(loader);
            installPanel(loader, context, enabled);
        }
        try {
            preview = new ReactionTargets.Preview(loader);
            installPreview(loader, context, enabled);
        } catch (ReflectiveOperationException | LinkageError error) {
            log(error);
        }
    }

    private static void installPanel(
            ClassLoader loader, Context context, java.util.function.BooleanSupplier enabled) {
        Class<?> adapter = targets.adapter;
        Class<?> cellHolder = targets.holder;
        findAndHookMethod(
                adapter,
                "onBindViewHolder",
                findClass("androidx.recyclerview.widget.RecyclerView$ViewHolder", loader),
                int.class,
                new XC_MethodHook() {
                    protected void afterHookedMethod(MethodHookParam p) {
                        if (p.hasThrowable()) return;
                        try {
                            Object holder = p.args[0], owner = p.thisObject;
                            Catalog data = catalogs.get(owner);
                            if (cellHolder.isInstance(holder)) {
                                Object[] cells = (Object[]) getObjectField(holder, targets.cells);
                                int start = (int) p.args[1] * cells.length;
                                LinearLayout row =
                                        (LinearLayout) getObjectField(holder, targets.container);
                                View previous = row.findViewWithTag(SEARCH_TAG);
                                if (previous != null) row.removeView(previous);
                                for (Object cell : cells) clearBinding((FrameLayout) cell);
                                if (data != null && start == data.searchAt) {
                                    bindSearch(row, cells);
                                    return;
                                }
                                for (int i = 0; i < cells.length; i++) {
                                    FrameLayout cell = (FrameLayout) cells[i];
                                    if (data == null) continue;
                                    Item x = data.extra.get(start + i);
                                    if (x == null) continue;
                                    TextView t = new TextView(cell.getContext());
                                    t.setTag(TAG);
                                    t.setGravity(Gravity.CENTER);
                                    t.setIncludeFontPadding(false);
                                    t.setTextSize(x.type == 2 ? 24 : 10);
                                    t.setText(x.name);
                                    t.setContentDescription(x.name);
                                    if (x.type == 1) {
                                        Drawable face = drawable(x, t);
                                        if (face != null) {
                                            ImageView image = new ImageView(t.getContext());
                                            image.setTag(TAG);
                                            image.setContentDescription(x.name);
                                            image.setImageDrawable(face);
                                            bindCell(cell, image, owner, data, x);
                                            continue;
                                        }
                                    }
                                    bindCell(cell, t, owner, data, x);
                                }
                            }
                        } catch (Throwable e) {
                            log(e);
                        }
                    }
                });
        findAndHookMethod(
                adapter,
                targets.submit,
                List.class,
                new XC_MethodHook() {
                    protected void beforeHookedMethod(MethodHookParam p) {
                        Catalog current = catalogs.get(p.thisObject);
                        if (current != null && current.updating) return;
                        catalogs.remove(p.thisObject);
                        if (!enabled.getAsBoolean() || !(p.args[0] instanceof List)) return;
                        try {
                            int columns = getIntField(p.thisObject, targets.columns);
                            if (columns < 1 || columns > 32) return;
                            List<?> initial = (List<?>) p.args[0];
                            if (initial.isEmpty()) return;
                            SharedPreferences preferences = prefs(context);
                            Catalog data = new Catalog();
                            ArrayList<Object> extended = data.extend(initial, columns, preferences);
                            catalogs.put(p.thisObject, data);
                            p.args[0] = extended;
                        } catch (Throwable e) {
                            log(e);
                        }
                    }
                });
        guardIme();
        Class<?> recycler = findClass("androidx.recyclerview.widget.RecyclerView", loader);
        findAndHookMethod(
                targets.popup,
                targets.show,
                new XC_MethodHook() {
                    protected void afterHookedMethod(MethodHookParam p) {
                        if (p.hasThrowable() || !enabled.getAsBoolean()) return;
                        try {
                            PopupWindow window =
                                    (PopupWindow) callMethod(p.thisObject, targets.getWindow);
                            if (!window.isShowing()
                                    || !(window.getContentView() instanceof FrameLayout)) return;
                            FrameLayout root = (FrameLayout) window.getContentView();
                            for (int i = 0; i < root.getChildCount(); i++) {
                                View list = root.getChildAt(i);
                                if (!recycler.isInstance(list)) continue;
                                Object owner = callMethod(list, "getAdapter");
                                if (!adapter.isInstance(owner)) continue;
                                SearchBar.attach(root, list, window, owner, p.thisObject);
                                break;
                            }
                        } catch (Throwable e) {
                            log(e);
                        }
                    }
                });
    }

    private static void installPreview(
            ClassLoader loader, Context context, java.util.function.BooleanSupplier enabled) {
        Class<?> recent = preview.recent;
        Class<?> constants = findClass("com.tencent.mobileqq.text.EmotcationConstants", loader);
        Class<?> row = preview.row;
        installPreviewIcons(context, row, enabled);
        findAndHookMethod(
                recent,
                preview.shortcuts,
                int.class,
                Integer.class,
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        if (p.hasThrowable()
                                || !enabled.getAsBoolean()
                                || !(p.getResult() instanceof List)) return;
                        try {
                            List<?> original = (List<?>) p.getResult();
                            int limit = (Integer) p.args[0];
                            if (limit <= 0) return;
                            int count = getStaticIntField(constants, "VALID_EMOJI_COUNT");
                            int[] codes = (int[]) getStaticObjectField(constants, "EMOJI_CODES");
                            List<Object> out = new ArrayList<>();
                            Set<String> seen = new HashSet<>();
                            List<?> all = null;
                            if (!confirmed.isEmpty()) {
                                all =
                                        (List<?>)
                                                callMethod(
                                                        p.thisObject, preview.history, p.args[1]);
                                Set<Integer> known = new HashSet<>();
                                for (Object entry : all)
                                    if ((int) callMethod(entry, preview.type) == 2)
                                        known.add(
                                                previewCode(
                                                        (int) callMethod(entry, "getCode"), codes));
                                for (int cp : confirmed) {
                                    if (out.size() >= limit) break;
                                    if (!known.contains(cp) && seen.add("2-" + cp))
                                        out.add(previewRow(row, cp));
                                }
                            }
                            appendPreview(out, original, limit, count, codes, seen, row);
                            if (out.size() < limit) {
                                if (all == null)
                                    all =
                                            (List<?>)
                                                    callMethod(
                                                            p.thisObject,
                                                            preview.history,
                                                            p.args[1]);
                                appendPreview(out, all, limit, count, codes, seen, row);
                            }
                            if (!out.isEmpty() && !out.equals(original)) p.setResult(out);
                        } catch (Throwable e) {
                            log(e);
                        }
                    }
                });
    }

    // Only mark new objects made for the quick menu. Never mutate QQ's history.
    static final Map<Object, Item> previewItems = Collections.synchronizedMap(new WeakHashMap<>());

    static Object previewRow(Class<?> row, int cp) {
        String glyph = new String(Character.toChars(cp));
        Object entry = newInstance(row, 2, cp, glyph);
        Item item = new Item(2, cp, cp, glyph);
        item.extended = true;
        previewItems.put(entry, item);
        return entry;
    }

    static int previewCode(int code, int[] codes) {
        return code >= 0 && code < codes.length ? codes[code] : code;
    }

    static void appendPreview(
            List<Object> out,
            List<?> candidates,
            int limit,
            int count,
            int[] codes,
            Set<String> seen,
            Class<?> row) {
        for (Object entry : candidates) {
            if (out.size() >= limit) break;
            if (entry == null) continue;
            try {
                int type = (int) callMethod(entry, preview.type),
                        code = (int) callMethod(entry, "getCode");
                if (code < 0) continue;
                int id = type == 2 ? previewCode(code, codes) : code;
                String key = type + "-" + id;
                if (seen.contains(key)) continue;
                if (type == 2 && (code >= count || callMethod(entry, preview.icon) == null)) {
                    if (!valid(id)) continue;
                    entry = previewRow(row, id);
                } else if (type != 2 && callMethod(entry, preview.icon) == null) continue;
                out.add(entry);
                seen.add(key);
            } catch (Throwable ignored) {
                // Skip stale resource references.
            }
        }
    }

    static Drawable previewIcon(Context context, String glyph) {
        android.content.res.Resources res = context.getResources();
        int side = Math.max(1, Math.round(32 * res.getDisplayMetrics().density));
        android.graphics.Bitmap bitmap =
                android.graphics.Bitmap.createBitmap(
                        side, side, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setTextAlign(android.graphics.Paint.Align.CENTER);
        paint.setTextSize(side * 0.82f);
        if (!UCharacter.hasBinaryProperty(glyph.codePointAt(0), UProperty.EMOJI_PRESENTATION))
            glyph += "\ufe0f";
        float width = paint.measureText(glyph);
        if (width > side) paint.setTextSize(paint.getTextSize() * side / width);
        new android.graphics.Canvas(bitmap)
                .drawText(glyph, side / 2f, (side - paint.ascent() - paint.descent()) / 2f, paint);
        return new android.graphics.drawable.BitmapDrawable(res, bitmap);
    }

    static void installPreviewIcons(
            Context context, Class<?> row, java.util.function.BooleanSupplier enabled) {
        for (ReactionTargets.Menu menu : preview.menus) {
            XposedBridge.hookMethod(
                    menu.click,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            Item item = previewItems.get(p.args[p.args.length - 1]);
                            if (item == null) return;
                            // A synthetic row must never enter QQ's local-index conversion.
                            p.setResult(null);
                            if (!enabled.getAsBoolean()) return;
                            try {
                                Object owner = p.args[0], msg = getObjectField(owner, menu.message);
                                if (msg == null || (boolean) callMethod(owner, menu.blocked, msg))
                                    return;
                                Activity host =
                                        activity((Context) getObjectField(owner, menu.context));
                                if (host == null && p.args[1] instanceof View)
                                    host = activity(((View) p.args[1]).getContext());
                                if (host == null || host.isFinishing() || host.isDestroyed())
                                    return;
                                Object record = callMethod(msg, "getMsgRecord");
                                sendEmoji(host, record, item, !reacted(record, item.id));
                            } catch (Throwable error) {
                                log(error);
                                toast(context, "操作回应失败");
                            }
                        }
                    });
        }
        if (preview.label != null)
            XposedBridge.hookMethod(
                    preview.label,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            Item item = previewItems.get(p.args[0]);
                            if (item != null) p.setResult(item.name);
                        }
                    });
        findAndHookMethod(
                row,
                preview.icon,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        Item item = previewItems.get(p.thisObject);
                        if (item != null) p.setResult(previewIcon(context, item.name));
                    }
                });
    }

    // Only ignore QQ's automatic menu collapse during the IME handoff for this popup.
    // Android back/outside taps and other windows still dismiss normally.
    static void guardIme() {
        XC_MethodHook guard =
                new XC_MethodHook() {
                    protected void beforeHookedMethod(MethodHookParam p) {
                        SearchBar bar = active.get();
                        if (bar == null || !bar.protecting()) return;
                        Object wrapper = p.thisObject;
                        if (targets.panel.isInstance(wrapper))
                            wrapper = getObjectField(wrapper, targets.panelWindow);
                        if (wrapper != bar.wrapper) return;
                        p.setResult(null);
                        XposedBridge.log(
                                "CustomEmojiReaction: retained reaction panel during IME"
                                    + " transition");
                    }
                };
        findAndHookMethod(targets.panel, "dismiss", guard);
        findAndHookMethod(targets.popup, targets.dismiss, guard);
    }

    static java.lang.ref.WeakReference<SearchBar> active = new java.lang.ref.WeakReference<>(null);
    static final String SEARCH_TAG = TAG + ".search";

    static SearchBar barFor(View v) {
        ViewParent parent = v.getParent();
        while (parent instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) parent;
            for (int j = 0; j < g.getChildCount(); j++)
                if (g.getChildAt(j) instanceof SearchBar) return (SearchBar) g.getChildAt(j);
            parent = g.getParent();
        }
        return null;
    }

    static void bindSearch(LinearLayout row, Object[] cells) {
        bindSearch(
                row,
                cells,
                v -> {
                    SearchBar bar = barFor(v);
                    if (bar != null) bar.begin();
                });
    }

    static void bindSearch(LinearLayout row, Object[] cells, View.OnClickListener begin) {
        for (Object cell : cells) ((View) cell).setVisibility(View.GONE);
        Context ctx = row.getContext();
        float d = row.getResources().getDisplayMetrics().density;
        boolean dark =
                (row.getResources().getConfiguration().uiMode
                                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                        == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        TextView button = new TextView(ctx);
        LinearLayout section = new LinearLayout(ctx);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setTag(SEARCH_TAG);
        View divider = new View(ctx);
        divider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        divider.setBackgroundColor(dark ? 0x38ffffff : 0x25000000);
        section.addView(
                divider, new LinearLayout.LayoutParams(-1, Math.max(1, Math.round(0.75f * d))));
        button.setText("搜索表情、编号或 Emoji");
        button.setTextSize(14);
        int color = dark ? 0xffcdd4df : 0xff505c6e;
        button.setTextColor(color);
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setPadding((int) (10 * d), 0, 0, 0);
        button.setSingleLine();
        Drawable icon = ctx.getDrawable(android.R.drawable.ic_menu_search);
        if (icon != null) {
            icon = icon.mutate();
            icon.setTint(color);
            icon.setBounds(0, 0, (int) (22 * d), (int) (22 * d));
            button.setCompoundDrawables(icon, null, null, null);
            button.setCompoundDrawablePadding((int) (6 * d));
        }
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(12 * d);
        bg.setColor(dark ? 0xff33363d : 0xffeef1f6);
        button.setBackground(bg);
        button.setOnClickListener(begin);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, (int) (46 * d));
        lp.topMargin = Math.round(8 * d);
        section.addView(button, lp);
        LinearLayout.LayoutParams outer = new LinearLayout.LayoutParams(-1, -2);
        outer.setMargins(
                Math.round(6 * d), Math.round(6 * d), Math.round(6 * d), Math.round(3 * d));
        row.addView(section, outer);
    }

    private static class SearchBar extends LinearLayout {
        final PopupWindow window;
        final Object owner;
        final View list;
        final int previousMargin, originalMode, originalSoftInput;
        final boolean originalFocus;
        final EditText input;
        final TextView clear;
        boolean editing, detached;
        Object wrapper;
        long protectedUntil;

        boolean protecting() {
            return editing
                    && !detached
                    && window.isShowing()
                    && android.os.SystemClock.uptimeMillis() < protectedUntil;
        }

        final Runnable filter = () -> apply(true);

        int dp(int n) {
            return Math.round(n * getResources().getDisplayMetrics().density);
        }

        static void attach(
                FrameLayout root, View list, PopupWindow window, Object owner, Object wrapper) {
            for (int i = root.getChildCount() - 1; i >= 0; i--) {
                View child = root.getChildAt(i);
                if (child instanceof SearchBar) {
                    SearchBar old = (SearchBar) child;
                    if (!old.detached && old.owner == owner) return;
                    root.removeViewAt(i);
                }
            }
            SearchBar bar = new SearchBar(list, window, owner);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, bar.dp(46), Gravity.TOP);
            lp.setMargins(bar.dp(10), bar.dp(6), bar.dp(10), 0);
            bar.wrapper = wrapper;
            bar.setVisibility(GONE);
            root.addView(bar, lp);
        }

        void margin(int top) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) list.getLayoutParams();
            lp.topMargin = top;
            list.setLayoutParams(lp);
        }

        SearchBar(View view, PopupWindow popup, Object adapter) {
            super(view.getContext());
            list = view;
            window = popup;
            owner = adapter;
            originalFocus = window.isFocusable();
            originalMode = window.getInputMethodMode();
            originalSoftInput = window.getSoftInputMode();
            previousMargin = ((FrameLayout.LayoutParams) list.getLayoutParams()).topMargin;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            boolean night =
                    (getResources().getConfiguration().uiMode
                                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                            == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            int ink = night ? 0xfff1f3f7 : 0xff181c24, sub = night ? 0xffbcc2cf : 0xff626b79;
            android.graphics.drawable.GradientDrawable bg =
                    new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(dp(13));
            bg.setColor(night ? 0xff33363d : 0xffeef1f6);
            setBackground(bg);
            ImageView icon = new ImageView(getContext());
            icon.setImageResource(android.R.drawable.ic_menu_search);
            icon.setColorFilter(sub);
            icon.setPadding(dp(9), dp(10), dp(5), dp(10));
            icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(icon, new LayoutParams(dp(38), -1));
            input = new EditText(getContext());
            input.setSingleLine();
            input.setBackground(null);
            input.setPadding(0, 0, 0, 0);
            input.setTextSize(15);
            input.setTextColor(ink);
            input.setHintTextColor(sub);
            input.setHint("搜索表情、编号或 Emoji");
            input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
            input.setFocusableInTouchMode(false);
            input.setFocusable(false);
            addView(input, new LayoutParams(0, -1, 1));
            clear = new TextView(getContext());
            clear.setGravity(Gravity.CENTER);
            clear.setText("×");
            clear.setTextSize(23);
            clear.setTextColor(sub);
            clear.setContentDescription("结束搜索");
            clear.setVisibility(VISIBLE);
            addView(clear, new LayoutParams(dp(44), -1));
            clear.setOnClickListener(
                    v -> {
                        finishInput();
                    });
            setOnClickListener(v -> begin());
            input.setOnClickListener(v -> begin());
            input.setOnEditorActionListener(
                    (v, id, event) -> {
                        protectedUntil = android.os.SystemClock.uptimeMillis() + 900;
                        android.view.inputmethod.InputMethodManager ime =
                                getContext()
                                        .getSystemService(
                                                android.view.inputmethod.InputMethodManager.class);
                        if (ime != null) ime.hideSoftInputFromWindow(input.getWindowToken(), 0);
                        apply(true);
                        return true;
                    });
            input.addTextChangedListener(
                    new TextWatcher() {
                        public void beforeTextChanged(CharSequence s, int a, int b, int d) {}

                        public void onTextChanged(CharSequence s, int a, int b, int d) {}

                        public void afterTextChanged(Editable s) {

                            removeCallbacks(filter);
                            postDelayed(filter, 55);
                        }
                    });
        }

        void begin() {
            if (detached || !window.isShowing()) return;
            protectedUntil = android.os.SystemClock.uptimeMillis() + 1200;
            if (!editing) {
                editing = true;
                active = new java.lang.ref.WeakReference<>(this);
                setVisibility(VISIBLE);
                margin(previousMargin + dp(54));
                apply(true);
                window.setInputMethodMode(PopupWindow.INPUT_METHOD_NEEDED);
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
                window.setFocusable(true);
                window.update();
                input.setFocusableInTouchMode(true);
            }
            input.requestFocus();
            input.postDelayed(
                    () -> {
                        if (!editing || detached) return;
                        android.view.inputmethod.InputMethodManager ime =
                                getContext()
                                        .getSystemService(
                                                android.view.inputmethod.InputMethodManager.class);
                        if (ime != null) ime.showSoftInput(input, 0);
                    },
                    100);
        }

        void finishInput() {
            if (!editing) return;
            editing = false;
            if (active.get() == this) active.clear();
            input.setText("");
            removeCallbacks(filter);
            setVisibility(GONE);
            margin(previousMargin);
            if (!detached) apply(true);
            android.view.inputmethod.InputMethodManager ime =
                    getContext()
                            .getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (ime != null && input.getWindowToken() != null)
                ime.hideSoftInputFromWindow(input.getWindowToken(), 0);
            input.clearFocus();
            input.setFocusable(false);
            window.setFocusable(originalFocus);
            window.setInputMethodMode(originalMode);
            window.setSoftInputMode(originalSoftInput);
            if (window.isShowing() && !detached) window.update();
        }

        void apply(boolean scroll) {
            if (detached || !window.isShowing()) return;
            Catalog data = catalogs.get(owner);
            if (data == null || data.updating) return;
            try {
                if (Boolean.TRUE.equals(callMethod(list, "isComputingLayout"))) {
                    postOnAnimation(filter);
                    return;
                }
                data.updating = true;
                data.searching = editing;
                List<Object> result = data.render(input.getText().toString(), prefs(getContext()));
                callMethod(owner, targets.submit, result);
                if (scroll) callMethod(list, "scrollToPosition", 0);
            } catch (Throwable e) {
                log(e);
            } finally {
                data.updating = false;
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            if (protecting())
                XposedBridge.log(
                        "CustomEmojiReaction: search window detached during IME transition");
            detached = true;
            removeCallbacks(filter);
            finishInput();
            margin(previousMargin);
            super.onDetachedFromWindow();
        }
    }

    private static Object callback(Object adapter) {
        return getObjectField(getObjectField(adapter, targets.listener), targets.delegate);
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("qauxv_custom_reactions", 0);
    }

    static Drawable drawable(Item x, View v) {
        try {
            Drawable d = (Drawable) callStaticMethod(faces, "getFaceDrawable", x.code);
            if (d != null && d.getConstantState() != null)
                d = d.getConstantState().newDrawable(v.getResources()).mutate();
            return d;
        } catch (Throwable e) {
            return null;
        }
    }

    private static void clearBinding(FrameLayout cell) {
        View old = cell.findViewWithTag(TAG);
        if (old == null) return;
        cell.setOnClickListener(null);
        cell.setOnLongClickListener(null);
        cell.setClickable(false);
        cell.setLongClickable(false);
        cell.setContentDescription(null);
        cell.removeView(old);
        cell.getChildAt(0).setVisibility(View.VISIBLE);
    }

    private static void bindCell(FrameLayout cell, View view, Object owner, Catalog data, Item x) {
        // Bind the entire native slot. Its child icon is decorative and never consumes taps.
        view.setClickable(false);
        view.setLongClickable(false);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        cell.setContentDescription(x.name);
        cell.setOnClickListener(
                v -> {
                    if (view.getParent() == cell) react(owner, data, cell, x);
                });
        cell.setOnLongClickListener(
                v -> {
                    if (view.getParent() != cell || catalogs.get(owner) != data) return true;
                    toggle(v.getContext(), x);
                    ViewParent parent = v.getParent();
                    while (parent instanceof ViewGroup) {
                        ViewGroup group = (ViewGroup) parent;
                        for (int j = 0; j < group.getChildCount(); j++) {
                            if (group.getChildAt(j) instanceof SearchBar) {
                                SearchBar bar = (SearchBar) group.getChildAt(j);
                                bar.post(() -> bar.apply(false));
                                return true;
                            }
                        }
                        parent = group.getParent();
                    }
                    return true;
                });
        cell.getChildAt(0).setVisibility(View.INVISIBLE);
        cell.setVisibility(View.VISIBLE);
        int size = Math.round(32 * cell.getResources().getDisplayMetrics().density);
        cell.addView(view, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
    }

    private static LinkedHashSet<String> favorites(Context c) {
        LinkedHashSet<String> stars = new LinkedHashSet<>();
        for (String k : prefs(c).getString("stars", "").split(",")) if (!k.isEmpty()) stars.add(k);
        return stars;
    }

    static void toggle(Context c, Item x) {
        Set<String> stars = favorites(c);
        boolean add = !stars.remove(x.key);
        if (add) stars.add(x.key);
        prefs(c).edit().putString("stars", TextUtils.join(",", stars)).apply();
        toast(c, add ? "已加入收藏" : "已移除收藏");
    }

    private static void react(Object owner, Catalog data, View view, Item item) {
        try {
            if (!view.isAttachedToWindow() || catalogs.get(owner) != data) {
                XposedBridge.log("CustomEmojiReaction: skipped expired cell");
                return;
            }
            Object cb = callback(owner);
            Activity host = activity((Context) getObjectField(cb, targets.context));
            if (host == null) host = activity(view.getContext());
            if (host == null || host.isFinishing() || host.isDestroyed()) {
                XposedBridge.log("CustomEmojiReaction: no active panel activity");
                toast(view.getContext(), "回应面板已失效，请重新打开");
                return;
            }
            SearchBar bar = barFor(view);
            if (bar != null) bar.protectedUntil = 0;
            if (item.type == 1) {
                callMethod(cb, targets.choose, item.type, item.code);
                return;
            }
            Object record = getObjectField(cb, targets.record);
            item.extended = !data.mapped.contains(item.id);
            sendEmoji(host, record, item, !reacted(record, item.id));
            Object popup = getObjectField(cb, targets.window);
            if (popup != null && getObjectField(cb, targets.record) == record)
                callMethod(popup, targets.dismiss);
        } catch (Throwable e) {
            log(e);
            toast(view.getContext(), "操作回应失败");
        }
    }

    static void log(Throwable t) {
        XposedBridge.log("CustomEmojiReaction: " + t.getClass().getName());
    }

    static void toast(Context c, String s) {
        Toast.makeText(c, s, Toast.LENGTH_SHORT).show();
    }

    static boolean valid(int cp) {
        return cp > 0x7f
                && cp <= 0x10ffff
                && UCharacter.hasBinaryProperty(cp, UProperty.EMOJI)
                && !UCharacter.hasBinaryProperty(cp, UProperty.EMOJI_MODIFIER)
                && !(cp >= 0x1f1e6 && cp <= 0x1f1ff);
    }

    static class Item {
        int type, id, code;
        String name, key;
        boolean extended;

        Item(int t, int i, int c, String n) {
            type = t;
            id = i;
            code = c;
            name = n;
            key = t + "-" + i;
        }
    }

    static final class Catalog {
        final List<Item> legacyRecent = new ArrayList<>();
        final Set<Integer> galleryEmoji = new HashSet<>();
        final Set<Integer> mapped = new LinkedHashSet<>();
        final List<Item> qq = new ArrayList<>(), unicode = new ArrayList<>();
        final Map<Integer, Item> extra = new HashMap<>();
        Object blank;
        int columns;

        List<?> original;
        boolean updating;
        int insertAt, recentStart = -1, searchAt = -1, validCount = 247;
        int[] codes = new int[0];
        boolean searching;
        final List<Item> additional = new ArrayList<>();
        final Map<String, Item> index = new HashMap<>();

        ArrayList<Object> extend(List<?> nativeItems, int count, SharedPreferences preferences) {
            columns = count;
            load();
            original = new ArrayList<>(nativeItems);
            blank = newInstance(info, 7, 2, -1, "", false);
            String recent = (String) getStaticObjectField(info, "TITLE_OFTEN");
            Set<Integer> existing = new HashSet<>();
            boolean found = false;
            for (int i = 0; i < original.size(); i++) {
                Object obj = original.get(i);
                if (!info.isInstance(obj)) continue;
                int type = getIntField(obj, "emotionType");
                if (type == 1) existing.add(getIntField(obj, "code"));
                if (type != 3 || i % columns != 0) continue;
                if (found) {
                    insertAt = i;
                    found = false;
                    continue;
                }
                String title = (String) getObjectField(obj, "title");
                if (title != null
                        && (title.equals(recent)
                                || title.contains("最近使用")
                                || title.contains("最近回应"))) {
                    found = true;
                    recentStart = i;
                }
            }
            if (found) insertAt = original.size();
            // A valid local index can still be absent from the stock reaction gallery.
            for (int i = insertAt; i < original.size(); i++) {
                Object obj = original.get(i);
                if (info.isInstance(obj) && getIntField(obj, "emotionType") == 2) {
                    int code = getIntField(obj, "code");
                    if (code >= 0 && code < validCount) galleryEmoji.add(code);
                }
            }
            for (Item x : qq) {
                index.put(x.key, x);
                if (!existing.contains(x.code)) additional.add(x);
            }
            for (Item x : unicode) index.put(x.key, x);
            return render("", preferences);
        }

        ArrayList<Object> render(String text, SharedPreferences preferences) {
            searchAt = -1;
            extra.clear();
            ArrayList<Object> out = new ArrayList<>();
            String s = text.trim().replace("\uFE0F", "");
            if (searching && s.isEmpty()) {
                group(out, "QQ 表情", qq);
                group(out, "Emoji", unicode);
                return out;
            }
            if (!s.isEmpty()) {
                List<Item> results = new ArrayList<>();
                if (valid(s.codePointAt(0))) {
                    if (s.codePointCount(0, s.length()) == 1) {
                        int cp = s.codePointAt(0);
                        results.add(new Item(2, cp, cp, s));
                    }
                } else {
                    String hex = s.replaceFirst("(?i)^U\\+", "");
                    for (Item x : qq)
                        if (x.name.contains(s) || Integer.toString(x.id).equals(s)) results.add(x);
                    for (Item x : unicode)
                        if (Integer.toHexString(x.id).equalsIgnoreCase(hex)
                                || Integer.toString(x.id).equals(s)) results.add(x);
                }
                if (results.isEmpty()) header(out, "没有匹配的表情");
                else group(out, "搜索结果 · " + results.size(), results);
                return out;
            }
            recentRows(out);
            pad(out);
            List<Item> saved = new ArrayList<>();
            for (String key : preferences.getString("stars", "").split(","))
                if (index.containsKey(key)) saved.add(index.get(key));
            Collections.reverse(saved);
            if (saved.isEmpty()) header(out, "我的收藏 · 长按扩展表情收藏");
            else group(out, "我的收藏", saved);
            searchAt = out.size();
            for (int i = 0; i < columns; i++) out.add(blank);
            out.addAll(original.subList(insertAt, original.size()));
            pad(out);
            group(out, "更多 QQ 表情", additional);
            group(out, "全部 Emoji", unicode);
            return out;
        }

        // Preserve native local IDs, but render raw Unicode or extended table offsets ourselves.
        void recentRows(List<Object> out) {
            if (recentStart < 0) {
                if (!confirmed.isEmpty() || !legacyRecent.isEmpty()) {
                    List<Item> local = new ArrayList<>(legacyRecent);
                    for (int cp : confirmed)
                        if (index.containsKey("2-" + cp) && !local.contains(index.get("2-" + cp)))
                            local.add(index.get("2-" + cp));
                    group(out, "最近使用", local);
                }
                return;
            }
            out.addAll(original.subList(0, Math.min(insertAt, recentStart + columns)));
            Set<Integer> seen = new HashSet<>();
            List<Object> nativeCells = new ArrayList<>();
            for (int i = recentStart + columns; i < insertAt; i++) {
                Object obj = original.get(i);
                if (!info.isInstance(obj)) {
                    nativeCells.add(obj);
                    continue;
                }
                int type = getIntField(obj, "emotionType"), code = getIntField(obj, "code");
                if (code < 0) continue;
                if (type == 2) {
                    int cp = code;
                    if (code >= 0 && code < codes.length) cp = codes[code];
                    if (cp >= 0 && valid(cp)) {
                        if (!seen.add(cp)) continue;
                        if (code >= validCount || !galleryEmoji.contains(code)) {
                            Item value = index.get("2-" + cp);
                            if (value == null)
                                value = new Item(2, cp, cp, new String(Character.toChars(cp)));
                            nativeCells.add(value);
                            continue;
                        }
                    }
                }
                nativeCells.add(obj);
            }
            int missing = 0;
            for (int cp : confirmed)
                if (seen.add(cp) && index.containsKey("2-" + cp))
                    nativeCells.add(missing++, index.get("2-" + cp));
            for (Object obj : nativeCells) {
                if (obj instanceof Item) {
                    extra.put(out.size(), (Item) obj);
                    out.add(blank);
                } else out.add(obj);
            }
            pad(out);
        }

        void header(List<Object> out, String name) {
            out.add(newInstance(info, 7, 3, -1, name, false));
            pad(out);
        }

        void pad(List<Object> out) {
            while (out.size() % columns != 0) out.add(blank);
        }

        void group(List<Object> out, String name, List<Item> items) {
            if (items.isEmpty()) return;
            header(out, name);
            for (Item item : items) {
                extra.put(out.size(), item);
                out.add(blank);
            }
            pad(out);
        }

        void load() {
            LinkedHashSet<Integer> ids = new LinkedHashSet<>();
            for (String method : new String[] {"getOrderList", "getFullFaceCodeList"}) {
                try {
                    for (Object o : (List<?>) callStaticMethod(faces, method))
                        if (o instanceof Integer) ids.add((Integer) o);
                } catch (Throwable e) {
                    log(e);
                }
            }
            for (int code : ids)
                try {
                    if (code < 0 || !(Boolean) callStaticMethod(faces, "isValidFaceId", code))
                        continue;
                    int id = (int) callStaticMethod(faces, "convertToServer", code);
                    if (id < 0 || (int) callStaticMethod(faces, "convertToLocal", id) != code)
                        continue;
                    String s = (String) callStaticMethod(faces, "getFaceDescription", code);
                    qq.add(new Item(1, id, code, s == null ? "" : s.replaceFirst("^/", "")));
                } catch (Throwable ignored) {
                }
            try {
                Class<?> constants =
                        findClass(
                                "com.tencent.mobileqq.text.EmotcationConstants",
                                faces.getClassLoader());
                int[] table = (int[]) getStaticObjectField(constants, "EMOJI_CODES");
                int count = getStaticIntField(constants, "VALID_EMOJI_COUNT");
                codes = table;
                validCount = count;
                for (int i = 0; i < Math.min(count, table.length); i++) {
                    int cp = table[i];
                    if (valid(cp) && mapped.add(cp))
                        unicode.add(new Item(2, cp, cp, new String(Character.toChars(cp))));
                }
            } catch (Throwable e) {
                log(e);
            }
            for (int[] range :
                    new int[][] {
                        {0x1f600, 0x1f64f},
                        {0x1f900, 0x1faff},
                        {0x1f000, 0x1f5ff},
                        {0x1f650, 0x1f8ff},
                        {0x80, 0x32ff}
                    })
                for (int i = range[0]; i <= range[1]; i++)
                    if (valid(i) && !mapped.contains(i))
                        unicode.add(new Item(2, i, i, new String(Character.toChars(i))));
        }
    }
}
