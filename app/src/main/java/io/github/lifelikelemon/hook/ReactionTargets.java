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

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

/** Resolve QQ members once, before installing any hooks. Reject ambiguous shapes. */
final class ReactionTargets {
    final Class<?> adapter, holder, panel, popup;
    final String columns,
            cells,
            container,
            listener,
            delegate,
            context,
            record,
            window,
            panelWindow;
    final String submit, choose, getWindow, show, dismiss;

    ReactionTargets(ClassLoader loader) throws ReflectiveOperationException {
        String ui = ReactionPicker.UI;
        adapter = loader.loadClass(ui + "MoreAdapter");
        panel = loader.loadClass(ui + "MorePanel");
        popup = loader.loadClass(ui + "PopupWindow");
        Class<?> msg = loader.loadClass("com.tencent.qqnt.kernel.nativeinterface.MsgRecord");
        Class<?> cellArray =
                java.lang.reflect.Array.newInstance(loader.loadClass(ui + "MoreAdapter$EmoView"), 0)
                        .getClass();
        holder = nested(adapter, cellArray);
        cells = field(holder, cellArray);
        container = field(holder, LinearLayout.class);
        columns = field(adapter, int.class);
        submit = method(adapter, void.class, List.class);
        panelWindow = field(panel, popup);
        getWindow = method(popup, PopupWindow.class);
        // Two no-arg void methods wrap dismiss and showAtLocation. Only dismiss
        // has the same two name candidates across the inspected DEX files.
        dismiss =
                unique(
                                popup.getDeclaredMethods(),
                                m ->
                                        !Modifier.isStatic(m.getModifiers())
                                                && (m.getName().equals("d")
                                                        || m.getName().equals("b"))
                                                && matches(m, void.class, new Class<?>[0]))
                        .getName();
        show = other(popup, dismiss, void.class);
        Class<?> action = nested(panel, msg);
        context = field(action, Context.class);
        record = field(action, msg);
        window = field(action, popup);
        choose = method(action, void.class, int.class, int.class);
        Class<?> callback =
                unique(action.getInterfaces(), i -> hasMethod(i, void.class, int.class, int.class));
        Class<?> relay = nested(panel, callback, action);
        delegate = field(relay, callback);
        Class<?> sink =
                unique(relay.getInterfaces(), i -> i.getName().startsWith(adapter.getName() + "$"));
        listener = field(adapter, sink);
    }

    static Method sender(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> msg = loader.loadClass("com.tencent.qqnt.kernel.nativeinterface.MsgRecord");
        Class<?> api = loader.loadClass("com.tencent.qqnt.aio.adapter.api.IAIOEmoReplyApi");
        Method send =
                unique(
                        api.getDeclaredMethods(),
                        m -> {
                            Class<?>[] args = m.getParameterTypes();
                            return m.getName().equals("setEmojiLikes")
                                    && m.getReturnType() == void.class
                                    && args.length == 5
                                    && args[0] == msg
                                    && args[1] == String.class
                                    && args[2] == int.class
                                    && args[3] == boolean.class
                                    && args[4].isInterface()
                                    && hasMethod(args[4], void.class, int.class, String.class);
                        });
        send.getParameterTypes()[4].getMethod("onSetMsgEmojiLikes", int.class, String.class);
        msg.getDeclaredField("emojiLikesList");
        loader.loadClass("com.tencent.mobileqq.emoticonview.SystemAndEmojiEmoticonInfo")
                .getDeclaredConstructor(
                        int.class, int.class, int.class, String.class, boolean.class);
        return send;
    }

    static final class Menu {
        final String context, message, blocked;
        final Method click;

        Menu(Class<?> menu, Class<?> row, Class<?> msg) throws ReflectiveOperationException {
            message = field(menu, msg);
            context = field(menu, Context.class);
            blocked = method(menu, boolean.class, msg);
            // Older menus pass only the owner and emotion, without an ImageView.
            click =
                    unique(
                            menu.getDeclaredMethods(),
                            m ->
                                    Modifier.isStatic(m.getModifiers())
                                            && (matches(
                                                            m,
                                                            void.class,
                                                            new Class<?>[] {
                                                                menu, ImageView.class, row
                                                            })
                                                    || matches(
                                                            m,
                                                            void.class,
                                                            new Class<?>[] {menu, row})));
        }
    }

    static final class Preview {
        final Class<?> recent, row;
        final String shortcuts, history, type, icon;
        final Method label;
        final List<Menu> menus = new java.util.ArrayList<>();

