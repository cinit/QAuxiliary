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


import com.tencent.qqnt.kernel.nativeinterface.MsgElement;
import com.tencent.qqnt.kernel.nativeinterface.MsgRecord;
import com.tencent.qqnt.kernel.nativeinterface.ReplyElement;
import io.github.lifelikelemon.hook.history.HistoryScan.Row;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** A transient local selection. Never put its rows or rendered lines in the diagnostic log. */
final class HistoryTranscript {
    private static final int MAX_ROWS = 50000;
    private static final int MAX_CHARS = 8000000;

    static final class Result {
        final String range;
        final List<String> lines;

        final String summary;
        private final String details;

        private Result(String range, List<String> lines, String summary, String details) {
            this.range = range;
            this.lines = lines;
            this.summary = summary;
            this.details = details;
        }

        String diagnostic(boolean saved) {
            String state = saved ? "成功" : lines.isEmpty() ? "无可导出记录" : "写入失败";
            return HistoryReport.header("导出") + "状态 " + state + "\n选择范围 " + range + "\n" + summary
                    + "\n实际导出 " + (saved ? lines.size() : 0) + " 条\n" + details + "\n";
        }
    }

    private static final class Message {
        final Row row;
        final String author;
        final String body;
        boolean reply;
        long target;
        long targetSeq;
        int index;

        Message(Row row, String author, String body) {
            this.row = row;
            this.author = author;
            this.body = body;
        }
    }

    private final HistoryLocalText localText = new HistoryLocalText();
    private final String group;

    private final long start;
    private final long end;
    private final boolean numbers;
    private final boolean replies;
    private final boolean tips;
    private final Set<Long> seen = new HashSet<>();
    private final List<Message> messages = new ArrayList<>();
    private int chars;
    private int scanned;
    private int invalid;
    private int outside;
    private int duplicates;
    private int systemHidden;
    private int recallsHidden;
    private int unknownMessages;
    private int unknownElements;
    private final Map<String, Integer> structures = new LinkedHashMap<>();
    private final Map<String, Integer> specialTypes = new LinkedHashMap<>();
    private final Map<String, Integer> unknownTypes = new LinkedHashMap<>();
    Row cursor;
    boolean done;

    HistoryTranscript(String group, long start, long end, boolean numbers, boolean replies, boolean tips) {
        if (start > end) throw new IllegalArgumentException();
        this.group = group;
        this.start = start;
        this.end = end;
        this.numbers = numbers;
        this.replies = replies;
        this.tips = tips;
    }

    private String author(MsgRecord msg) {
        String value = msg.getSendMemberName();
        if (value == null || value.trim().isEmpty()) value = msg.getSendNickName();
        long uin = msg.getSenderUin();
        String name = value == null ? "" : value.replace('\n', ' ').replace('\r', ' ').trim();
        if (name.isEmpty() || name.equals(Long.toString(uin)) || name.equals(msg.getSenderUid())) name = "群成员";
        if (name.length() > 256) name = "群成员";
        return numbers && uin > 0 ? name + "（" + uin + "）" : name;
    }

    private static String content(MsgElement item) {
        if (item.getTextElement() != null) {
            String text = item.getTextElement().getContent();
            return text == null ? "" : text;
        }
        if (item.getPicElement() != null) return "[图片]";
        if (item.getPttElement() != null) return "[语音]";
        if (item.getVideoElement() != null) return "[视频]";
        if (item.getFileElement() != null) return "[文件]";
        if (item.getFaceElement() != null) {
            String face = item.getFaceElement().getFaceText();
            return face == null || face.isEmpty() ? "[表情]" : face;
        }
        if (item.getMarketFaceElement() != null) return "[动画表情]";
        if (item.getArkElement() != null) return "[卡片]";
        return null;
    }

    // Inspect only the public element slots of an otherwise unsupported message.
    // Never stringify a payload or descend into its fields.
    private static final class Slots {
        static final List<Field> fields = find();

        private static List<Field> find() {
            List<Field> result = new ArrayList<>();
            try {
                for (Field field : MsgElement.class.getFields()) {
                    if (!Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive()
                            && field.getName().endsWith("Element")) result.add(field);
                }
                result.sort(Comparator.comparing(Field::getName));
            } catch (RuntimeException | LinkageError ignored) {
                result.clear();
            }
            return result;
        }

