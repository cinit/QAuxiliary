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
import com.tencent.qqnt.kernelpublic.nativeinterface.GrayTipElement;
import com.tencent.qqnt.kernelpublic.nativeinterface.JsonGrayElement;
import io.github.lifelikelemon.hook.history.HistoryScan.Row;
import io.github.qauxv.bridge.ntapi.NtGrayTipHelper;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Only inspect typed notices. User messages, nicknames and untrusted gray-tip text cannot fill a hole. */
final class HistoryRecall {
    private static final Pattern MISSED = Pattern.compile(
            "(?:撤回了|的)一条消息[（(]没收到[)）] \\[seq=([1-9][0-9]{0,18})\\]");

    static Row row(MsgRecord msg) {
        long id = msg.getMsgId();
        long seq = msg.getMsgSeq();
        long time = msg.getMsgTime();
        if (msg.getMsgType() != 5) {
            return new Row(id, seq, time, !msg.getIsImportMsg(),
                    msg.getRecallTime() > 0 ? seq : 0, false, false);
        }
        // The bundled stub still declares the legacy return type of getGrayTipElement().
        try {
            if (msg.getElements() != null) {
                for (MsgElement element : msg.getElements()) {
                    if (element == null) continue;
                    Object value = element.getClass().getMethod("getGrayTipElement").invoke(element);
                    if (!(value instanceof GrayTipElement)) continue;
                    GrayTipElement gray = (GrayTipElement) value;
                    if (gray.getRevokeElement() != null) return new Row(id, seq, time, false, seq, true, false);
                    JsonGrayElement tip = gray.getJsonGrayTipElement();
                    if (tip == null || tip.getIsServer()
                            || tip.getBusiId() != NtGrayTipHelper.AIO_AV_GROUP_NOTICE) continue;
                    long target = localReference(tip.getJsonStr());
                    if (target > 0) return new Row(id, seq, time, false, target, true, true);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // An unrecognized local notice is not evidence of a missing message being recalled.
        }
        boolean revoked = msg.getSubMsgType() == 4;
        return new Row(id, seq, time, false, revoked ? seq : 0, revoked, false);
    }

    // Match only QA's own group notice format. Its display message may have a synthetic sequence.
    static long localReference(String json) {
        if (json == null || json.length() > 16384) return 0;
        try {
            JSONArray list = new JSONObject(json).optJSONArray("items");
            if (list == null || list.length() > 48) return 0;
            long target = 0;
            boolean revoke = false;
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) return 0;
                String type = item.optString("type");
                String label = item.optString("txt");
                long seq = 0;
                if ("nor".equals(type)) {
                    revoke |= label.contains("撤回");
                    Matcher m = MISSED.matcher(label);
                    if (m.matches()) seq = Long.parseLong(m.group(1));
                } else if ("url".equals(type) && item.optInt("local_jp") == 58 && "一条消息".equals(label)) {
                    JSONObject params = item.optJSONObject("param");
                    if (params == null) return 0;
                    seq = Long.parseLong(params.optString("seq"));
                    if (seq <= 0) return 0;
                }
                if (seq > 0 && target > 0 && target != seq) return 0;
                if (seq > 0) target = seq;
            }
            return revoke ? target : 0;
        } catch (JSONException | NumberFormatException ignored) {
            return 0;
        }
    }
}
