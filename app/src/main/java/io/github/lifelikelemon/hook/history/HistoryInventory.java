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

import io.github.lifelikelemon.hook.history.HistoryScan.Row;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Metadata for one group at one instant. Never retains a QQ object, text or attachment. */
final class HistoryInventory {
    // Bound the extra index, not the actual history traversal. Fall back to native paging beyond it.
    static final int MAX_INDEX = 65536;
    final Set<Long> ids = new HashSet<>();
    private final Map<Long, Row> sequence = new HashMap<>();
    // A sequence identifies a position in the timeline, not necessarily a single record.
    private final Map<Long, List<Row>> siblings = new HashMap<>();
    private final Set<Long> blocked = new HashSet<>();
    private final Map<String, Integer> pairs = new HashMap<>();
    private int idConflicts;
    private int precision;
    private int duplicates;
    private int mixed;
    private int anchorMatches;
    private final Map<Long, Long> positions = new HashMap<>();
    private final Set<Long> recalls = new HashSet<>();
    private final Set<Long> localReferences = new HashSet<>();
    final Set<Long> crossed = new HashSet<>();
    String boundary;
    int holeWidth;
    private long lowest = Long.MAX_VALUE;
    private final Set<Long> missingFromIndex = new HashSet<>();
    private final long start;
    private final long end;
    private boolean ordered = true;
    Row cursor;
    boolean complete;
    String reason = "尚未核对";

    HistoryInventory(long start, long end) {
        this.start = start;
        this.end = end;
    }

    void noteRecall(Row row) {
        if (row.recalled <= 0 || row.seconds > end || row.seconds < 900000000L) return;
        if (row.notice || row.valid()) recalls.add(row.recalled);
        if (row.localTip) localReferences.add(row.recalled);
    }

    boolean recalled(long seq) {
        return recalls.contains(seq);
    }

    String recallSummary() {
        int retained = 0;
        for (long seq : localReferences) {
            if (sequence.get(seq) != null) retained++;
        }
        return "QA 撤回提示关联 " + localReferences.size() + " 个序号 · 清单有对应记录 " + retained
                + " 个 · 遇到已确认撤回断号 " + crossed.size() + " 处";
    }

    private void remember(Row row) {
        if (row.notice) return;
        lowest = Math.min(lowest, row.seq);
        if (row.seconds >= start && row.seconds <= end) ids.add(row.id);
        if (row.seconds > end) return;
        Long seq = positions.putIfAbsent(row.id, row.seq);
        if (seq != null && seq != row.seq) {
            blocked.add(seq);
            blocked.add(row.seq);
            idConflicts++;
            return;
        }
        Row old = sequence.putIfAbsent(row.seq, row);
        if (old == null) return;
        List<Row> other = siblings.get(row.seq);
        if (seq != null) {
            if (old.id != row.id && other != null) {
                for (Row candidate : other) if (candidate.id == row.id) old = candidate;
            }
            if (old.seconds != row.seconds) blocked.add(row.seq);
            else if (old.rawTime != row.rawTime) precision++;
            else duplicates++;
            return;
        }
        String key = old.kind() + " + " + row.kind();
        if (pairs.size() >= 32 && !pairs.containsKey(key)) key = "其他";
        pairs.put(key, pairs.getOrDefault(key, 0) + 1);
        if ((old.type == 5) != (row.type == 5)) mixed++;
        if (other == null) {
            other = new ArrayList<>();
            siblings.put(row.seq, other);
        }
        // A system tip may have been generated later. Prefer the original as the paging cursor.
        if (old.type == 5 && row.type != 5) {
            sequence.put(row.seq, row);
            other.add(old);
        } else {
            other.add(row);
        }
    }

    private boolean ambiguous(long seq) {
        if (blocked.contains(seq)) return true;
        List<Row> other = siblings.get(seq);
        if (other == null) return false;
        Row main = sequence.get(seq);
        Row newer = sequence.get(seq + 1);
        Row older = sequence.get(seq - 1);
        for (Row item : other) {
            if (item.type == 5 && main.type != 5) continue;
            if (newer == null || older == null || blocked.contains(seq + 1) || blocked.contains(seq - 1)
                    || item.seconds < older.seconds || item.seconds > newer.seconds
                    || main.seconds < older.seconds || main.seconds > newer.seconds
                    || (item.seconds < start) != (main.seconds < start)) return true;
        }
        return false;
    }

