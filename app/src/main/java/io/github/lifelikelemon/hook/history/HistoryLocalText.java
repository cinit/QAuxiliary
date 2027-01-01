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


import com.tencent.qqnt.kernel.nativeinterface.InlineKeyboardButton;
import com.tencent.qqnt.kernel.nativeinterface.InlineKeyboardRow;
import com.tencent.qqnt.kernel.nativeinterface.MsgElement;
import java.io.StringReader;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** Read display fields only. No resource lookup, link activation or button actions. */
final class HistoryLocalText {
    private static final int LIMIT = 131072;
    private static final Pattern LINK = Pattern.compile("(!?)\\[([^\\]\\n]{0,512})\\]\\((?:[^()\\n]|\\([^()\\n]*+\\))*+\\)");
    private final Map<String, Integer> counts = new LinkedHashMap<>();

    private String record(String name, String text) {
        counts.put(name, counts.getOrDefault(name, 0) + 1);
        return text;
    }

    String statistics() {
        return counts.isEmpty() ? "无" : counts.toString();
    }

    // Match only adjacent elements of different kinds. Never replace substrings in user text.
    final class Body {
        private final StringBuilder text = new StringBuilder();
        private String previous = "";
        private String kind = "";
        private int offset;
        private boolean hasLong;
        private boolean hasPlain;

        void add(String part, String type) {
            if (part.isEmpty()) return;
            boolean plain = type.equals("text");
            hasPlain |= plain && !part.trim().isEmpty();
            hasLong |= type.equals("structLongMsgElement");
            boolean markdown = type.equals("markdownElement");
            if ((plain && kind.equals("markdownElement")) || (markdown && kind.equals("text"))) {
                String md = markdown ? part : previous;
                String ordinary = (plain ? part : previous).trim();
                if (!ordinary.isEmpty() && md.startsWith("[Markdown 消息] ")) {
                    String rendered = md.substring("[Markdown 消息] ".length()).trim();
                    if (rendered.equals(ordinary) || rendered.endsWith("\n" + ordinary)
                            || rendered.startsWith(ordinary + "\n")) {
                        record("Markdown重复文本合并", "");
                        if (plain) {
                            kind = "merged";
                            return;
                        }
                        text.setLength(offset);
                        type = "merged";
                    }
                }
            }
            offset = text.length();
            if (offset > 0 && (!type.isEmpty() && !plain || !kind.isEmpty() && !kind.equals("text"))
                    && text.charAt(offset - 1) != '\n' && part.charAt(0) != '\n') text.append('\n');
            text.append(part);
            kind = type;
            previous = part;
        }

        String finish(com.tencent.qqnt.kernel.nativeinterface.MsgRecord message) {
            if (hasLong) {
                if (hasPlain) record("长消息同条含普通文本", "");
                // Nested records can belong to other senders. Count their presence only.
                try {
                    if (message.getRecords() != null && !message.getRecords().isEmpty()) {
                        record("长消息含子记录", "");
                    }
                } catch (RuntimeException | LinkageError ignored) {
                    record("长消息子记录不可用", "");
                }
            }
            return text.toString();
        }
    }

