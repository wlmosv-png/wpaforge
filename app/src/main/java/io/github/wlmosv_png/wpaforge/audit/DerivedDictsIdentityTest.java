package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.L;

/**
 * 文件身份测试（2026-12-05 文件身份整改）。
 *
 * <p>钉住两件事：
 * <ol>
 *   <li><b>文件名不随语言变</b> —— {@link DerivedDicts#targetedName} 恒用中文前缀；</li>
 *   <li><b>groupKey 归一化双语前缀</b> —— 中文名与英文名的同一份内容必须归到同一组，
 *       否则 {@code sameGroup()} 认不出对方，两份并存（真机已复现）。</li>
 * </ol>
 */
public final class DerivedDictsIdentityTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) pass++;
        else {
            fail++;
            System.out.println("  FAIL " + name + (detail.isEmpty() ? "" : "  → " + detail));
        }
    }

    private static void setZh(boolean v) {
        try {
            java.lang.reflect.Field f = L.class.getDeclaredField("zh");
            f.setAccessible(true);
            f.setBoolean(null, v);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static void main(String[] a) {
        System.out.println("== 1. 文件名不随语言变 ==");
        {
            setZh(true);
            String zhName = DerivedDicts.targetedName("B214", "d710dbcf");
            setZh(false);
            String enName = DerivedDicts.targetedName("B214", "d710dbcf");
            setZh(true);

            ok("中文环境用中文前缀", zhName.startsWith("定向派生 · "), zhName);
            ok("英文环境的文件名**仍是中文前缀**（磁盘标识与语言解耦）",
                    enName.startsWith("定向派生 · "), enName);
            ok("两种语言下文件名完全一致", zhName.equals(enName), zhName + " vs " + enName);
            ok("不含英文前缀 Targeted", !zhName.contains("Targeted"), zhName);
        }

        System.out.println("== 2. groupKey 归一化双语前缀 ==");
        {
            String zh = "定向派生 · B214 · d710dbcf";
            String en = "Targeted · B214 · d710dbcf";
            String oldZh = "SSID 派生 · B214";
            String oldEn = "SSID-derived B214";

            String gzh = DerivedDicts.groupKey(zh);
            String gen = DerivedDicts.groupKey(en);
            ok("中文名与英文名 groupKey 相等（核心修复）",
                    gzh.equals(gen), gzh + " vs " + gen);
            ok("中文名与旧 SSID 派生名 groupKey 相等",
                    gzh.equals(DerivedDicts.groupKey(oldZh)),
                    gzh + " vs " + DerivedDicts.groupKey(oldZh));
            ok("SSID-derived 也归一",
                    gzh.equals(DerivedDicts.groupKey(oldEn)),
                    gzh + " vs " + DerivedDicts.groupKey(oldEn));
            ok("不同目标仍然分开",
                    !gzh.equals(DerivedDicts.groupKey("定向派生 · B209 · d710dbcf")),
                    gzh + " vs " + DerivedDicts.groupKey("定向派生 · B209 · d710dbcf"));
        }

        System.out.println("== 3. isDerivedName 仍认所有历史写法 ==");
        {
            ok("认定向派生", DerivedDicts.isDerivedName("定向派生 · B214"), "");
            ok("认 Targeted", DerivedDicts.isDerivedName("Targeted · B214"), "");
            ok("认 SSID 派生", DerivedDicts.isDerivedName("SSID 派生 · 2.4G-3"), "");
            ok("认 SSID-derived", DerivedDicts.isDerivedName("SSID-derived X"), "");
            ok("认内置生成器", DerivedDicts.isDerivedName("内置生成器"), "");
            ok("认历史名 00 内置生成器", DerivedDicts.isDerivedName("00 内置生成器"), "");
            ok("不认用户自己的表", !DerivedDicts.isDerivedName("我的表"), "");
        }

        System.out.println("== 4. 生成器名 groupKey 仍走常量 ==");
        {
            ok("内置生成器与 Built-in generator 同组",
                    DerivedDicts.groupKey("内置生成器")
                            .equals(DerivedDicts.groupKey("Built-in generator")), "");
            ok("生成器组名是常量", DerivedDicts.groupKey("内置生成器")
                    .equals(DerivedDicts.GROUP_GENERATOR), "");
        }

        System.out.println("== 5. sameGroup 能认出双语旧产物 ==");
        {
            java.io.File dir = new java.io.File(System.getProperty("java.io.tmpdir"),
                    "wpf-derived-identity");
            dir.mkdirs();
            java.io.File[] old = dir.listFiles();
            if (old != null) for (java.io.File f : old) f.delete();

            try {
                new java.io.File(dir, "定向派生 · B214 · d710dbcf.txt").createNewFile();
                new java.io.File(dir, "Targeted · B214 · d710dbcf.txt").createNewFile();
                new java.io.File(dir, "定向派生 · B209.txt").createNewFile();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }

            // 模拟「写新文件时清理同组旧产物」
            java.util.List<java.io.File> olds =
                    DerivedDicts.sameGroup(dir, "定向派生 · B214 · d710dbcf.txt");
            java.util.List<String> names = new java.util.ArrayList<>();
            for (java.io.File f : olds) names.add(f.getName());

            ok("认得出英文名旧产物（核心修复）",
                    names.contains("Targeted · B214 · d710dbcf.txt"), names.toString());
            ok("不误删别的目标（B209）",
                    !names.contains("定向派生 · B209.txt"), names.toString());
        }

        System.out.println();
        System.out.println("=== 文件身份测试: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }
}