    private boolean matches(Row anchor, Row row) {
        if (anchor.id != row.id || anchor.seconds != row.seconds) return false;
        if (anchor.rawTime != row.rawTime) precision++;
        return true;
    }

    private boolean anchorMatches(Row anchor, Row main) {
        if (blocked.contains(anchor.seq)) return false;
        Long position = positions.get(anchor.id);
        if (position != null && position != anchor.seq) return false;
        if (main == null) return true;
        if (matches(anchor, main)) return true;
        List<Row> other = siblings.get(anchor.seq);
        if (other != null) {
            for (Row row : other) {
                if (matches(anchor, row)) {
                    anchorMatches++;
                    return true;
                }
            }
        }
        return false;
    }

    // Native page boundaries may split records sharing a sequence. Include verified companions once.
    List<Row> withCompanions(List<Row> rows) {
        if (siblings.isEmpty()) return rows;
        Set<Long> seen = new HashSet<>();
        for (Row row : rows) if (row.valid() && !row.notice) seen.add(row.id);
        List<Row> merged = new ArrayList<>(rows);
        for (Row row : rows) {
            if (!row.valid() || row.notice) continue;
            List<Row> other = siblings.get(row.seq);
            if (other == null || ambiguous(row.seq)) continue;
            Row main = sequence.get(row.seq);
            if (!anchorMatches(row, main)) continue;
            if (seen.add(main.id)) merged.add(main);
            for (Row extra : other) if (seen.add(extra.id)) merged.add(extra);
        }
        return merged;
    }

    // Freeze the ranges before first-view callbacks can add newly discovered recall notices.
    // Never expand a sparse range into one entry per missing sequence.
    private static final class Gap {
        final long low;
        final long high;

        Gap(long low, long high) {
            this.low = low;
            this.high = high;
        }
    }

    private final List<Gap> initialGaps = new ArrayList<>();
    private boolean boundedRange;

    boolean hasGaps() {
        return !initialGaps.isEmpty();
    }

    private boolean stable(long seq, HistoryInventory after) {
        Row old = sequence.get(seq);
        Row now = after.sequence.get(seq);
        return old != null && now != null && old.id == now.id && old.seconds == now.seconds
                && !ambiguous(seq) && !after.ambiguous(seq);
    }

    private int conflictsFound;
    private long missingCount;

    String plainStatus() {
        if (!complete) return "本地记录不足，无法确认完整性。";
        if (hasGaps()) return "发现 " + initialGaps.size() + " 处记录不连续，可能缺少 " + missingCount + " 条消息。";
        return boundedRange ? "已检查区间内未发现缺口。" : "未发现缺口，部分记录待核实。";
    }

    String coverage(String label) {
        return label + "疑似缺口 " + initialGaps.size() + " 段 · 缺号 " + missingCount
                + " 个 · 未解决冲突 " + conflictsFound + " 处" + (boundedRange ? "" : "（边界或冲突待核实）");
    }

    // A provisional view never advances the cursor. Only its agreement with the local head
    // can waive the initial delay. The host must still supply the refreshed page.
    boolean matchesLocalHead(List<Row> rows) {
        if (!boundedRange || hasGaps() || rows.isEmpty()) return false;
        long newest = 0;
        for (Row row : rows) {
            if (!row.valid() || row.notice || !ids.contains(row.id) || ambiguous(row.seq)) return false;
            Row main = sequence.get(row.seq);
            if (main == null || !anchorMatches(row, main)) return false;
            newest = Math.max(newest, row.seq);
        }
        for (long seq : sequence.keySet()) if (seq > newest) return false;
        return true;
    }

    private boolean timeConflict(Row row, TreeSet<Long> points) {
        Long lower = points.lower(row.seq);
        Long upper = points.higher(row.seq);
        return (lower != null && !ambiguous(lower) && sequence.get(lower).seconds > row.seconds)
                || (upper != null && !ambiguous(upper) && sequence.get(upper).seconds < row.seconds);
    }

