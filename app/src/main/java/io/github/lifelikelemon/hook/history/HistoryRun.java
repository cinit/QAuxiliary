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

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import io.github.qauxv.bridge.AppRuntimeHelper;
import io.github.qauxv.config.ConfigManager;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** A single foreground job. Every callback and timer is serialized on the main looper. */
final class HistoryRun {

    interface Observer {
        void changed(String message);
        void warn(long minutes);
    }

    private enum Step { BEFORE, INDEX, FIRST, REFRESH, LOCAL, NEARBY, PREVIOUS, AFTER, CHECK }

    static final String REPORT = "group_history_p2_last_report";
    private static final int TIMEOUT = 30000;
    private static HistoryRun owner;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final HistorySource source;
    private final String account;
    private final int lowSeconds;
    private final int highSeconds;
    private final int warnMinutes;
    private final HistoryInventory before;
    private final HistoryInventory after;
    private final ArrayDeque<String> trace = new ArrayDeque<>();
    boolean checkOnly;
    String inspection;
    private final Map<String, Long> reasonWait = new LinkedHashMap<>();
    private final Map<String, Integer> reasons = new LinkedHashMap<>();
    private final Runnable load = this::request;
    private final Runnable timeout = () -> {
        pending = false;
        finish("等待 QQ 回调超时，已停止");
    };
    private Step step = Step.BEFORE;
    private Observer observer;
    private List<HistoryScan.Row> local;
    private long began;
    private long waitMillis;
    private long waitSince = -1;
    private long waitTotal;
    private long refreshWait;
    private int refreshWaits;
    private int refreshCalls;
    private String finalCoverage = "未完成最终回读";
    private long waitUntil;
    private long pageWait;
    private long existingWait;
    private int existingPages;
    private int localRows;
    private int olderCalls;
    private int returned;
    private int previousReturned;
    private int probes;
    private int hits;
    private int probeRows;
    private long probeMs;
    private long avoidedMs;
    private boolean canProbe;
    private int newSegments;
    private int traceCount;
    private boolean inNewSegment;
    String report;
    private long serviceMillis;
    private long requestStart;
    private int ticket;
    private int waits;
    private int localPages;
    private boolean warned;
    private boolean pending;
    private String outcome;
    final HistoryScan scan;
    boolean paused;
    boolean finished;
    String summary;
    String overview;

    HistoryRun(HistorySource source, String account, long start, long end, int lowSeconds,
            int highSeconds, int warnMinutes, Observer observer) {
        this.source = source;
        this.account = account;
        this.lowSeconds = lowSeconds;
        this.highSeconds = highSeconds;
        this.warnMinutes = warnMinutes;
        this.observer = observer;
        before = new HistoryInventory(start, end);
        after = new HistoryInventory(start, end);
        scan = new HistoryScan(start, end);
    }

    void start() {
        began = SystemClock.elapsedRealtime();
        if (owner != null) {
            finish("上一任务尚未结束，请稍后再试");
            return;
        }
        owner = this;
        request();
    }

    private void endWait() {
        if (waitSince < 0) return;
        long elapsed = SystemClock.elapsedRealtime() - waitSince;
        record("等待 " + elapsed + " ms");
        waitTotal += elapsed;
        if (step == Step.REFRESH) refreshWait += elapsed;
        pageWait += elapsed;
        waitMillis = Math.max(0, waitMillis - elapsed);
        waitSince = -1;
    }

    void pause() {
        if (finished || paused) return;
        paused = true;
        handler.removeCallbacks(load);
        endWait();
        observer.changed(pending ? "已暂停，等待当前请求结束" : "已暂停");
    }

    void resume() {
        if (finished || !paused) return;
        paused = false;
        if (pending) observer.changed("等待 QQ 完成当前请求");
        else schedule();
    }

    void stop() {
        if (!finished) finish("已停止，保留已加载的记录");
    }

    private void record(String line) {
        traceCount++;
        if (trace.size() == 8192) trace.removeFirst();
        trace.addLast(line);
    }

    private void release() {
        if (owner == this) owner = null;
    }

