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


# ── ① 新增 applyUserDict：用户动作专用入口（成功后交接）──────────────
rep('''    /** 统一入口：设为当前字典 + 刷新界面显示（来源代码见 SRC_*） */
    private void applyDict(java.util.List<Candidate> list, String name, String path) {
        applyDict(list, name, path, "");
    }''',
'''    /** 统一入口：设为当前字典 + 刷新界面显示（来源代码见 SRC_*） */
    private void applyDict(java.util.List<Candidate> list, String name, String path) {
        applyDict(list, name, path, "");
    }

    /**
     * **用户主动换字典**的唯一入口（1.9.114）。
     *
     * <p>与 {@link #applyDict} 的区别只有一件事，但它是关键的一件事：
     * 应用成功后立刻完成**跑法交接**（{@link #adoptSingleDictMode}）——
     * 把本目标旧跑法的待办作废，让「继续」不再指向另一本字典。
     *
     * <h3>为什么用 dictEpoch 判断成功，而不是改 applyDict 的签名</h3>
     * {@code applyDict} 有 7 个调用点，其中恢复路径（重启后从快照还原）、
     * 清空路径都**不是**用户的换字典动作，绝不能在那些路径上作废旧任务。
     * 用「代际是否变化」判断，既不碰既有签名，也不会误伤非用户路径：
     * 只有 {@code applyDict} 真正走进成功分支时 {@code dictEpoch} 才会自增。
     */
    private void applyUserDict(java.util.List<Candidate> list, String name, String path,
                               String source) {
        final int before = dictEpoch;
        applyDict(list, name, path, source);
        if (dictEpoch != before) {
            adoptSingleDictMode(name);
        }
    }''')

# ── ② 四处用户动作改用 applyUserDict ──────────────────────────────────
rep('''                applyDict(fresh, nm, path, SRC_PROFILE);''',
'''                applyUserDict(fresh, nm, path, SRC_PROFILE);''')
rep('''                applyDict(list, nm, path, SRC_GENERIC);''',
'''                applyUserDict(list, nm, path, SRC_GENERIC);''')
rep('''                applyDict(rl, e.name, e.file.getAbsolutePath(), SRC_FILE);''',
'''                applyUserDict(rl, e.name, e.file.getAbsolutePath(), SRC_FILE);''')
rep('''                applyDict(fresh, nm, path, SRC_PROFILE);''',
'''                applyUserDict(fresh, nm, path, SRC_PROFILE);''')

print('DONE')