        static String describe(MsgElement item) {
            if (fields.isEmpty()) return "字段不可用";
            StringBuilder names = new StringBuilder();
            try {
                for (Field field : fields) {
                    if (field.get(item) == null) continue;
                    if (names.length() > 0) names.append('+');
                    names.append(field.getName());
                }
            } catch (IllegalAccessException | RuntimeException | LinkageError ignored) {
                return "读取失败";
            }
            return names.length() == 0 ? "无非空元素字段" : names.toString();
        }
    }

    private static String special(String slot) {
        switch (slot) {
            case "walletElement": return "[钱包消息]";
            case "markdownElement": return "[Markdown 消息]";
            case "inlineKeyboardElement": return "[交互按钮]";
            case "avRecordElement": return "[通话记录]";
            case "shareLocationElement": return "[位置共享]";
            case "multiForwardMsgElement": return "[合并转发]";
            case "structLongMsgElement": return "[长消息，正文未缓存或无法读取]";
            case "structMsgElement": return "[结构化消息]";
            case "faceBubbleElement": return "[表情气泡]";
            case "giphyElement": return "[动图]";
            case "liveGiftElement":
            case "textGiftElement": return "[礼物]";
            case "calendarElement": return "[日程]";
            case "yoloGameResultElement": return "[游戏结果]";
            default: return null;
        }
    }

    private Message decode(MsgRecord msg, Row row) {
        if (row.notice || row.recalled > 0 || row.type == 5) {
            if (!tips) {
                if (row.recalled > 0) recallsHidden++;
                else systemHidden++;
                return null;
            }
            return new Message(row, "系统", row.recalled > 0 ? "[撤回提示]" : "[系统提示]");
        }
        int previousUnknown = unknownElements;
        ReplyElement reply = null;
        HistoryLocalText.Body parts = localText.new Body();
        if (msg.getElements() != null) {
            for (MsgElement item : msg.getElements()) {
                if (item == null) continue;
                if (item.getReplyElement() != null) reply = item.getReplyElement();
                else {
                    String type = item.getTextElement() != null ? "text" : "";
                    String part = content(item);
                    if (part == null) {
                        int element = item.getElementType();
                        String slot = Slots.describe(item);
                        String key = row.type + "/" + msg.getSubMsgType() + "/" + element + " " + slot;
                        part = special(slot);
                        if (part == null) {
                            unknown(row.type, msg.getSubMsgType(), Integer.toString(element));
                            count(structures, key);
                            part = "[其他消息]";
                        } else {
                            count(specialTypes, key);
                            part = localText.read(item, slot, part);
                            if (slot.equals("markdownElement") || slot.equals("inlineKeyboardElement")
                                    || slot.equals("structLongMsgElement")) type = slot;
                        }
                    }
                    parts.add(part, type);
                }
            }
        }
        String text = parts.finish(msg);
        if (text.length() == 0 && reply == null) unknown(row.type, msg.getSubMsgType(), "无内容");
        if (unknownElements > previousUnknown) unknownMessages++;
        String body = text.length() == 0 ? "[无文字内容]" : text;
        Message message = new Message(row, author(msg), body);
        if (replies && reply != null) {
            message.reply = true;
            message.target = reply.getReplayMsgId();
            Long seq = reply.getReplayMsgSeq();
            if (seq != null) message.targetSeq = seq;
        }
        return message;
    }

    // Only structural type codes are aggregated. Never classify by inspecting message text.
    private void unknown(int type, int subtype, String element) {
        unknownElements++;
        String key = type + "/" + subtype + "/" + element;
        count(unknownTypes, key);
    }

    private static void count(Map<String, Integer> counts, String key) {
        if (counts.size() >= 64 && !counts.containsKey(key)) key = "其他类型";
        counts.put(key, counts.getOrDefault(key, 0) + 1);
    }

