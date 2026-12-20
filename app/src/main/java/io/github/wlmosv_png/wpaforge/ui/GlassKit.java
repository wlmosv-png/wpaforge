package io.github.wlmosv_png.wpaforge.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RadialGradient;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.content.res.ColorStateList;
import android.os.Build;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.animation.ValueAnimator;

/**
 * 「冰晶玻璃」质感层 —— 磨砂玻璃卡片、环境光底、弹簧动效。
 *
 * <h3>为什么单独一个类</h3>
 * 之前所有卡片是纯色近黑矩形（{@code AmberTheme.CARD} + 一条淡白描边）。
 * 近黑底上纯色卡片没有「厚度」——它只是一块暗色，不反光、不透光、
 * 按下去也没有形变。这一版把三件事收进一处：
 * <ul>
 *   <li><b>磨砂玻璃</b>：卡片底改为半透明渐变，让页面环境光晕透出来。
 *       <b>不在内容视图上做 RenderEffect 自模糊</b>——模糊半径稍大就会
 *       连卡片里的文字一起糊掉，观感「脏」且看不清。专业做法是：
 *       玻璃感来自半透明表面 + 背后的光晕折射，文字保持锐利。
 *       {@link #applyBlur} 保留给纯背景层（如独立画在内容后面的光晕层），
 *       不得挂在带文字的卡片上。</li>
 *   <li><b>环境光</b>：页面底不再是纯色，而是近黑渐变 + 两团柔和的
 *       琥珀/紫光晕。玻璃要「透」必须有东西可透 —— 没有光晕的磨砂
 *       在纯黑底上等于没做。</li>
 *   <li><b>韧性</b>：卡片入场用弹簧（过冲回弹），按压有轻微形变再弹回，
 *       对应 Material 3 Expressive 的「有弹性的物体」质感。</li>
 * </ul>
 *
 * <p>纯外观工具，无业务状态。所有颜色仍来自 {@link AmberTheme}，
 * 不允许出现新的字面量色值。
 */
public final class GlassKit {

    private GlassKit() {}

    // ---------------------------------------------------------------- 玻璃色板
    // 玻璃面板：深色基底 + 高透明度，让背景光晕透出来

    /** 玻璃面板底色（半透明，透出底层光晕）。偏深，避免洗白。 */
    public static final int GLASS = 0xBC1D1D26;
    /** 玻璃面板顶光：上沿一点**暖色**细微高光（琥珀调，不是白亮带），模拟顶部暖光源折射。 */
    public static final int GLASS_TOP = 0xC8211B28;
    /** 玻璃面板底光：下沿更深，让卡片有「沉下去」的厚度，避免平铺感。 */
    public static final int GLASS_BOTTOM = 0x8B14141B;
    /** 玻璃描边：极淡的暖白，只勾出边缘，不发白、不抢戏。 */
    public static final int GLASS_EDGE = 0x22FFFFE8;
    /** 玻璃高光边：上沿 1dp 的极亮线，玻璃「厚度感」的来源（极淡，不泛白）。 */
    public static final int GLASS_HIGHLIGHT = 0x33FFFFE8;
    /** 次级玻璃（胶囊、工具条）：更透，层级更低。 */
    public static final int GLASS_2 = 0x99262630;
    /** 凹陷玻璃（输入框、日志底）：比面板更暗更实。 */
    public static final int GLASS_SUNKEN = 0xCC131318;

    // ---------------------------------------------------------------- 环境光

    /** 环境光晕：琥珀主光。 */
    public static final int GLOW_AMBER = 0xFFFFB800;
    /** 环境光晕：紫蓝辅光（与琥珀互补，玻璃里才有色彩层次）。 */
    public static final int GLOW_VIOLET = 0xFF7C5CFF;
    /** 环境光底色。 */
    public static final int AMBIENT_BASE = AmberTheme.BG;

    // ---------------------------------------------------------------- 尺寸

    /** 模糊半径（dp）：仅用于纯背景层（光晕层），不得用于带文字的内容视图。 */
    public static final float BLUR_RADIUS_DP = 22f;
    /** 玻璃面板默认圆角（dp）。 */
    public static final float GLASS_RADIUS_DP = 18f;
    /** 卡片投影高度（dp）：把卡片从背景「抬」起来，制造分层与空间感。 */
    public static final float GLASS_ELEVATION_DP = 3f;

