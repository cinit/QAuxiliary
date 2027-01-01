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

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** One ordinary group, strictly older pages. Keep identifiers in memory only. */
final class HistoryScan {

    enum Result { MORE, TARGET, EMPTY, STALLED, INVALID }

    static final class Row {
        final long id;
        final long seq;
        final long seconds;
        final long rawTime;

        int type;
        int subType;

        String kind() {
            return type + "/" + subType;
        }

        final boolean candidate;
        final long recalled;
        final boolean notice;
        final boolean localTip;

        Row(long id, long seq, long time, boolean candidate) {
            this(id, seq, time, candidate, 0, false, false);
        }

        Row(long id, long seq, long time, boolean candidate, long recalled, boolean notice, boolean localTip) {
            this.recalled = recalled;
            this.notice = notice;
            this.localTip = localTip;
            this.candidate = candidate && recalled == 0 && !notice;
            this.id = id;
            this.seq = seq;
            this.rawTime = time;
            this.seconds = time >= 1000000000000L ? time / 1000 : time;
        }

        boolean valid() {
            return !localTip && id != 0 && seq > 0 && seconds >= 900000000L && seconds < 4102444800L;
        }
    }

    final long start;
    final long end;
    final Set<Long> ids = new HashSet<>();
    Row oldest;
    int pages;
    private final Set<Long> possibleNew = new HashSet<>();
    int localCount;
    int estimated;
    int visible;
    int lastSize;
    int overlaps;

    HistoryScan(long start, long end) {
        if (start >= end) throw new IllegalArgumentException();
        this.start = start;
        this.end = end;
    }

    Result accept(List<Row> rows, HistoryInventory before) {
        if (rows.isEmpty()) return Result.EMPTY;
        Row first = null;
        for (Row row : rows) {
            if (row.recalled > 0 && row.seconds >= start && row.seconds <= end) {
                before.noteRecall(row);
            }
            if (row.valid() && (first == null || row.seq < first.seq
                    || (row.seq == first.seq && (first.notice && !row.notice || first.type == 5 && row.type != 5)))) first = row;
        }
        if (first == null) return Result.INVALID;
        if (oldest != null && (first.seq >= oldest.seq || first.id == oldest.id)) return Result.STALLED;
        int oldCount = ids.size();
        for (Row row : rows) {
            if (!row.valid() || row.notice || row.seconds < start || row.seconds > end) continue;
            if (!ids.add(row.id)) {
                overlaps++;
            } else if (before.ids.contains(row.id)) {
                localCount++;
            } else if (row.candidate && !before.recalled(row.seq) && row.seconds < end) {
                possibleNew.add(row.id);
            }
        }
        pages++;
        oldest = first;
        lastSize = ids.size() - oldCount;
        // Equal timestamps can straddle a page boundary.
        return first.seconds < start ? Result.TARGET : Result.MORE;
    }

    long estimateSeconds(long workMillis) {
        if (oldest == null || pages < 3 || oldest.seconds >= end || oldest.seconds <= start) return -1;
        return (long) Math.ceil((double) (oldest.seconds - start) * workMillis / (end - oldest.seconds) / 1000);
    }

    void compare(HistoryInventory before, HistoryInventory after) {
        visible = 0;
        estimated = 0;
        for (Long id : ids) {
            if (!after.ids.contains(id) || before.ids.contains(id)) continue;
            visible++;
            if (before.complete && possibleNew.contains(id)) estimated++;
        }
    }

    int unknown() {
        return ids.size() - localCount - estimated;
    }
}