    String audit(HistoryInventory after) {
        if (!hasGaps()) {
            return boundedRange ? "预检已检查区间内未发现缺号" : "预检未发现缺号，边界或冲突仍待核实";
        }
        long total = 0, restored = 0, recalled = 0, absent = 0;
        long boundaryChanged = 0, conflict = 0, time = 0, outside = 0, transientRecall = 0, incomplete = 0;
        int closed = 0;
        boolean ready = complete && after.complete && ordered && after.ordered;
        TreeSet<Long> observed = new TreeSet<>();
        TreeSet<Long> anchors = new TreeSet<>();
        TreeSet<Long> finalRows = new TreeSet<>();
        if (ready) {
            anchors.addAll(sequence.keySet());
            finalRows.addAll(after.sequence.keySet());
            observed.addAll(finalRows);
            observed.addAll(after.recalls);
            observed.addAll(after.blocked);
            observed.addAll(recalls);
        }
        for (Gap gap : initialGaps) {
            long width = gap.high - gap.low - 1;
            total += width;
            if (!ready) {
                incomplete += width;
                continue;
            }
            long remaining = width;
            long resolved = 0;
            // Positive evidence is local to this sequence. A changed endpoint must not
            // invalidate unrelated rows that have become visible inside the same gap.
            for (long seq : observed.subSet(gap.low, false, gap.high, false)) {
                remaining--;
                Row row = after.sequence.get(seq);
                if (after.ambiguous(seq) || (row != null && positions.containsKey(row.id))) {
                    conflict++;
                } else if (row != null && (row.seconds < start || row.seconds > end)) {
                    outside++;
                } else if (row != null && after.timeConflict(row, finalRows)) {
                    time++;
                } else if (after.recalled(seq)) {
                    recalled++;
                    resolved++;
                } else if (recalled(seq) || row == null) {
                    transientRecall++;
                } else {
                    restored++;
                    resolved++;
                }
            }
            if (resolved == width) closed++;
            if (remaining == 0) continue;
            // Absence needs two comparable endpoints. Count ranges without expanding them.
            Long lower = anchors.floor(gap.low);
            Long upper = anchors.ceiling(gap.high);
            if (lower == null || upper == null || !stable(lower, after) || !stable(upper, after)) {
                boundaryChanged += remaining;
            } else if (sequence.get(lower).seconds > sequence.get(upper).seconds) {
                time += remaining;
            } else if (sequence.get(lower).seconds < start) {
                outside += remaining;
            } else {
                absent += remaining;
            }
        }
        long unknown = total - restored - recalled - absent;
        return "预检缺号 " + total + " 个 · 已核清 " + closed + "/" + initialGaps.size() + " 段"
                + "\n确认补齐 " + restored + " 个 · 新确认撤回 " + recalled + " 个"
                + "\n仍缺 " + absent + " 个 · 无法确认 " + unknown + " 个"
                + (unknown == 0 ? "" : "\n无法确认原因（个）· 边界变化或缺失 " + boundaryChanged
                    + " · 标识或序号冲突 " + conflict + " · 时间异常 " + time
                    + " · 超出或跨越时段 " + outside + " · 撤回待核实 " + transientRecall
                    + " · 清单不完整 " + incomplete)
                + (!ready ? "\n前后清单未核对完成，无法确认原缺口" : "")
                + (!boundedRange ? "\n预检边界或冲突待核实，仅统计已发现的缺号" : "");
    }

    String inspect() {
        initialGaps.clear();
        TreeSet<Long> points = new TreeSet<>(sequence.keySet());
        points.addAll(recalls);
        points.addAll(blocked);
        long previous = 0;
        int uncertain = 0;
        long gaps = 0;
        long missing = 0;
        long pages = 0;
        boolean reached = false;
        long lastTime = Long.MAX_VALUE;
        for (long seq : points.descendingSet()) {
            Row row = sequence.get(seq);
            if (previous != 0 && previous - seq > 1) {
                long width = previous - seq - 1;
                initialGaps.add(new Gap(seq, previous));
                gaps++;
                missing += width;
                pages += 1 + (width - 1) / HistorySource.PAGE_SIZE;
            }
            if (ambiguous(seq) || (row != null && row.seconds > lastTime)) uncertain++;
            if (row != null) lastTime = row.seconds;
            if (row != null && row.seconds < start) {
                reached = true;
                break;
            }
            previous = seq;
        }
        boolean bounded = reached && complete && ordered;
        conflictsFound = uncertain;
        missingCount = missing;
        boundedRange = bounded && uncertain == 0;
        return "本地已有 " + ids.size() + " 条 · 撤回关联 " + recalls.size() + " 个序号"
                + "\n重复序号 " + siblings.size() + " 处 · 已解决 " + resolved() + " 处"
                + "\n未解决冲突 " + uncertain + " 处 · 疑似缺口 " + gaps + " 段"
                + "\n已知区间内缺号 " + missing + " 个"
                + (bounded && uncertain == 0 ? "\n按缺号粗估旧页 " + pages + " 组"
                        : "\n边界或冲突待核实，无法估算旧页")
                + (bounded && uncertain == 0 && gaps == 0 ? "\n已检查区间内未发现缺口" : "")
                + (!reached ? "\n本地记录尚未覆盖目标时间" : "");
    }

