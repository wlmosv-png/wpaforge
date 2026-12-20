# -*- coding: utf-8 -*-
import sys

MA = 'app/src/main/java/io/github/wlmosv_png/wpaforge/MainActivity.java'


def rep(old, new, cnt=1):
    s = open(MA, encoding='utf-8').read()
    n = s.count(old)
    if n != cnt:
        print('COUNT_MISMATCH', n, 'expected', cnt, '::', old[:150].replace('\n', '\\n'))
        sys.exit(1)
    open(MA, 'w', encoding='utf-8').write(s.replace(old, new, 1))
    print('OK ::', old[:56].replace('\n', ' '))


# ── 把 switchHint 提到两个分支之前，计划分支也用 ──────────────────────
rep('''        if (RUN_PLAN.equals(runningMode())) {
            io.github.wlmosv_png.wpaforge.audit.DictPlan lp = livePlan();''',
'''        /* 「换跑法不用先停止」这句必须覆盖**两种**暂停态（1.9.114）。
         *
         * 第一版只加在单字典分支里，而计划暂停时走的是上面的计划分支 ——
         * 恰恰是用户报的那个场景（多字典计划跑了一会暂停），提示没出现。
         * 真机截图抓到的就是这一条。 */
        final TaskQueue.Task liveNow = liveQueueTask();
        final String switchHint = (liveNow != null
                && liveNow.state == io.github.wlmosv_png.wpaforge.audit.TaskQueue.State.PAUSED)
                ? L.s("\\n想换跑法？直接点上面那行字典，不用先停止",
                      "\\nSwitch anytime \\u2014 tap the dictionary line above, no Stop needed")
                : "";

        if (RUN_PLAN.equals(runningMode())) {
            io.github.wlmosv_png.wpaforge.audit.DictPlan lp = livePlan();''')

# 计划分支：带上 switchHint
rep('''                    dictStatus.setText(L.s(
                            (lp.autoAdvance ? "自动连跑" : "单本停")
                                    + " · 剩余 " + left + " 本未跑 · 命中即停",
                            (lp.autoAdvance ? "auto-advance" : "stop each")
                                    + " · " + left + " left · stops on hit"));
                    /* 运行中才在这里收工；终态继续往下走单字典分支。 */
                    return;''',
'''                    dictStatus.setText(L.s(
                            (lp.autoAdvance ? "自动连跑" : "单本停")
                                    + " · 剩余 " + left + " 本未跑 · 命中即停",
                            (lp.autoAdvance ? "auto-advance" : "stop each")
                                    + " · " + left + " left · stops on hit")
                            + switchHint);
                    dictStatus.setMaxLines(switchHint.isEmpty() ? 2 : 3);
                    /* 运行中才在这里收工；终态继续往下走单字典分支。 */
                    return;''')

# 单字典分支：去掉自己那份重复定义，改用统一的
rep('''            /* 用户原话：「难道只有停止才管用吗？」（1.9.114）
             *
             * 暂停状态下这一行必须**说出口**：换跑法直接点上面那行就行，
             * 不需要先停止。旧界面从来没写过这句，用户只能自己试
             * —— 试出来的结论就是「必须先停止」，因为它当时真的是这样。 */
            final String switchHint = (liveT.state == io.github.wlmosv_png.wpaforge.audit
                    .TaskQueue.State.PAUSED)
                    ? L.s("\\n想换跑法？直接点上面那行，不用先停止", "")
                    : "";''',
'''            /* switchHint 在方法开头按「本目标是否有 PAUSED 任务」算好了，
             * 两种跑法共用一份 —— 同一句话只写一次，不各写一版。 */''')

print('DONE')