        Preview(ClassLoader loader) throws ReflectiveOperationException {
            row = loader.loadClass("com.tencent.qqnt.emotion.info.SystemAndEmojiEmotionInfo");
            row.getDeclaredConstructor(int.class, int.class, String.class);
            Class<?> msg = loader.loadClass("com.tencent.mobileqq.aio.msg.AIOMsgItem");
            for (String pkg : new String[] {"api.impl", "menu.ui"}) {
                Class<?> menu =
                        optional(loader, "com.tencent.qqnt.aio." + pkg + ".EmotionMenusCreator");
                if (menu != null) menus.add(new Menu(menu, row, msg));
            }
            if (menus.isEmpty()) throw new ClassNotFoundException("EmotionMenusCreator");
            type = other(row, named(row, "getCode", int.class), int.class);
            icon =
                    unique(
                                    row.getDeclaredMethods(),
                                    m ->
                                            !Modifier.isStatic(m.getModifiers())
                                                    && (m.getName().equals("a")
                                                            || m.getName().equals("n"))
                                                    && matches(m, Drawable.class, new Class<?>[0]))
                            .getName();
            // R8 repackaged this class in some releases. Validate both list methods.
            Class<?> source = null;
            for (String name :
                    new String[] {
                        "com.tencent.qqnt.aio.emoReply.c",
                        "com.tencent.qqnt.aio.h.c",
                        "com.tencent.qqnt.aio.i.c",
                        "com.tencent.qqnt.aio.g.a",
                        "yl6.c",
                        "pm6.c"
                    }) {
                Class<?> candidate = optional(loader, name);
                if (candidate != null
                        && hasMethod(candidate, List.class, int.class, Integer.class)
                        && hasMethod(candidate, List.class, Integer.class)
                        && hasMethod(candidate, void.class, row)) {
                    if (source != null) throw new NoSuchMethodException("Ambiguous recent list");
                    source = candidate;
                }
            }
            if (source == null) throw new ClassNotFoundException("Reaction history");
            recent = source;
            shortcuts = method(recent, List.class, int.class, Integer.class);
            history = method(recent, List.class, Integer.class);
            Class<?> labels = optional(loader, "com.tencent.qqnt.emotion.data.b$a");
            if (labels == null) labels = optional(loader, "com.tencent.qqnt.emotion.d.b$a");
            label =
                    labels == null || !hasMethod(labels, String.class, row)
                            ? null
                            : labels.getDeclaredMethod(method(labels, String.class, row), row);
        }
    }

    private static Class<?> optional(ClassLoader loader, String name) {
        try {
            return loader.loadClass(name);
        } catch (ClassNotFoundException missing) {
            return null;
        }
    }

    static <T> T unique(T[] values, Predicate<T> matches) throws NoSuchFieldException {
        T found = null;
        for (T value : values)
            if (matches.test(value)) {
                if (found != null)
                    throw new NoSuchFieldException(
                            "Ambiguous reaction target: " + found + " and " + value);
                found = value;
            }
        if (found == null) throw new NoSuchFieldException("Missing reaction target");
        return found;
    }

    static boolean hasMethod(Class<?> owner, Class<?> result, Class<?>... args) {
        for (Method m : owner.getDeclaredMethods()) if (matches(m, result, args)) return true;
        return false;
    }

    private static boolean matches(Method m, Class<?> result, Class<?>[] args) {
        return !m.isBridge()
                && m.getReturnType() == result
                && Arrays.equals(m.getParameterTypes(), args);
    }

    static String method(Class<?> owner, Class<?> result, Class<?>... args)
            throws ReflectiveOperationException {
        return unique(owner.getDeclaredMethods(), m -> matches(m, result, args)).getName();
    }

    private static String other(Class<?> owner, String excluded, Class<?> result)
            throws ReflectiveOperationException {
        return unique(
                        owner.getDeclaredMethods(),
                        m ->
                                !Modifier.isStatic(m.getModifiers())
                                        && !m.getName().equals(excluded)
                                        && m.getParameterTypes().length == 0
                                        && m.getReturnType() == result)
                .getName();
    }

    private static String named(Class<?> owner, String name, Class<?> result)
            throws ReflectiveOperationException {
        Method m = owner.getDeclaredMethod(name);
        if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != result)
            throw new NoSuchMethodException(m.toString());
        return name;
    }

    private static boolean instanceOfType(Field f, Class<?> type) {
        return !Modifier.isStatic(f.getModifiers()) && f.getType() == type;
    }

    static String field(Class<?> owner, Class<?> type) throws ReflectiveOperationException {
        return unique(owner.getDeclaredFields(), f -> instanceOfType(f, type)).getName();
    }

    private static Class<?> nested(Class<?> owner, Class<?> type, Class<?>... skip)
            throws ReflectiveOperationException {
        return unique(
                owner.getDeclaredClasses(),
                c -> {
                    if (Arrays.asList(skip).contains(c)) return false;
                    for (Field f : c.getDeclaredFields()) if (instanceOfType(f, type)) return true;
                    return false;
                });
    }
}
