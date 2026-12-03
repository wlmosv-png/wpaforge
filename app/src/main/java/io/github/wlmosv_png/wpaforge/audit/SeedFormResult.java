package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.L;

import java.util.ArrayList;
import java.util.List;

/**
 * 线索表单的读取结果（2026-12-05 定向派生整改）。
 *
 * <h3>解决什么问题</h3>
 * 旧实现 {@code readSeedForm} 逐个调用 {@code SeedModel.addPhone/addName/addCustom}
 * 却**完全忽略返回值**：
 * <pre>
 *   for (String p : splitComma(phone.getText().toString())) {
 *       SeedModel.addPhone(m, p);      // 返回值丢弃
 *   }
 * </pre>
 * 用户填 4 个手机号，其中 3 个格式不对（含空格、带 +86、填成固话），
 * 结果只有 1 个进模型 —— **界面上看不出任何异常**，
 * 用户会以为系统已经按 4 个号派生了。
 *
 * <p>本类把「被接受的部分」与「被拒绝的条目 + 原因」一起返回，
 * 让每一次丢弃都**可见、可解释、可追溯**。
 *
 * <h3>不阻止保存</h3>
 * <p>用户可能就是想跳过某个字段，所以拒绝项**不阻止保存**，
 * 但必须让他看见 —— 这是「透明」与「强制」的区别。
 */
public final class SeedFormResult {

    /** 一条被拒绝的输入。 */
    public static final class Rejected {
        /** 字段名（中文，界面直接显示） */
        public final String fieldZh;
        public final String fieldEn;
        /** 用户输入的原文 */
        public final String raw;
        /** 拒绝原因（中文，含具体要求） */
        public final String reasonZh;
        public final String reasonEn;

        public Rejected(String fieldZh, String fieldEn, String raw,
                        String reasonZh, String reasonEn) {
            this.fieldZh = fieldZh;
            this.fieldEn = fieldEn;
            this.raw = raw == null ? "" : raw;
            this.reasonZh = reasonZh;
            this.reasonEn = reasonEn;
        }

        public String field() {
            return L.s(fieldZh, fieldEn);
        }

        public String reason() {
            return L.s(reasonZh, reasonEn);
        }

        /** 一行可读文本：「手机号「138 0013 8000」：需 11 位纯数字」 */
        public String line() {
            return L.s(field() + "「" + raw + "」：" + reason(),
                    field() + " \"" + raw + "\": " + reason());
        }
    }

    /** 被接受的部分 */
    public final SeedModel model;
    /** 被拒绝的条目（空表示全部接受） */
    public final List<Rejected> rejected;

    public SeedFormResult(SeedModel model, List<Rejected> rejected) {
        this.model = model == null ? new SeedModel() : model;
        this.rejected = rejected == null ? new ArrayList<>() : rejected;
    }

    public boolean hasRejected() {
        return !rejected.isEmpty();
    }

    /** 被接受的有效项数（手机 + 姓名 + 自由词 + 4 个单值字段） */
    public int acceptedCount() {
        int n = model.phones.size() + model.names.size() + model.customs.size();
        if (!SeedModel.t(model.birthday).isEmpty()) n++;
        if (!SeedModel.t(model.houseNo).isEmpty()) n++;
        if (!SeedModel.t(model.landline).isEmpty()) n++;
        if (!SeedModel.t(model.oldPassword).isEmpty()) n++;
        return n;
    }

    /** 被拒绝的条目数 */
    public int rejectedCount() {
        return rejected.size();
    }

    /**
     * 给用户看的一段话（保存后弹窗用）。
     *
     * <p>只在有拒绝时返回非空 —— 全部接受时不打扰用户。
     */
    public String summary() {
        if (rejected.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        sb.append(L.s("已保存 " + acceptedCount() + " 项，以下 "
                        + rejected.size() + " 项无法识别，已忽略：\n\n",
                "Saved " + acceptedCount() + " item(s). "
                        + rejected.size() + " could not be parsed and were ignored:\n\n"));
        for (Rejected r : rejected) {
            sb.append("· ").append(r.line()).append('\n');
        }
        sb.append('\n').append(L.s("这些条目不会参与派生。需要的话请按上面的要求修改后重填。",
                "These entries are not used for derivation. "
                        + "Fix them per the requirements above and re-enter if needed."));
        return sb.toString();
    }
}
