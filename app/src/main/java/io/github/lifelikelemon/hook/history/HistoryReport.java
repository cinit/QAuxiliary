/*
 * QAuxiliary - An Xposed module for QQ/TIM
 * Copyright (C) 2019-2026 QAuxiliary developers
 * https://github.com/cinit/QAuxiliary
 *
 * This software is an opensource software: you can redistribute it
 * and/or modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation; either
 * version 3 of the License, or any later version as published
 * by QAuxiliary contributors.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the General Public License
 * along with this software.
 * If not, see
 * <https://github.com/cinit/QAuxiliary/blob/master/LICENSE.md>.
 */

package io.github.lifelikelemon.hook.history;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import io.github.qauxv.BuildConfig;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** Separate manual transcripts and optional, metadata-only diagnostics at the file boundary. */
final class HistoryReport {
    private static final String PREFIX = "QAuxiliary · ";

    static String header(String task) {
        return PREFIX + task + "\n模块版本 " + BuildConfig.VERSION_NAME + "\n";
    }

    static String save(ContentResolver resolver, String report, BooleanSupplier allowed) {
        if (Build.VERSION.SDK_INT < 29 || report == null || !allowed.getAsBoolean()) return null;
        int newline = report.indexOf('\n');
        if (newline < 0 || newline > 48) return null;
        String first = report.substring(0, newline);
        String name;
        if (first.equals(PREFIX + "预检") || first.equals(PREFIX + "补齐")) {
            name = first.substring(PREFIX.length());
        } else if (first.matches("P(?:2\\.[34](?:\\.1)?|3\\.(?:0(?:\\.[1-4])?|1(?:\\.1)?)) · (预检|补齐)")) {
            // Keep the original label when saving reports created by earlier builds.
            name = first.replace(" · ", "-");
        } else if (first.matches("P2(?:\\.[12])? · 最近一次任务")) {
            name = first.substring(0, first.indexOf(' '));
        } else {
            return null;
        }
        return write(resolver, "QA-history-" + name, timestamp(), allowed,
                file -> file.write(report.getBytes(StandardCharsets.UTF_8)));
    }

    static final class Export {
        final String chatPath;
        final String reportPath;

        Export(String chatPath, String reportPath) {
            this.chatPath = chatPath;
            this.reportPath = reportPath;
        }
    }

    // Only called after explicit TXT export. A failed report must not cause the chat to be written twice.
    static Export export(ContentResolver resolver, HistoryTranscript.Result chat, boolean fixed,
            boolean preview, boolean saveReport, BooleanSupplier allowed) {
        if (Build.VERSION.SDK_INT < 29 || !allowed.getAsBoolean()) return new Export(null, null);
        String stamp = timestamp();
        String path = saveChat(resolver, chat, stamp, allowed);
        if (!saveReport || !allowed.getAsBoolean()) return new Export(path, null);
        String diagnostic = chat.diagnostic(path != null) + "导出入口 " + (fixed ? "本次补齐" : "独立查询")
                + (preview ? " · 预览列表" : " · 直接导出") + "\n";
        String report = write(resolver, "QA-history-导出", stamp, allowed,
                file -> file.write(diagnostic.getBytes(StandardCharsets.UTF_8)));
        return new Export(path, report);
    }

    private static String saveChat(ContentResolver resolver, HistoryTranscript.Result chat, String stamp, BooleanSupplier allowed) {
        if (Build.VERSION.SDK_INT < 29 || chat.lines.isEmpty() || !allowed.getAsBoolean()) return null;
        return write(resolver, "QA-chat", stamp, allowed, file -> {
            String header = "群聊记录（本机可见）\n" + chat.range + "\n共 " + chat.lines.size() + " 条\n";
            file.write(header.getBytes(StandardCharsets.UTF_8));
            for (String line : chat.lines) {
                file.write(("\n" + line + "\n").getBytes(StandardCharsets.UTF_8));
            }
        });
    }

    private interface Writer {
        void write(OutputStream stream) throws IOException;
    }

    private static String timestamp() {
        return new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(new Date());
    }

    private static String write(ContentResolver resolver, String prefix, String timestamp,
            BooleanSupplier allowed, Writer writer) {
        String name = prefix + "-" + timestamp + ".txt";
        String path = Environment.DIRECTORY_DOWNLOADS + "/QAuxiliary/";
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, path);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = null;
        boolean published = false;
        try {
            uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return null;
            try (OutputStream file = resolver.openOutputStream(uri, "w")) {
                if (file == null) return null;
                BufferedOutputStream buffer = new BufferedOutputStream(file);
                writer.write(buffer);
                buffer.flush();
            }
            if (!allowed.getAsBoolean()) return null;
            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            published = resolver.update(uri, values, null, null) == 1;
            return published ? path + name : null;
        } catch (IOException | RuntimeException e) {
            return null;
        } finally {
            if (!published && uri != null) {
                try {
                    resolver.delete(uri, null, null);
                } catch (RuntimeException ignored) {
                    // Only the pending row created by this export can be touched.
                }
            }
        }
    }
}
