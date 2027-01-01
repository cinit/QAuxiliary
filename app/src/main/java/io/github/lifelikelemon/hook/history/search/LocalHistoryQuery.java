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

package io.github.lifelikelemon.hook.history.search;


import com.tencent.qqnt.kernel.nativeinterface.ChatInfo;
import com.tencent.qqnt.kernel.nativeinterface.IQueryMsgsAndAbstractsWithFilterCallback;
import com.tencent.qqnt.kernel.nativeinterface.QueriedMsgInfo;
import com.tencent.qqnt.kernel.nativeinterface.MsgElement;
import com.tencent.qqnt.kernel.nativeinterface.MsgRecord;
import com.tencent.qqnt.kernel.nativeinterface.QueryMsgsParams;
import com.tencent.qqnt.kernel.nativeinterface.ReplyElement;
import com.tencent.qqnt.kernel.nativeinterface.TextElement;
import io.github.qauxv.bridge.AppRuntimeHelper;
import io.github.qauxv.bridge.ntapi.MsgServiceHelper;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** One user-initiated QQNT history query. No listeners, files or network backfill. */
final class LocalHistoryQuery {
    private final String peer;
    private final long account;
    private final String uid;
    private final boolean replies;
    private final Set<Long> seen = new HashSet<>();
    private long id, time, seq;
    int scanned;
    boolean end;

    LocalHistoryQuery(String peer, long account, String uid, boolean replies) {
        if (account <= 0 || !peer.matches("[1-9][0-9]{4,11}")) throw new IllegalArgumentException();
        this.peer = peer;
        this.account = account;
        this.uid = uid;
        this.replies = replies;
    }

    static void checkHost() throws ReflectiveOperationException {
        Class<?> type = io.github.qauxv.util.Initiator.loadClass("com.tencent.qqnt.kernel.api.impl.MsgService");
        Method method = type.getMethod("queryMsgsAndAbstractsWithFilter", long.class, long.class, long.class,
                QueryMsgsParams.class, IQueryMsgsAndAbstractsWithFilterCallback.class);
        Method callback = IQueryMsgsAndAbstractsWithFilterCallback.class.getMethod("onResult", int.class, String.class, ArrayList.class);
        if (method.getReturnType() != void.class || callback.getReturnType() != void.class
                || java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
            throw new NoSuchMethodException("Local query");
        }
        ChatInfo.class.getConstructor(int.class, String.class);
        QueryMsgsParams.class.getConstructor(ChatInfo.class, ArrayList.class, ArrayList.class, long.class, long.class, int.class, boolean.class, boolean.class);
    }

    void request(IQueryMsgsAndAbstractsWithFilterCallback callback) throws ReflectiveOperationException {
        Object service = MsgServiceHelper.getMsgService(AppRuntimeHelper.getAppRuntime());
        Method query = service.getClass().getMethod("queryMsgsAndAbstractsWithFilter", long.class, long.class,
                long.class, QueryMsgsParams.class, IQueryMsgsAndAbstractsWithFilterCallback.class);
        QueryMsgsParams params = new QueryMsgsParams(new ChatInfo(2, peer), new ArrayList<>(),
                new ArrayList<>(), 0L, 0L, 256, false, false);
        query.invoke(service, id, time, seq, params, callback);
    }

    private boolean self(long uin, String nt) {
        return uin == account || (uid != null && uid.startsWith("u_") && uid.equals(nt))
                || Long.toString(account).equals(nt);
    }

    private boolean matches(MsgElement item) {
        if (replies) {
            ReplyElement reply = item.getReplyElement();
            if (reply == null) return false;
            Long sender = reply.getSenderUid();
            return self(sender == null ? 0 : sender, reply.getSenderUidStr());
        }
        TextElement text = item.getTextElement();
        return text != null && self(text.getAtUid(), text.getAtNtUid());
    }

    ArrayList<QueriedMsgInfo> accept(List<QueriedMsgInfo> page) {
        ArrayList<QueriedMsgInfo> hits = new ArrayList<>();
        if (page.isEmpty()) {
            end = true;
            return hits;
        }
        long before = seq;
        for (QueriedMsgInfo info : page) {
            MsgRecord msg = info.getMsgRecord();
            if (msg == null) continue;
            String group = msg.getPeerUid();
            if (group == null || group.isEmpty() || group.equals("0")) group = String.valueOf(msg.getPeerUin());
            if (msg.getChatType() != 2 || !peer.equals(group)) throw new IllegalStateException();
            if (msg.getMsgId() == 0 || msg.getMsgSeq() <= 0) continue;
            if (seq == 0 || msg.getMsgSeq() < seq) {
                id = msg.getMsgId();
                time = msg.getMsgTime();
                seq = msg.getMsgSeq();
            }
            scanned++;
            if (msg.getMsgType() == 5 || self(msg.getSenderUin(), msg.getSenderUid())
                    || msg.getElements() == null || seen.contains(msg.getMsgId())) continue;
            boolean match = false;
            for (MsgElement item : msg.getElements()) {
                if (item != null && matches(item)) {
                    match = true;
                    break;
                }
            }
            if (!match || !seen.add(msg.getMsgId())) continue;
            hits.add(info);
        }
        if (seq == 0) throw new IllegalStateException();
        end = before != 0 && seq >= before;
        hits.sort(Comparator.comparingLong((QueriedMsgInfo h) -> h.getMsgRecord().getMsgSeq()).reversed());
        return hits;
    }
}