    // Only local database pages. A short page alone is not evidence of the end.
    void append(List<MsgRecord> page) {
        if (done || page == null) throw new IllegalStateException();
        if (page.isEmpty()) {
            done = true;
            return;
        }
        Row oldest = null;
        for (MsgRecord msg : page) {
            String peer = msg.getPeerUid();
            if (peer == null || peer.isEmpty() || "0".equals(peer)) peer = String.valueOf(msg.getPeerUin());
            if (msg.getChatType() != 2 || !group.equals(peer)) throw new IllegalArgumentException();
            Row row = HistoryRecall.row(msg);
            if (!row.valid()) {
                invalid++;
                continue;
            }
            if (oldest == null || row.seq < oldest.seq
                    || (row.seq == oldest.seq && oldest.notice && !row.notice)) oldest = row;
            if (row.seconds < start || row.seconds > end) {
                outside++;
                continue;
            }
            if (!seen.add(row.id)) {
                duplicates++;
                continue;
            }
            row.type = msg.getMsgType();
            Message message = decode(msg, row);
            if (message == null) continue;
            chars += message.author.length() + message.body.length();
            if (messages.size() >= MAX_ROWS || chars > MAX_CHARS) throw new Limit();
            messages.add(message);
        }
        if (oldest == null || (cursor != null && oldest.seq >= cursor.seq)) throw new IllegalStateException();
        cursor = oldest;
        scanned += page.size();
        done = oldest.seconds < start;
        if (!done && scanned > 250000) throw new Limit();
    }

    static final class Limit extends RuntimeException {
    }

    int count() {
        return messages.size();
    }

    Result render() {
        if (!done) throw new IllegalStateException();
        messages.sort(Comparator.comparingLong((Message m) -> m.row.seconds).thenComparingLong(m -> m.row.seq));
        SimpleDateFormat clock = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        Map<Long, Message> byId = new HashMap<>();
        Map<Long, Message> bySeq = new HashMap<>();
        Set<Long> ambiguous = new HashSet<>();
        ArrayList<String> lines = new ArrayList<>(messages.size());
        int linked = 0;
        int unresolved = 0;
        for (Message m : messages) {
            m.index = lines.size() + 1;
            String prefix = "";
            if (m.reply) {
                Message original = byId.get(m.target);
                if (original == null && m.target == 0 && !ambiguous.contains(m.targetSeq)) {
                    original = bySeq.get(m.targetSeq);
                }
                if (original == null) unresolved++;
                else linked++;
                prefix = original == null ? "[回复] " : "[回复 #" + original.index + " " + original.author + "] ";
            }
            lines.add("#" + m.index + " [" + clock.format(new Date(m.row.seconds * 1000)) + "] "
                    + m.author + "\n" + prefix + m.body);
            if (m.row.type != 5 && !m.row.notice && m.row.recalled == 0) {
                byId.put(m.row.id, m);
                if (bySeq.put(m.row.seq, m) != null) ambiguous.add(m.row.seq);
            }
        }
        String range = clock.format(new Date(start * 1000)) + " 至 " + clock.format(new Date(end * 1000));
        String summary = "时段内读取 " + (scanned - outside - invalid) + " 条 · 重复 " + duplicates + " 条"
                + "\n过滤系统提示 " + systemHidden + " 条 · 过滤撤回提示 " + recallsHidden + " 条"
                + "\n可导出 " + lines.size() + " 条 · 含未识别类型 " + unknownMessages + " 条"
                + (replies ? "\n回复关联成功 " + linked + " 条 · 目标不可用 " + unresolved + " 条" : "\n回复关联未启用");
        String details = "进程内群标记 " + HistorySource.groupTag(group) + "\n本地文本提取（次数）" + localText.statistics()
                + "\n本地扫描 " + scanned + " 条 · 时段外 " + outside + " 条 · 无效或本地提示 " + invalid + " 条"
                + "\n包含系统提示 " + (tips ? "是" : "否") + " · 显示成员 QQ 号 " + (numbers ? "是" : "否")
                + "\n未识别元素 " + unknownElements + " 个 · 类型/子类型/元素类型（次数）"
                + (unknownTypes.isEmpty() ? "无" : unknownTypes.toString())
                + "\n未识别元素结构（次数）" + (structures.isEmpty() ? "无" : structures.toString())
                + "\n已适配特殊元素（次数）" + (specialTypes.isEmpty() ? "无" : specialTypes.toString());
        return new Result(range, lines, summary, details);
    }
}