    // ================================================================ 毛玻璃底

    /**
     * 玻璃面板底：上沿亮的纵向渐变 + 圆角。
     *
     * <p>渐变是「玻璃感」的一半：纯半透明色在暗底上只是雾，
     * 上亮下暗才像一块被顶部光源照亮的玻璃。
     */
    public static GradientDrawable glassFill(float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(ColorStateList.valueOf(GLASS));
        g.setCornerRadius(radiusPx);
        // 顶部一线暖色高光 → 中部玻璃 → 底部沉暗：高光只集中在最上沿，
        // 不铺成发白的亮带；下暗让卡片有「沉下去」的厚度，层次靠深渐变+投影。
        g.setColors(new int[]{GLASS_TOP, GLASS, GLASS, GLASS_BOTTOM},
                new float[]{0f, 0.2f, 0.6f, 1f});
        g.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        g.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
        return g;
    }

    /** 玻璃面板底 + 描边（卡片、列表行）。 */
    public static GradientDrawable glassStroked(float radiusPx, float strokePx) {
        GradientDrawable g = glassFill(radiusPx);
        if (strokePx > 0) {
            g.setStroke(Math.max(1, Math.round(strokePx)), GLASS_EDGE);
        }
        return g;
    }

    /**
     * 把模糊挂到视图上（API 31+ 才有 RenderEffect）。
     *
     * <p><b>仅用于纯背景层</b>（如内容后面独立绘制的光晕层）。
     * 不得挂在带文字的卡片/按钮上：模糊半径稍大就会把文字一起糊掉。
     * 磨砂玻璃的质感由半透明渐变 + 环境光晕承担，不需要内容自模糊。
     *
     * <p>26–30：静默跳过。底仍是半透明渐变，观感是「磨砂」而非「模糊」，
     * 不算降级到不可用 —— 只是没有实时背景模糊。
     */
    public static void applyBlur(View v, float radiusPx) {
        if (v == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                v.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                        Math.max(1f, radiusPx), 1f,
                        android.graphics.Shader.TileMode.CLAMP));
            } catch (Throwable t) {
                // 某些 ROM 的 RenderEffect 实现有坑：模糊失败不影响功能，静默降级
            }
        }
    }

    /** 玻璃卡片一步到位：渐变底 + 描边 + 投影抬升（dp 换算）。不在内容视图上自模糊。 */
    public static void glassify(View v, float radiusDp, float strokeDp) {
        if (v == null) return;
        float d = v.getResources().getDisplayMetrics().density;
        v.setBackground(glassStroked(radiusDp * d, Math.max(1f, strokeDp * d)));
        v.setElevation(GLASS_ELEVATION_DP * d);   // 投影：把卡片从背景抬起来，分层更现代
    }

    /** 玻璃卡片一步到位（按当前密度换算 dp）。不在内容视图上自模糊。 */
    public static void glassifyDp(View v, float radiusDp, float strokeDp) {
        if (v == null) return;
        float d = v.getResources().getDisplayMetrics().density;
        v.setBackground(glassStroked(radiusDp * d, Math.max(1f, strokeDp * d)));
        v.setElevation(GLASS_ELEVATION_DP * d);
    }

    /** 可点玻璃底：水波纹压在玻璃渐变之上，按下有反馈。 */
    public static Drawable glassRipple(float radiusPx, int rippleColor) {
        RippleDrawable rd = new RippleDrawable(
                ColorStateList.valueOf(rippleColor),
                glassFill(radiusPx), null);
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{-android.R.attr.state_enabled}, glassFill(radiusPx));
        sld.addState(new int[]{android.R.attr.state_enabled}, rd);
        return sld;
    }

    // ================================================================ 环境光底

    /**
     * 页面环境光底：近黑渐变 + 琥珀/紫两团光晕。
     *
     * <p>这是毛玻璃的「地基」：卡片模糊的就是这层光晕。
     * 用自定义 Drawable 画在根视图上，比放几个 ImageView 便宜，
     * 且永远在内容下面。
     */
    public static Drawable ambient(Context c) {
        return new AmbientDrawable(c);
    }

    /** 环境光底实现：两个径向渐变光晕 + 整体暗角 + 极淡噪点颗粒。 */
    private static final class AmbientDrawable extends Drawable {

        private final float d;
        // 光晕中心坐标（归一化）与半径（像素）
        private final float cx1 = 0.16f, cy1 = 0.06f;
        private final float cx2 = 0.86f, cy2 = 0.94f;

        // 噪点颗粒：静态缓存一张小灰度噪声，平铺在光晕之上，给玻璃加一层真实材质纹理
        // （极淡，alpha≈5%，只增加质感，不抢内容、不显脏）
        private static android.graphics.Bitmap noiseTile;

        AmbientDrawable(Context c) {
            this.d = c.getResources().getDisplayMetrics().density;
        }

        private static android.graphics.Bitmap noise() {
            if (noiseTile != null) return noiseTile;
            int size = 128;
            noiseTile = android.graphics.Bitmap.createBitmap(size, size,
                    android.graphics.Bitmap.Config.ARGB_8888);
            int[] px = new int[size * size];
            java.util.Random rnd = new java.util.Random(20261216L);
            for (int i = 0; i < px.length; i++) {
                int v = rnd.nextInt(256);
                px[i] = (14 << 24) | (v << 16) | (v << 8) | v;   // 低 alpha 灰度噪声
            }
            noiseTile.setPixels(px, 0, size, 0, 0, size, size);
            return noiseTile;
        }

        @Override
        public void draw(Canvas canvas) {
            int w = getBounds().width(), h = getBounds().height();
            if (w <= 0 || h <= 0) return;

            // 底色：上略亮的近黑纵向渐变（比纯色多一点空间感）
            android.graphics.LinearGradient base = new android.graphics.LinearGradient(
                    0, 0, 0, h,
                    new int[]{0xFF101015, AMBIENT_BASE, 0xFF08080B},
                    new float[]{0f, 0.55f, 1f},
                    android.graphics.LinearGradient.TileMode.CLAMP);
            canvas.drawRect(0, 0, w, h, new android.graphics.Paint() {{
                setStyle(android.graphics.Paint.Style.FILL);
                setShader(base);
            }});

            // 琥珀光晕（左上）：大半径、低不透明度，柔光（收敛，避免背景过亮）
            paintGlow(canvas, w, h,
                    cx1 * w, cy1 * h, Math.max(w, h) * 0.66f,
                    GLOW_AMBER, 0x14);
            // 紫蓝光晕（右下）：更收敛，给玻璃添色彩层次
            paintGlow(canvas, w, h,
                    cx2 * w, cy2 * h, Math.max(w, h) * 0.54f,
                    GLOW_VIOLET, 0x0D);

            // 极淡噪点：给整页玻璃一层真实材质纹理（高级感细节）
            android.graphics.Paint np = new android.graphics.Paint();
            np.setShader(new android.graphics.BitmapShader(noise(),
                    android.graphics.BitmapShader.TileMode.REPEAT,
                    android.graphics.BitmapShader.TileMode.REPEAT));
            canvas.drawRect(0, 0, w, h, np);
        }

        private void paintGlow(Canvas canvas, int w, int h,
                               float cx, float cy, float radius,
                               int color, int alpha) {
            radius = Math.max(radius, 1f);
            RadialGradient g = new RadialGradient(
                    cx, cy, radius,
                    new int[]{withAlpha(color, alpha), withAlpha(color, 0)},
                    new float[]{0f, 1f},
                    android.graphics.RadialGradient.TileMode.CLAMP);
            android.graphics.Paint p = new android.graphics.Paint();
            p.setStyle(android.graphics.Paint.Style.FILL);
            p.setShader(g);
            canvas.drawRect(0, 0, w, h, p);
        }

        private static int withAlpha(int color, int alpha) {
            return (alpha << 24) | (color & 0x00FFFFFF);
        }

        @Override
        public void setAlpha(int alpha) { }

        @Override
        public void setColorFilter(android.graphics.ColorFilter filter) { }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.OPAQUE;
        }
    }

    // ================================================================ 弹簧动效

    /** 弹簧入场：透明度 + 缩放 + 轻微上浮，过冲回弹。 */
    public static void springIn(View v) {
        springIn(v, 0L);
    }

    /**
     * 弹簧入场（可延迟）。
     *
     * <p>「韧性」的来源：不是淡入，而是从略小、略下方弹回原位，
     * 带一点过冲。卡片像有弹性的实体落进布局，而不是「出现」。
     */
    public static void springIn(View v, long delayMs) {
        if (v == null) return;
        v.setAlpha(0f);
        v.setScaleX(0.94f);
        v.setScaleY(0.94f);
        v.setTranslationY(14f * v.getResources().getDisplayMetrics().density);

        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(480L);
        a.setStartDelay(delayMs);
        a.setInterpolator(new OvershootInterpolator(1.15f));
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator anim) {
                float t = (float) anim.getAnimatedValue();
                v.setAlpha(t);
                float s = 0.94f + 0.06f * t;
                v.setScaleX(s);
                v.setScaleY(s);
                v.setTranslationY((1f - t) * 14f * v.getResources().getDisplayMetrics().density);
            }
        });
        v.animate().cancel();
        a.start();
    }

    /**
     * 按压弹性：按下缩小、松开弹簧回弹。
     *
     * <p>给可点元素（按钮、卡片）挂上，「按下去有形变、松手弹回来」，
     * 是「韧性」在交互上的直接体现。用 animate() 的缩放 + 过冲插值，
     * 比 setScaleX 硬写流畅，且自动处理连击。
     */
    public static void pressLift(View v) {
        if (v == null) return;
        v.setOnTouchListener(new View.OnTouchListener() {
            private boolean down = false;

            @Override
            public boolean onTouch(View view, android.view.MotionEvent e) {
                if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                    down = true;
                    view.animate().scaleX(0.965f).scaleY(0.965f)
                            .setDuration(120L).setInterpolator(
                                    android.view.animation.AccelerateDecelerateInterpolator.class
                                            .cast(new android.view.animation.AccelerateDecelerateInterpolator()))
                            .start();
                    return false; // 不消费，点击流程照走
                }
                if (e.getAction() == android.view.MotionEvent.ACTION_UP
                        || e.getAction() == android.view.MotionEvent.ACTION_CANCEL) {
                    if (down) {
                        down = false;
                        view.animate().scaleX(1f).scaleY(1f)
                                .setDuration(420L)
                                .setInterpolator(new OvershootInterpolator(1.6f))
                                .start();
                    }
                }
                return false;
            }
        });
    }

    /**
     * 长按放大：按住约 350ms 后弹簧放大并微微提亮抬升，松手回弹。
     *
     * <p>给页签这类可点元素挂上。长按的「放大 + 提亮」是高级质感的交互细节：
     * 不是廉价的弹跳，而是像被手指「拎起来」一下再轻轻落回。
     * 返回 false，不消费事件，点击流程照走。
     */
    public static void longPressZoom(View v) {
        if (v == null) return;
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        final float d = v.getResources().getDisplayMetrics().density;
        final boolean[] heldFlag = new boolean[1];   // 长按是否已触发放大
        final Runnable zoom = new Runnable() {
            @Override
            public void run() {
                if (heldFlag[0]) return;
                heldFlag[0] = true;
                v.animate().scaleX(1.16f).scaleY(1.16f)
                        .setDuration(360L)
                        .setInterpolator(new OvershootInterpolator(1.5f))
                        .start();
                v.setElevation(GLASS_ELEVATION_DP * 2.2f * d);   // 提亮抬升，长按时「亮起来」
            }
        };
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, android.view.MotionEvent e) {
                int action = e.getAction();
                if (action == android.view.MotionEvent.ACTION_DOWN) {
                    h.postDelayed(zoom, 350L);
                } else if (action == android.view.MotionEvent.ACTION_UP
                        || action == android.view.MotionEvent.ACTION_CANCEL) {
                    h.removeCallbacks(zoom);
                    if (heldFlag[0]) {
                        heldFlag[0] = false;
                        view.animate().scaleX(1f).scaleY(1f)
                                .setDuration(430L)
                                .setInterpolator(new OvershootInterpolator(1.7f))
                                .start();
                        view.setElevation(GLASS_ELEVATION_DP * d);
                    }
                }
                return false;   // 不消费，点击照常
            }
        });
    }
}