    private int resolved() {
        int count = 0;
        for (long seq : siblings.keySet()) if (!ambiguous(seq)) count++;
        return count;
    }

    String conflicts() {
        return "类型/子类型配对 " + pairs + "\n普通与提示配对 " + mixed + " 次 · 跨序号 ID 冲突 "
                + idConflicts + " 次 · 精度差异 " + precision + " 次 · 重复读取 " + duplicates
                + " 次 · 备用锚点匹配 " + anchorMatches + " 次";
    }

    void seed(List<Row> rows) {
        for (Row row : rows) {
            noteRecall(row);
            if (row.valid()) remember(row);
        }
        missingFromIndex.addAll(ids);
    }

    // Even a short page is not proof of exhaustion. Continue until a real boundary or empty page.
    boolean append(List<Row> rows) {
        Row oldest = null;
        for (Row row : rows) {
            noteRecall(row);
            if (!row.valid()) continue;
            if (cursor != null && row.seq > cursor.seq) ordered = false;
            if (oldest == null || row.seq < oldest.seq
                    || (row.seq == oldest.seq && oldest.notice && !row.notice)) oldest = row;
            missingFromIndex.remove(row.id);
            remember(row);
        }
        if (!rows.isEmpty() && (oldest == null || (cursor != null && oldest.seq >= cursor.seq))) {
            reason = "本地分页未推进";
            return false;
        }
        if (oldest != null) cursor = oldest;
        if (!ordered) {
            reason = "本地分页顺序异常";
        } else if (rows.isEmpty() || oldest.seconds < start) {
            complete = missingFromIndex.isEmpty() && cursor != null;
            reason = complete ? "已核对" : "本地样本覆盖不足";
        } else if (positions.size() + recalls.size() >= MAX_INDEX) {
            reason = "本地索引达到内存预算";
        } else {
            return true;
        }
        return false;
    }

    // Return a verified prefix, even a single row. The next request is always anchored to a real row.
    // No missing range is inferred from a page size, and only a positively identified recall can bridge a hole.
    List<Row> localPage(Row anchor, int size) {
        boundary = null;
        holeWidth = 0;
        if (anchor == null || !ordered) {
            boundary = "本地清单顺序异常";
            return null;
        }
        Row known = sequence.get(anchor.seq);
        if (!anchorMatches(anchor, known)) {
            boundary = "锚点不一致";
            return null;
        }
        Row previous = known != null && anchor.type == 5 ? known : anchor;
        long seq = anchor.seq;
        List<Row> page = new ArrayList<>(size);
        while (page.size() < size) {
            seq--;
            Row row = sequence.get(seq);
            if (ambiguous(seq)) {
                boundary = blocked.contains(seq) ? "标识或时间冲突" : "同序号边界冲突";
                break;
            }
            if (row == null) {
                if (recalls.contains(seq)) {
                    crossed.add(seq);
                    continue;
                }
                if (seq < lowest) {
                    boundary = "超出本地清单";
                } else {
                    boundary = "缺少序号";
                    // Only measure the run. Never use this estimate to advance the cursor.
                    while (holeWidth < 29 && !sequence.containsKey(seq - holeWidth)
                            && !recalls.contains(seq - holeWidth)) holeWidth++;
                }
                break;
            }
            if (row.seconds > previous.seconds || row.id == previous.id) {
                boundary = row.id == previous.id ? "标识重复" : "时间倒序异常";
                break;
            }
            page.add(row);
            List<Row> other = siblings.get(seq);
            if (other != null) page.addAll(other);
            if (row.seconds < start) break;
            previous = row;
        }
        return page.isEmpty() ? null : page;
    }

    void clear() {
        initialGaps.clear();
        recalls.clear();
        localReferences.clear();
        crossed.clear();
        sequence.clear();
        siblings.clear();
        blocked.clear();
        pairs.clear();
        positions.clear();
        ids.clear();
        missingFromIndex.clear();
    }
}