    String read(MsgElement item, String slot, String fallback) {
        String kind;
        switch (slot) {
            case "structLongMsgElement": kind = "长消息"; break;
            case "markdownElement": kind = "Markdown"; break;
            case "inlineKeyboardElement": kind = "按钮"; break;
            default: return fallback;
        }
        try {
            if ("structLongMsgElement".equals(slot)) {
                String xml = item.getStructLongMsgElement().getXmlContent();
                record(xml == null || xml.trim().isEmpty() ? "长消息无XML" : "长消息有XML", "");
                if (xml != null && !xml.trim().isEmpty()) {
                    LongText parsed = LongText.parse(xml);
                    if (parsed.hasTitle) record("长消息含标题", "");
                    if (parsed.hasSummary) record("长消息含摘要", "");
                    if (!parsed.brief.isEmpty()) record("长消息含简述", "");
                    if (parsed.prompt) record("长消息含查看提示", "");
                    if (parsed.body.length() > 0) return record("长消息正文", "[长消息] " + parsed.body);
                    if (parsed.prompt && !parsed.hasPreviewText) return record("长消息仅提示", fallback);
                    String preview = parsed.preview.length() > 0 ? parsed.preview.toString() : parsed.brief;
                    if (!preview.isEmpty() && !preview.equals("[长消息]")) {
                        return record("长消息预览", "[长消息预览] " + preview);
                    }
                }
            } else if ("markdownElement".equals(slot)) {
                String content = item.getMarkdownElement().getContent();
                if (content != null && content.length() <= LIMIT && !content.trim().isEmpty()) {
                    Matcher links = LINK.matcher(content.trim());
                    StringBuffer out = new StringBuffer();
                    while (links.find()) {
                        String label = links.group(1).isEmpty() ? links.group(2) : "[图片]";
                        links.appendReplacement(out, Matcher.quoteReplacement(label.isEmpty() ? "[链接]" : label));
                    }
                    return record("Markdown正文", "[Markdown 消息] " + links.appendTail(out));
                }
            } else if (item.getInlineKeyboardElement().getRows() != null) {
                StringBuilder labels = new StringBuilder();
                int rows = 0;
                int buttons = 0;
                for (InlineKeyboardRow row : item.getInlineKeyboardElement().getRows()) {
                    if (++rows > 32) break;
                    if (row == null || row.getButtons() == null) continue;
                    for (InlineKeyboardButton button : row.getButtons()) {
                        if (++buttons > 64) break;
                        if (button == null || button.getLabel() == null) continue;
                        String label = button.getLabel().trim();
                        if (label.isEmpty() || label.length() > 256) continue;
                        if (labels.length() > 0) labels.append(" / ");
                        labels.append(label.replace('\n', ' ').replace('\r', ' '));
                    }
                }
                if (labels.length() > 0) return record("按钮标题", "[交互按钮] " + labels);
            }
        } catch (Exception | LinkageError ignored) {
            return record(kind + "解析失败", fallback);
        }
        return record(kind + "仅占位", fallback);
    }

    private static final class LongText extends DefaultHandler {
        final StringBuilder body = new StringBuilder();
        final StringBuilder preview = new StringBuilder();
        final StringBuilder value = new StringBuilder();
        String brief = "";
        boolean hasTitle;
        boolean hasSummary;
        boolean hasPreviewText;
        boolean prompt;
        String tag;

        private boolean isPrompt(String value) {
            if (value.length() > 48) return false;
            String normalized = value.replaceAll("[\\s【】\\[\\]。，.！!…>》]+", "");
            return normalized.matches("(?:请)?(?:点击|点此|轻触|展开)?查看(?:完整消息|完整内容|全部内容|全文|原文|长消息|更多|详情)");
        }
        int depth;
        int capture;

        static LongText parse(String xml) throws Exception {
            // Input is already decoded Java text. Reject declarations before parsing on all Android versions.
            if (xml.length() > LIMIT || xml.contains("<!DOCTYPE") || xml.contains("<!ENTITY")) {
                throw new SAXException();
            }
            LongText handler = new LongText();
            SAXParserFactory factory = SAXParserFactory.newInstance();
            factory.setValidating(false);
            factory.newSAXParser().parse(new InputSource(new StringReader(xml)), handler);
            return handler;
        }

        @Override
        public InputSource resolveEntity(String publicId, String systemId) throws SAXException {
            throw new SAXException();
        }

        @Override
        public void startElement(String uri, String local, String name, Attributes attributes) throws SAXException {
            if (++depth > 32) throw new SAXException();
            if (depth == 1 && attributes.getValue("brief") != null) {
                brief = attributes.getValue("brief").trim();
                if (isPrompt(brief)) {
                    brief = "";
                    prompt = true;
                }
            }
            if (tag == null && ("text".equals(name) || "content".equals(name)
                    || "title".equals(name) || "summary".equals(name))) {
                tag = name;
                capture = depth;
                value.setLength(0);
            }
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            if (tag != null && capture == depth) value.append(ch, start, length);
        }

        @Override
        public void endElement(String uri, String local, String name) {
            if (tag != null && capture == depth) {
                String text = value.toString().trim();
                if (tag.equals("title")) hasTitle = true;
                if (tag.equals("summary")) hasSummary = true;
                if (isPrompt(text)) {
                    prompt = true;
                    text = "";
                } else if (tag.equals("summary") && !text.isEmpty()) {
                    hasPreviewText = true;
                }
                StringBuilder dest = "text".equals(tag) || "content".equals(tag) ? body : preview;
                if (!text.isEmpty()) {
                    if (dest.length() > 0) dest.append('\n');
                    dest.append(text);
                }
                tag = null;
            }
            depth--;
        }
    }
}
