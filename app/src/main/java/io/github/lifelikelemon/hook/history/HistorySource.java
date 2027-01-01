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

import com.tencent.qqnt.kernel.nativeinterface.ChatInfo;
import com.tencent.qqnt.kernel.nativeinterface.GetMsgsAndStatusRecord;
import com.tencent.qqnt.kernel.nativeinterface.GetMsgsStatusEnum;
import com.tencent.qqnt.kernel.nativeinterface.IGetAioFirstViewLatestMsgCallback;
import com.tencent.qqnt.kernel.nativeinterface.IGetMsgWithStatusCallback;
import com.tencent.qqnt.kernel.nativeinterface.IMsgOperateCallback;
import com.tencent.qqnt.kernel.nativeinterface.MsgRecord;
import com.tencent.qqnt.kernel.nativeinterface.QueryMsgsParams;
import com.tencent.qqnt.kernelpublic.nativeinterface.Contact;
import io.github.qauxv.bridge.AppRuntimeHelper;
import io.github.qauxv.bridge.ntapi.MsgServiceHelper;
import io.github.qauxv.util.Initiator;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Only called from the manually opened QA screen. No listener registration or read receipts. */
final class HistorySource {

    static final class Group {
        final String number;
        final String name;

        Group(String number, String name) {
            this.number = number;
            this.name = name;
        }

        @Override
        public String toString() {
            return name + " (" + number + ")";
        }
    }

    // A matching parameter list alone does not identify a safe network operation.
    // Require the named QQ NT contracts, including callback and cursor types, before showing the entry.
    static void checkHost() throws ReflectiveOperationException {
        Class<?> repo = Initiator.loadClass("com.tencent.qqnt.troop.TroopListRepo");
        Class<?> info = Initiator.loadClass("com.tencent.mobileqq.data.troop.TroopInfo");
        if (repo.getField("INSTANCE").getType() != repo
                || !java.lang.reflect.Modifier.isStatic(repo.getField("INSTANCE").getModifiers())
                || !List.class.isAssignableFrom(repo.getMethod("getJoinedTroopInfoFromCache").getReturnType())
                || info.getField("troopuin").getType() != String.class || info.getField("troopname").getType() != String.class) {
            throw new NoSuchFieldException("Group cache");
        }
        Class<?> type = Initiator.loadClass("com.tencent.qqnt.kernel.api.impl.MsgService");
        Contact.class.getConstructor(int.class, String.class, String.class);
        ChatInfo.class.getConstructor(int.class, String.class);
        GetMsgsAndStatusRecord.class.getConstructor(Contact.class, long.class, long.class, int.class, boolean.class, boolean.class, long.class);
        QueryMsgsParams.class.getConstructor(ChatInfo.class, ArrayList.class, ArrayList.class, long.class, long.class, int.class, boolean.class, boolean.class);
        checkMethod(type, "getAioFirstViewLatestMsgs", Contact.class, int.class, IGetAioFirstViewLatestMsgCallback.class);
        checkMethod(type, "getLatestDbMsgs", Contact.class, int.class, IMsgOperateCallback.class);
        checkMethod(type, "getMsgsWithStatus", GetMsgsAndStatusRecord.class, IGetMsgWithStatusCallback.class);
        checkMethod(type, "queryMsgsWithFilterEx", long.class, long.class, long.class, QueryMsgsParams.class, IMsgOperateCallback.class);
        checkMethod(IMsgOperateCallback.class, "onResult", int.class, String.class, ArrayList.class);
        checkMethod(IGetAioFirstViewLatestMsgCallback.class, "onResult", int.class, String.class, ArrayList.class, boolean.class);
        checkMethod(IGetMsgWithStatusCallback.class, "onResult", int.class, String.class, GetMsgsStatusEnum.class, ArrayList.class);
    }

    private static void checkMethod(Class<?> type, String name, Class<?>... parameters) throws NoSuchMethodException {
        Method method = type.getMethod(name, parameters);
        if (method.getReturnType() != void.class || java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
            throw new NoSuchMethodException(name);
        }
    }

    static List<Group> cachedGroups() throws ReflectiveOperationException {
        Class<?> repo = Initiator.loadClass("com.tencent.qqnt.troop.TroopListRepo");
        Object singleton = repo.getField("INSTANCE").get(null);
        Object items = repo.getMethod("getJoinedTroopInfoFromCache").invoke(singleton);
        Class<?> info = Initiator.loadClass("com.tencent.mobileqq.data.troop.TroopInfo");
        Field uin = info.getField("troopuin");
        Field name = info.getField("troopname");
        ArrayList<Group> result = new ArrayList<>();
        if (items instanceof List<?>) {
            for (Object item : (List<?>) items) {
                if (!info.isInstance(item)) continue;
                String number = (String) uin.get(item);
                String title = (String) name.get(item);
                if (number != null && number.matches("[1-9][0-9]{4,11}")) {
                    result.add(new Group(number, title == null || title.isEmpty() ? "未命名群" : title));
                }
            }
        }
        return result;
    }

    interface Callback {
        void result(List<HistoryScan.Row> rows, Status status, String error, int rawCount);
    }

    enum Status { READY, REFRESH_FIRST, END, UNSUPPORTED }

    static final int FIRST_SIZE = 15;
    private static final int GROUP = 2;
    static final int PAGE_SIZE = 28;
    static final int INDEX_SIZE = 256;
    static final int SAMPLE = 200;
    private static final String SESSION = java.util.UUID.randomUUID().toString();
    private final String number;

    String groupTag() {
        return groupTag(number);
    }