    static String duration(long millis) {
        if (millis < 1000) return millis + " 毫秒";
        if (millis < 60000) return String.format(Locale.ROOT, "%.2f 秒", millis / 1000.0);
        return (millis / 60000) + " 分 " + (millis / 1000 % 60) + " 秒";
    }

    private int requested() {
        switch (step) {
            case BEFORE:
            case AFTER: return HistorySource.SAMPLE;
            case INDEX:
            case CHECK: return HistorySource.INDEX_SIZE;
            case FIRST:
            case REFRESH: return HistorySource.FIRST_SIZE;
            case PREVIOUS:
            case NEARBY: return HistorySource.PAGE_SIZE;
            default: return 0;
        }
    }

    private void finish(String message) {
        if (finished) return;
        finished = true;
        endWait();
        handler.removeCallbacksAndMessages(null);
        // A closed dialog cannot cancel a request already handed to QQ.
        if (pending) handler.postDelayed(this::release, TIMEOUT);
        else release();
        long elapsed = SystemClock.elapsedRealtime() - began;
        summary = message + "\n\n本次获取 " + scan.ids.size() + " 条（时段内去重）"
                + "\n本地已有 " + scan.localCount + " 条"
                + "\n回读新增可见 " + scan.visible + " 条"
                + "\n服务器补回（估算） " + scan.estimated + " 条"
                + "\n来源未确认 " + scan.unknown() + " 条"
                + "\n\n新增集中在 " + newSegments + " 段  ·  识别撤回断号 " + before.crossed.size() + " 处"
                + "\n本地快速翻页 " + localPages + " 组（" + localRows + " 条）"
                + "\n原生旧页调用 " + olderCalls + " 次  ·  安排等待 " + waits + " 次"
                + "\n局部回读 " + probes + " 次 · 命中 " + hits + " 次 · 采用 " + probeRows + " 条"
                + "\n总用时 " + duration(elapsed) + "  ·  翻页等待 " + duration(waitTotal);
        if (scan.localCount < scan.ids.size() && !before.complete) {
            summary += "\n初始清单不完整，未将新增记录归为服务器补回。";
        }
        if (checkOnly) {
            summary = message + "\n\n" + (inspection == null ? "预检未完成" : inspection)
                    + "\n未发起首屏或旧页加载 · 耗时 " + duration(elapsed);
        }
        if (!checkOnly) {
            summary += "\n\n缺口核对（按序号）\n" + (inspection == null ? "预检未完成"
                    : before.coverage("补齐前") + "\n" + finalCoverage + "\n" + before.audit(after));
        }
        String title = "已翻过目标时间".equals(message) ? "已到达所选时段起点" : message;
        if (checkOnly) {
            overview = title + (inspection == null ? "" : "\n本地已有 " + before.ids.size() + " 条\n" + before.plainStatus());
        } else {
            overview = title + "\n时段内共 " + scan.ids.size() + " 条 · 原有 " + scan.localCount + " 条"
                    + "\n新增消息 " + scan.visible + " 条 · 用时 " + duration(elapsed);
            if (after.complete) overview += "\n" + after.plainStatus();
            else if (inspection != null && scan.localCount == scan.ids.size() && !before.hasGaps()) {
                overview += "\n" + before.plainStatus();
            } else {
                overview += "\n最终结果未核实，可查看本地记录。";
            }
        }
        if (ticket > 0 && sameAccount()) {
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT);
            StringBuilder header = new StringBuilder(HistoryReport.header(checkOnly ? "预检" : "补齐")).append(summary)
                    .append("\n进程内群标记 ").append(source.groupTag())
                    .append("\n旧页请求总量 ").append(olderCalls * (long) HistorySource.PAGE_SIZE)
                    .append(" 条 · 实际返回 ").append(previousReturned).append(" 条")
                    .append("\n局部回读耗时 ").append(probeMs).append(" ms · 完整命中可避等待估算 ")
                    .append(avoidedMs).append(" ms")
                    .append("\n选择范围 ").append(fmt.format(new Date(scan.start * 1000L)))
                    .append(" 至 ").append(fmt.format(new Date(scan.end * 1000L)))
                    .append("\n间隔 ").append(lowSeconds).append("～").append(highSeconds).append(" 秒")
                    .append("\n补齐前清单 ").append(before.ids.size()).append(" 条 · ").append(before.reason)
                    .append("\n回读清单 ").append(after.ids.size()).append(" 条 · ").append(after.reason)
                    .append("\n重叠 ").append(scan.overlaps).append(" 条 · 无回读确认 ")
                    .append(scan.ids.size() - scan.localCount - scan.visible).append(" 条")
                    .append("\n原生整组已有旧页 ").append(existingPages).append(" 组 · 等待 ").append(existingWait)
                    .append(" ms\n安排等待 ").append(waits).append(" 次 · 实际累计 ").append(waitTotal)
                    .append(" ms · 任务总计 ").append(elapsed).append(" ms")
                    .append("\n").append(before.recallSummary())
                    .append("\n").append(before.conflicts())
                    .append("\n首屏刷新 ").append(refreshCalls).append(" 次 · 等待 ").append(refreshWaits)
                    .append(" 次 · ").append(refreshWait).append(" ms")
                    .append("\n旧页等待 ").append(waits - refreshWaits).append(" 次 · ")
                    .append(waitTotal - refreshWait).append(" ms")
                    .append("\n各原因等待毫秒 ").append(reasonWait)
                    .append("\n原生旧页原因 ").append(reasons.isEmpty() ? "无" : reasons)
                    .append("\n新增按开始前未见的相邻组分段。原生加载可能命中缓存，服务器来源是估算。\n");
            report = render(header, 8192);
            try {
                ConfigManager cfg = ConfigManager.getExFriendCfg();
                if (cfg != null) cfg.putString(REPORT, trace.size() <= 512 ? report : render(header, 512)).apply();
            } catch (RuntimeException | LinkageError ignored) {
                summary += "\n保存诊断失败";
            }
        }
        trace.clear();
        local = null;
        before.clear();
        after.clear();
        observer.changed(message);
        observer = null;
    }

    private String render(StringBuilder header, int limit) {
        int skip = trace.size() - limit;
        StringBuilder result = new StringBuilder(header).append("\n最近 ").append(Math.min(trace.size(), limit))
                .append(" 条诊断（共 ").append(traceCount).append(" 条）\n");
        for (String line : trace) {
            if (--skip < 0) result.append(line).append('\n');
        }
        return result.toString();
    }

    private boolean sameAccount() {
        try {
            return account.equals(AppRuntimeHelper.getAccount());
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    private void request() {
        if (finished || paused || pending) return;
        endWait();
        waitMillis = 0;
        if (!sameAccount()) {
            finish("登录状态已变化，已停止");
            return;
        }
        if (step == Step.LOCAL) {
            acceptPage(local, false, 0);
            return;
        }
        if (step == Step.REFRESH) refreshCalls++;
        if (step == Step.PREVIOUS) {
            olderCalls++;
            String reason = before.boundary;
            reasons.put(reason, reasons.getOrDefault(reason, 0) + 1);
            reasonWait.put(reason, reasonWait.getOrDefault(reason, 0L) + pageWait);
            String width = before.holeWidth == 0 ? "" : before.holeWidth > HistorySource.PAGE_SIZE
                    ? "（超过一页）" : "（连续 " + before.holeWidth + " 个）";
            record("请求旧页 · " + reason + width + " · 本次等待 " + pageWait + " ms");
        }
        if (step == Step.NEARBY) probes++;
        int id = ++ticket;
        record("调用 " + id + " · " + step + " · 请求 " + requested() + " 条");
        pending = true;
        observer.changed(step == Step.NEARBY ? "正在检查本地记录"
                : step == Step.BEFORE || step == Step.INDEX ? "正在核对本地记录（" + before.ids.size() + " 条）"
                : step == Step.AFTER || step == Step.CHECK ? "正在确认哪些消息已保存（" + after.ids.size() + " 条）"
                : scan.pages == 0 ? "正在读取最新消息" : "正在查找更早的消息");
        handler.postDelayed(timeout, TIMEOUT);
        requestStart = SystemClock.elapsedRealtime();
        HistorySource.Callback cb = (rows, status, error, rawCount) ->
                handler.post(() -> receive(id, rows, status, error, rawCount));
        try {
            switch (step) {
                case BEFORE:
                case AFTER:
                    source.sample(cb);
                    break;
                case NEARBY:
                    source.nearby(scan.oldest, cb);
                    break;
                case INDEX:
                case CHECK:
                    source.index(step == Step.INDEX ? before : after, cb);
                    break;
                default:
                    source.load(scan.oldest, step == Step.REFRESH, cb);
                    break;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            pending = false;
            finish("QQ 消息接口调用失败（" + e.getClass().getSimpleName() + "）");
        }
    }

    private void receive(int id, List<HistoryScan.Row> rows, HistorySource.Status status,
            String error, int rawCount) {
        if (ticket != id || !pending) return;
        pending = false;
        if (finished) {
            handler.removeCallbacksAndMessages(null);
            release();
            return;
        }
        handler.removeCallbacks(timeout);
        if (!sameAccount()) {
            finish("登录状态已变化，已停止");
            return;
        }
        long cost = SystemClock.elapsedRealtime() - requestStart;
        returned = rawCount;
        if (step == Step.PREVIOUS) previousReturned += returned;
        record("回调 " + id + " · " + step + " · " + cost + " ms · 请求 " + requested()
                + " 条 · 实际返回 " + returned + " 条" + " · " + status);
        if (error != null) {
            finish(error);
            return;
        }
        switch (step) {
            case NEARBY:
                acceptNearby(rows, cost);
                return;
            case BEFORE:
            case AFTER:
                boolean initial = step == Step.BEFORE;
                (initial ? before : after).seed(rows);
                step = initial ? Step.INDEX : Step.CHECK;
                schedule();
                return;
            case INDEX:
            case CHECK:
                HistoryInventory index = step == Step.INDEX ? before : after;
                if (status == HistorySource.Status.UNSUPPORTED) {
                    index.reason = "当前接口不支持完整清单";
                } else if (index.append(rows)) {
                    schedule();
                    return;
                }
                if (step == Step.CHECK) {
                    scan.compare(before, after);
                    if (after.complete) {
                        String detail = after.inspect();
                        finalCoverage = after.coverage("补齐后");
                        record("最终本地检查 · " + detail.replace('\n', ' '));
                    } else {
                        finalCoverage = "补齐后清单不完整，无法统计最终缺口";
                    }
                    finish(outcome);
                } else {
                    inspection = before.inspect();
                    record("本地预检 · " + inspection.replace('\n', ' '));
                    if (checkOnly) {
                        finish("本地检查结束");
                        return;
                    }
                    step = Step.FIRST;
                    schedule();
                }
                return;
            default:
                serviceMillis += cost;
                waitUntil = SystemClock.elapsedRealtime()
                        + ThreadLocalRandom.current().nextLong(1000L * lowSeconds, 1000L * highSeconds + 1);
                if (status == HistorySource.Status.REFRESH_FIRST) {
                    // A provisional first view can be older than a gap. Only the refreshed page
                    // may advance the cursor, even when the old view is already past the target.
                    step = Step.REFRESH;
                    if (before.matchesLocalHead(rows)) {
                        record("首屏与完整本地清单一致 · 立即刷新");
                        waitUntil = 0;
                    } else {
                        record("首屏或清单待核实 · 保留刷新间隔");
                    }
                    delayedPage();
                    return;
                }
                canProbe = step == Step.PREVIOUS && before.complete;
                acceptPage(before.withCompanions(rows), status == HistorySource.Status.END, cost);
        }
    }

    private void acceptNearby(List<HistoryScan.Row> rows, long cost) {
        probeMs += cost;
        // Isolate newly visible rows from the immutable IDs used for source attribution.
        HistoryInventory window = new HistoryInventory(scan.start, scan.end);
        window.seed(rows);
        List<HistoryScan.Row> prefix = window.localPage(scan.oldest, HistorySource.PAGE_SIZE);
        if (prefix == null) {
            record("局部回读未命中 · " + window.boundary);
            step = Step.PREVIOUS;
            delayedPage();
            return;
        }
        int newRows = 0;
        for (HistoryScan.Row row : prefix) {
            if (row.seconds >= scan.start && !before.ids.contains(row.id)) newRows++;
        }
        hits++;
        HistoryScan.Row last = prefix.get(prefix.size() - 1);
        // Do not count a short prefix as a saved wait if another request may still be required.
        if (prefix.size() >= HistorySource.PAGE_SIZE || last.seconds < scan.start) {
            avoidedMs += Math.max(0, waitUntil - SystemClock.elapsedRealtime());
        }
        record("局部回读命中 · 采用 " + prefix.size() + " 条 · 初始清单未见 " + newRows + " 条");
        acceptPage(prefix, false, cost);
    }

    private void acceptPage(List<HistoryScan.Row> rows, boolean end, long cost) {
        int previousLocal = scan.localCount;
        int previousPages = scan.pages;
        HistoryScan.Result result = scan.accept(rows, before);
        if (scan.pages != previousPages) {
            int existing = scan.localCount - previousLocal;
            boolean hasNew = scan.lastSize > existing;
            if (hasNew && !inNewSegment) newSegments++;
            inNewSegment = hasNew;
            if (step == Step.LOCAL) {
                localPages++;
                localRows += scan.lastSize;
            } else if (step == Step.NEARBY) {
                probeRows += scan.lastSize;
            } else if (step == Step.PREVIOUS && scan.lastSize > 0 && !hasNew) {
                existingPages++;
                existingWait += pageWait;
            }
            record("#" + scan.pages + (step == Step.LOCAL ? " 本地" : step == Step.NEARBY ? " 局部回读" : " 原生")
                    + " · 请求 " + requested() + " 条 · "
                    + (step == Step.LOCAL ? "清单读取 " + rows.size() : "实际返回 " + returned)
                    + " 条 · " + cost
                    + " ms · 去重后 " + scan.lastSize + " · 已有 " + existing);
        }
        if (result != HistoryScan.Result.MORE || end) {
            switch (result) {
                case MORE: outcome = "已到 QQ 可见历史边界，尚未覆盖全部时段"; break;
                case TARGET: outcome = "已翻过目标时间"; break;
                case STALLED: outcome = "未取得更早的消息，已停止"; break;
                case EMPTY: outcome = "QQ 返回空页，未确认覆盖范围"; break;
                default: outcome = "没有可用的群消息边界，已停止"; break;
            }
            if (scan.localCount == scan.ids.size() && !before.hasGaps()) {
                after.reason = "无新增，无需回读";
                finalCoverage = "无新增及预检缺号，未重复回读";
                finish(outcome);
            } else {
                step = Step.AFTER;
                schedule();
            }
            return;
        }
        int recalls = before.crossed.size();
        local = before.localPage(scan.oldest, HistorySource.PAGE_SIZE);
        if (before.crossed.size() != recalls) record("已识别撤回断号 " + (before.crossed.size() - recalls) + " 处");
        if (local != null) {
            step = Step.LOCAL;
            schedule();
        } else if (canProbe && ("缺少序号".equals(before.boundary) || "超出本地清单".equals(before.boundary))) {
            canProbe = false;
            step = Step.NEARBY;
            schedule();
        } else {
            canProbe = false;
            step = Step.PREVIOUS;
            delayedPage();
        }
    }

    private void delayedPage() {
        pageWait = 0;
        // Local work since the previous native response already counts towards the interval.
        waitMillis = Math.max(0L, waitUntil - SystemClock.elapsedRealtime());
        if (waitMillis > 0) {
            waits++;
            if (step == Step.REFRESH) refreshWaits++;
        }
        schedule();
    }

    private void schedule() {
        if (paused) {
            observer.changed("已暂停");
            return;
        }
        if (waitMillis > 0) {
            long left = scan.estimateSeconds(serviceMillis + waitTotal);
            if (left > warnMinutes * 60L && !warned) {
                warned = true;
                pause();
                observer.warn((left + 59) / 60);
                return;
            }
            String eta = left > 0 ? "，预计还需约 " + ((left + 59) / 60) + " 分钟" : "";
            observer.changed("等待加载历史消息" + eta);
            waitSince = SystemClock.elapsedRealtime();
        } else if (step == Step.LOCAL && scan.pages % 10 == 0) {
            observer.changed("正在读取本地消息");
        }
        // Yield to the UI event loop even when no throttling is required.
        handler.postDelayed(load, waitMillis);
    }
}