    // Comparable only while this QQ process lives. Never persist the salt or the group number.
    static String groupTag(String group) {
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256").digest(
                    (SESSION + group).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder tag = new StringBuilder();
            for (int i = 0; i < 6; i++) tag.append(String.format(java.util.Locale.ROOT, "%02x", hash[i]));
            return tag.toString();
        } catch (java.security.NoSuchAlgorithmException ignored) {
            return "不可用";
        }
    }
    private final Contact contact;
    private final Object service;
    private final Method first;
    private final Method previous;
    private final Method latestDb;

    HistorySource(String number) throws ReflectiveOperationException {
        this.number = number;
        contact = new Contact(GROUP, number, "");
        service = MsgServiceHelper.getMsgService(AppRuntimeHelper.getAppRuntime());
        Class<?> type = service.getClass();
        first = type.getMethod("getAioFirstViewLatestMsgs", Contact.class, int.class,
                IGetAioFirstViewLatestMsgCallback.class);
        previous = type.getMethod("getMsgsWithStatus", GetMsgsAndStatusRecord.class,
                IGetMsgWithStatusCallback.class);
        latestDb = type.getMethod("getLatestDbMsgs", Contact.class, int.class, IMsgOperateCallback.class);
    }

    // The QQNT chat history list uses the tuple (id, time, seq) rather than a sequence range.
    void index(HistoryInventory inventory, Callback output)
            throws ReflectiveOperationException {
        query(inventory.cursor, INDEX_SIZE, output);
    }

    void nearby(HistoryScan.Row cursor, Callback output) throws ReflectiveOperationException {
        if (cursor == null) throw new IllegalArgumentException();
        query(cursor, PAGE_SIZE, output);
    }

    private void query(HistoryScan.Row cursor, int count, Callback output) throws ReflectiveOperationException {
        try {
            queryLocal(cursor, count, (code, text, list) -> emit(code, list, Status.READY, output));
        } catch (NoSuchMethodException e) {
            output.result(Collections.emptyList(), Status.UNSUPPORTED, null, 0);
        }
    }

    void queryLocal(HistoryScan.Row cursor, int count, IMsgOperateCallback cb) throws ReflectiveOperationException {
        Method query = service.getClass().getMethod("queryMsgsWithFilterEx", long.class, long.class, long.class,
                QueryMsgsParams.class, IMsgOperateCallback.class);
        QueryMsgsParams params = new QueryMsgsParams(new ChatInfo(GROUP, number),
                new ArrayList<>(), new ArrayList<>(), 0L, 0L, count, false, false);
        query.invoke(service, cursor == null ? 0L : cursor.id, cursor == null ? 0L : cursor.rawTime,
                cursor == null ? 0L : cursor.seq, params, cb);
    }

    void sample(Callback output) throws ReflectiveOperationException {
        IMsgOperateCallback cb = (code, text, list) -> emit(code, list, Status.READY, output);
        latestDb.invoke(service, contact, SAMPLE, cb);
    }

    void load(HistoryScan.Row cursor, boolean refreshFirst, Callback output) throws ReflectiveOperationException {
        if (cursor == null && !refreshFirst) {
            IGetAioFirstViewLatestMsgCallback cb = (code, text, list, needsRefresh) ->
                    emit(code, list, needsRefresh ? Status.REFRESH_FIRST : Status.READY, output);
            first.invoke(service, contact, FIRST_SIZE, cb);
            return;
        }
        // QQ 9.3.50, AIOMsgRepo.loadPrePage: boundary message, older direction, exclude self.
        GetMsgsAndStatusRecord req = new GetMsgsAndStatusRecord(contact,
                refreshFirst ? 0 : cursor.id, refreshFirst ? 0 : cursor.rawTime,
                refreshFirst ? FIRST_SIZE : PAGE_SIZE, true, false, 0L);
        IGetMsgWithStatusCallback cb = (code, text, status, list) -> {
            if (code == 0 && status != GetMsgsStatusEnum.KDONE && status != GetMsgsStatusEnum.KMSGSGETTING) {
                output.result(Collections.emptyList(), Status.READY,
                        status == GetMsgsStatusEnum.KGETDONEBUTIMPORTING ? "QQ 正在导入记录，请稍后再试" : "QQ 未能完成历史加载",
                        list == null ? 0 : list.size());
                return;
            }
            // The group timeline sets has_pre_msg for KMSGSGETTING and clears it for KDONE.
            emit(code, list, status == GetMsgsStatusEnum.KDONE ? Status.END : Status.READY, output);
        };
        previous.invoke(service, req, cb);
    }

    private void emit(int code, List<MsgRecord> messages, Status status, Callback output) {
        int count = messages == null ? 0 : messages.size();
        if (code != 0) {
            output.result(Collections.emptyList(), Status.READY, "QQ 返回错误码 " + code, count);
            return;
        }
        // Never retain message content or write host error strings to a log.
        ArrayList<HistoryScan.Row> rows = new ArrayList<>();
        try {
            if (messages != null) {
                for (MsgRecord msg : messages) {
                    String peer = msg.getPeerUid();
                    if (peer == null || peer.isEmpty() || peer.equals("0")) peer = String.valueOf(msg.getPeerUin());
                    if (msg.getChatType() != GROUP || !number.equals(peer)) {
                        output.result(Collections.emptyList(), Status.READY, "返回的会话与所选群不匹配", count);
                        return;
                    }
                    HistoryScan.Row row = HistoryRecall.row(msg);
                    row.type = msg.getMsgType();
                    row.subType = msg.getSubMsgType();
                    rows.add(row);
                }
            }
        } catch (RuntimeException | LinkageError e) {
            output.result(Collections.emptyList(), Status.READY, "消息结构不兼容", count);
            return;
        }
        output.result(rows, status, null, count);
    }
}
