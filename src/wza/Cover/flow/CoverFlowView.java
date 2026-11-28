package wza.Cover.flow;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.LightingColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * 3D Cover Flow 视图。
 *
 * 渲染对齐 CSS 参考实现，x / z / rotateY / opacity 四个公式一一对应：
 * <ul>
 *     <li>连续浮点 position + target，拖动跟手、松手后缓动吸附；</li>
 *     <li>x = offset * GAP，GAP = cardSize * 间距比例（0.48 / 0.56 / 0.54 / 反算值，按形态取）；</li>
 *     <li>间距再乘上设置里「封面间距」的倍率（{@link #setGapScale(float)}，0.55 ~ 1.6 倍），
 *         因此用户可以自行决定卡片是紧凑咬合还是彼此拉开；</li>
 *     <li>各形态算出的卡片边长还会乘上设置里「封面大小」的倍率
 *         （{@link #setCardSizeScale(float)}，0.6 ~ 1.6 倍），间距与倒影随之等比变化；</li>
 *     <li>除当前居中的卡片外，其余封面的「大小与形状」与紧邻的两张（|offset| = 1）完全一致：
 *         投影缩放恒取 perspectiveScale(1)、rotateY 恒取 cardRotation(±1)，|offset| &gt; 1 时
 *         不再变小、也不再继续侧倾；居中卡片为 1.0 / 0°，拖动时连续过渡；</li>
 *     <li>z = -|offset| * 160px 仍按格数递增（决定绘制顺序），rotateY 绕卡片自身中心旋转；</li>
 *     <li>opacity = max(0, 1 - |offset| * 0.22)（默认「卡片透明度」22% 时）；
 *         透明度设为 0% 时卡片不透明（重叠处只显示最上层卡片），
 *         并按原本的距离渐隐压暗，保留远近层次、不会整体变亮；设为 100% 时两侧卡片最透明；横屏分栏 5 张模式整体换成参考 HTML 的
 *         另一组参数（见下），其余形态沿用上面这几组 CSS 值；
 *         5 张模式的 opacity = max(0, 1.1 - |offset| * 0.12) 同样随「卡片透明度」缩放；</li>
 *     <li>透视 1200px（卡片 280px），消失点在舞台 45% 高度处：间距与卡片中心高度
 *         都随 z 一起收缩，两侧卡片沿收敛轨迹向消失点后退、上浮，形成 3D 走廊；</li>
 *     <li>可视范围按舞台形态取：横屏浮层 |offset| ≤ 4（9 张）、横屏分栏 |offset| ≤ 3（7 张）、
 *         或 |offset| ≤ 2（5 张）、竖屏 |offset| ≤ 1（3 张），对应 CSS 的 visibility = abs &lt;= N；</li>
 *     <li>卡片数减少后，卡片边长与间距按形态取值（横屏分栏 7 张：间距按链条末端反算并夹在
 *         0.30~0.56；5 张：间距固定 0.58），竖屏按“投影后链条末端落在舞台边缘”反算间距，
 *         铺满各自的舞台；</li>
 *     <li>横屏分栏 5 张模式整体照搬参考 HTML 的参数：透视 2000px、z = -|offset| * 50、
 *         rotateY = -82° * tanh(0.75·offset)、opacity = max(0, 1.1 - 0.12·|offset|)、
 *         间距 0.58、消失点 40%、倒影 65%，只把一次展示的卡片数从 7 张改成 5 张；卡片边长
 *         按「链条末端落在舞台边缘」与「卡片 + 倒影排进舞台高度」取小（fillSplitFiveCardSize）；</li>
 *     <li>卡片下方的倒影长度与绘制高度等比：竖屏与横屏分栏 5 张为 0.65、横屏浮层为 0.35
 *         （都按「卡片 + 倒影」排进可视区间反算卡片边长），横屏分栏 7 张按剩余空间压缩。</li>
 *     <li>横屏浮层模式下歌词条与控制栏都是半透明覆盖层，不计入卡片的可用高度；卡片与预留的
 *         倒影作为一整块排在「歌词条下沿 ~ 屏幕底部」之间，间距放宽到 0.60 铺满整屏宽度。</li>
 *     <li>竖屏的歌词面板与底部控制面板同样按覆盖层处理：卡片与倒影作为一整块排在两者之间，
 *         卡片边长按“卡片 + 完整 65% 倒影”排进可视区间反算，倒影长度与参考 HTML 一致，
 *         不会被控制栏吃掉；卡片因此变小时竖屏间距自动放宽，两侧仍然铺满。</li>
 *     <li>竖屏浮层舞台（把横屏浮层模式竖过来）同样只把歌词条当作硬边界：底部控制栏是渐隐浮层，
 *         不计入可用高度，卡片边长按「卡片 + 完整 65% 倒影」排进「歌词条下沿 ~ 屏幕底部」反算，
 *         因此卡片比标准竖屏更大（宽度的 0.80），倒影整段沉进控制栏的渐隐里。</li>
 *     <li>竖屏第二种模式（{@link #setVerticalStage(boolean)}）把整个封面流旋转 90° 竖过来：
 *         卡片沿纵向排布、绕 X 轴侧倾（camera.rotateX），消失点由「一行」变成「一列」，
 *         用户上下滑动切换歌曲 —— 交互与横屏非分栏模式完全一致，只是横轴换成了纵轴。</li>
 * </ul>
 */
public class CoverFlowView extends View {

    public interface OnItemSelectedListener {
        void onItemSelected(int index);
    }

    public interface OnItemClickListener {
        void onItemClick(int index);
    }

    /** 长按封面：集成模式下用来弹出设置界面（屏幕上没有设置按钮）。 */
    public interface OnItemLongClickListener {
        boolean onItemLongClick(int index);
    }

    /**
     * 参与绘制/命中的左右张数（卡片总数 = 张数 × 2 + 1）：
     * <ul>
     *     <li>横屏浮层舞台（封面流占满全屏）：左右各 4 张，共 9 张 —— 舞台最宽，多留几张；</li>
     *     <li>横屏分栏舞台（左侧 3/4）：默认左右各 3 张，共 7 张；「一次展示 5 张」时左右各 2 张；</li>
     *     <li>竖屏：左右各 1 张，共 3 张。</li>
     * </ul>
     */
    private static final int NEIGHBOURS_OVERLAY = 4;
    private static final int NEIGHBOURS_SPLIT = 3;
    /** 横屏分栏舞台「一次展示 5 张封面」时的左右张数 */
    private static final int NEIGHBOURS_SPLIT_FIVE = 2;
    private static final int NEIGHBOURS_PORTRAIT = 1;
    /** 横屏分栏舞台一次展示的封面数（可见卡片总数）：默认 7 张，或 5 张（卡片更大） */
    private static final int SPLIT_COVERS_SEVEN = 7;
    private static final int SPLIT_COVERS_FIVE = 5;
    /**
     * 可视边界外再宽出的淡入/淡出区间（单位：格）。卡片数变少后，边界处的卡片透明度还很高
     * （横屏分栏第 4 张 0.34、竖屏第 2 张 0.78），若在边界上硬切会明显“跳”出来，因此在
     * 进入/离开可视范围时于这 0.75 格内渐变到 0；稳态下最外侧卡片仍是纯 CSS 透明度。
     */
    private static final float EDGE_FADE_SPAN = 0.75f;
    private static final float SETTLE_FACTOR = 0.13f;
    private static final float FLING_DIVIDER = 2500f;
    private static final int MAX_FLING_STEPS = 3;
    private static final float MIN_FLING_VELOCITY = 600f;

    /* ---- 几何比例（基准为卡片边长 cardSize，与 CSS 公式一一对应） ---- */
    /** CSS perspective: 1200px（卡片 280px）—— 视距越短，纵深越夸张 */
    private static final float PERSPECTIVE_RATIO = 1200f / 280f;
    /** 仅保留 iOS6 模式的动态层级；旋转沿用普通 Cover Flow 的曲率。 */
    /**
     * CSS: z = -|offset| * 160（卡片 280px）。纵深仍按格数递增，但两侧卡片统一取第 1 格的
     * 透视缩放（与紧邻的两张同尺寸同形状），因此 z 只体现在绘制顺序与透明度上。
     */
    private static final float DEPTH_RATIO = 160f / 280f;
    /** CSS --gap = --cw * 0.48 */
    private static final float GAP_RATIO = 0.48f;
    /**
     * 横屏分栏舞台（7 张卡片）的间距比例上限（CSS 近似值 0.56）。两侧卡片统一尺寸后链条更长，
     * 实际值由 {@link #splitGapRatio(int)} 按“链条末端落在舞台边缘”反算，再以此为上限。
     */
    private static final float GAP_RATIO_SPLIT = 0.56f;
    /**
     * 横屏分栏 5 张模式的间距比例：直接取自参考 HTML 的 --gap = --cw * 0.58，
     * 不再按“铺满舞台”反算（5 张卡片要铺满 3/4 舞台，反算会散到 1.0 以上，卡片彼此完全分离）。
     * 舞台铺满改由卡片边长负责：见 {@link #fillSplitFiveCardSize}。
     */
    private static final float GAP_RATIO_SPLIT_FIVE = 0.58f;
    /** 竖屏（3 张卡片）的间距比例下限：卡片为倒影腾高度而变小时由 gapRatio() 自动放宽 */
    private static final float GAP_RATIO_PORTRAIT = 0.54f;
    /** 间距比例上限：卡片数很少时不会散到互不相邻 */
    private static final float GAP_RATIO_MAX = 1.2f;
    /**
     * 间距比例下限：设置里把「封面间距」调到最小时，所有形态的间距都会乘上该倍率，
     * 夹在此处防止卡片完全重叠成一个。
     */
    private static final float GAP_RATIO_MIN = 0.22f;
    /**
     * 横屏浮层舞台（9 张卡片）卡片边长的宽度上限。CSS 的 3D 投影会让水平位移随纵深一起
     * 向消失点收缩（screenX = x · scale），|offset| ≤ 4 的卡片链投影后只延伸到 ±1.28 个
     * 卡边；卡片取得太小时整条链会挤在舞台中间、两侧大片留空（“拧成一坨”）。
     * 实际尺寸按「卡片 + 倒影排进歌词条下沿 ~ 屏幕底部」反算（通常小于这个上限），
     * 此处只作宽度方向的兜底 —— 参考 HTML 的 0.22 只适合它自己的视口。
     */
    private static final float LAND_CARD_WIDTH_RATIO = 0.39f;
    /**
     * 横屏分栏舞台（7 张卡片）的卡片边长上限：舞台宽度的 0.28 —— 比 5 张模式小得多，
     * 因为两侧卡片统一尺寸后链条更长，卡片小一些才能 7 张全部排在舞台内且互不遮挡。
     */
    private static final float LAND_CARD_WIDTH_RATIO_SPLIT = 0.28f;
    /** 横屏分栏舞台（左 3 右 1）的卡片高度上限：可用高度的 66%，下方留给倒影 */
    private static final float LAND_CARD_HEIGHT_LIMIT_SPLIT = 0.66f;
    /**
     * 横屏分栏舞台「一次展示 5 张封面」时的卡片边长上限：占舞台宽度 0.52。
     * 实际尺寸由 {@link #fillSplitFiveCardSize} 按「投影后的链条末端落在舞台边缘」与
     * 「卡片 + 完整倒影排进舞台高度」两者取小，上限仅作兜底。
     */
    private static final float LAND_CARD_WIDTH_RATIO_SPLIT_FIVE = 0.52f;
    /** 横屏分栏舞台「一次展示 5 张封面」时的卡片高度上限（兜底）：可用高度的 84% */
    private static final float LAND_CARD_HEIGHT_LIMIT_SPLIT_FIVE = 0.84f;
    /**
     * 横屏分栏 5 张模式的倒影长度（占卡片边长）：取自参考 HTML 横屏分支的
     * -webkit-box-reflect 掩码（below 3px, transparent 65%），与卡片边长等比烘焙。
     */
    private static final float REFLECTION_RATIO_SPLIT_FIVE = 0.65f;
    /** 横屏分栏 5 张模式倒影的起始透明度：HTML 横屏掩码 rgba(255,255,255,0.5) */
    private static final float REFLECTION_ALPHA_SPLIT_FIVE = 0.5f;
    /** 横屏分栏 5 张模式下「卡片 + 倒影」整块垂直居中时上下留出的空隙（dp） */
    private static final float SPLIT_FIVE_BLOCK_MARGIN = 8f;
    /**
     * 横屏分栏 5 张模式全部照搬参考 HTML 的参数（该实现为 7 封面，此处只取 5 张）：
     * 透视 2000px（卡片 300px）、纵深 z = -|offset| * 50、旋转 -82° * tanh(offset * 0.75)、
     * 透明度 max(0, 1.1 - |offset| * 0.12)、消失点 50% 40%。
     */
    private static final float PERSPECTIVE_RATIO_SPLIT_FIVE = 2000f / 300f;
    private static final float DEPTH_RATIO_SPLIT_FIVE = 50f / 300f;
    /** CSS: rotateY = -82° * tanh(offset * 0.75)（5 张模式） */
    private static final float ROTATE_MAX_SPLIT_FIVE = 82f;
    private static final float ROTATE_CURVE_SPLIT_FIVE = 0.75f;
    /** CSS: opacity = max(0, 1.1 - |offset| * 0.12)（5 张模式，远端卡片仍然清晰） */
    private static final float OPACITY_BASE_SPLIT_FIVE = 1.1f;
    private static final float OPACITY_FALLOFF_SPLIT_FIVE = 0.12f;
    /** CSS: perspective-origin: 50% 40%（5 张模式） */
    private static final float ORIGIN_Y_RATIO_SPLIT_FIVE = 0.40f;
    /**
     * 横屏浮层舞台（封面流占满全屏）：歌词条下沿是唯一硬边界，底部控制栏只是渐隐浮层，
     * 不计入可用高度。卡片边长按「卡片 + 完整 0.35 倒影」排进「歌词条下沿 ~ 屏幕底部」
     * 这一段反算，再受舞台宽度比例限制。
     */
    private static final float OVERLAY_BLOCK_MARGIN = 12f;
    /** 浮层模式卡片边长的兜底下限（占舞台高度的比例）：屏幕很矮时先保卡片，倒影随之缩短 */
    private static final float OVERLAY_MIN_CARD_HEIGHT = 0.42f;
    /**
     * 浮层舞台的间距比例：CSS 的 0.48 是按更小的卡片、更多的张数推出来的；放大到全屏后
     * 需要放宽 25%（= 0.60），|offset| ≤ 4 的卡片链才几乎铺满整个屏幕宽度。
     */
    private static final float GAP_RATIO_OVERLAY = GAP_RATIO * 1.25f;
    /**
     * 浮层舞台的倒影长度（占卡片边长）：之前沿用整卡镜像 REFLECTION_RATIO_LAND，被卡片
     * 下方的剩余空间压到 0.15（只剩一小条），全屏舞台改为预留 0.35 并与卡片整块居中。
     */
    private static final float REFLECTION_RATIO_OVERLAY = 0.35f;
    /** 浮层舞台倒影的起始透明度：对应 CSS 横屏掩码 rgba(255,255,255,0.45) */
    private static final float REFLECTION_ALPHA_OVERLAY = 0.45f;
    /** CSS perspective-origin: 50% 45% —— 消失点的纵向位置 */
    private static final float ORIGIN_Y_RATIO = 0.45f;
    /** CSS .card { top: 50% }；横屏取 0.46 给下方倒影留空间，竖屏沿用 0.44 与底部控制面板错开 */
    private static final float CENTER_Y_RATIO_LAND = 0.46f;
    private static final float CENTER_Y_RATIO_PORTRAIT = 0.44f;
    /** 竖屏卡片边长占视图宽度的比例：只排 3 张卡片，取 0.70 时两侧卡片正好顶到屏幕边缘 */
    private static final float PORTRAIT_CARD_WIDTH_RATIO = 0.70f;
    /**
     * 竖屏浮层舞台（封面流占满全屏、歌词在上、透明控制栏在下）卡片边长的宽度上限：
     * 比标准竖屏更大 —— 底部控制栏是渐隐浮层、不计入可用高度，卡片可以更大地铺满屏幕。
     */
    private static final float PORTRAIT_OVERLAY_CARD_WIDTH_RATIO = 0.80f;
    /** 竖向封面流：把整个封面流旋转 90° 竖过来（卡片沿纵向排布、绕 X 轴侧倾，上下滑动切换）。 */
    private static final float VERTICAL_CARD_WIDTH_RATIO = 0.78f;
    /** 竖向舞台卡片边长的兜底下限（视图宽度比例）：空间不够时先保卡片，倒影随之缩短。 */
    private static final float VERTICAL_MIN_CARD_WIDTH_RATIO = 0.34f;
    /** 竖向舞台「卡片 + 倒影」整块上下留出的空隙（dp）。 */
    private static final float VERTICAL_BLOCK_MARGIN = 12f;
    /** 竖向舞台的消失点横向位置，对应横屏的 perspective-origin。 */
    private static final float VERTICAL_ORIGIN_X_RATIO = 0.45f;
    /**
     * 竖向舞台切换歌曲时叠加的绕 X 轴动态倾斜上限（度）：切换过程中居中卡与即将接替它的
     * 那张卡片反向倾斜，像轮盘/翻页一样互相咬合，停在整数位置后自然回到 0。
     */
    private static final float VERTICAL_WHEEL_TILT = 30f;
    /**
     * 朝向切换过渡（竖屏浮层舞台 ←→ 横屏浮层舞台）的参数：切换时每张封面都从
     * 「上一朝向」的 {@link #ROLL_ANGLE} 度姿态旋转归位，并伴随轻微缩小与淡出，
     * 形成整面封面墙转动着落定的观感。
     */
    private static final long ROLL_DURATION_MS = 560L;
    /** 过渡时每张封面额外的旋转角度（度）：0 表示关闭该过渡（立即换版）。 */
    private static final float ROLL_ANGLE = 90f;
    /** 过渡的错峰系数：距离中心越远的卡片越晚开始旋转（0 ~ 1，0 = 同时开始）。 */
    private static final float ROLL_STAGGER = 0.45f;
    /** 过渡起手时卡片的最小不透明度与最小缩放，归位过程中都回到 1.0。 */
    private static final float ROLL_MIN_ALPHA = 0.35f;
    private static final float ROLL_MIN_SCALE = 0.86f;
    /**
     * 「每张封面旋转 90°」由两部分合成：整面封面墙转一半、每张卡片再各自转一半，
     * 这样换版时画面既像整面墙在转，又不会出现 180° 的过度翻转。
     */
    private static final float ROLL_CARD_SHARE = 0.5f;
    /**
     * 整面封面墙起手时的缩放上下限：取「上一朝向的卡片边长 / 当前卡片边长」，
     * 让新布局的封面一开始就是上一朝向的大小，随后缩放归位 —— 换版因此不会被看成硬切。
     */
    private static final float ROLL_SCALE_MIN = 0.7f;
    private static final float ROLL_SCALE_MAX = 1.45f;
    /** 「待启动」过渡等待几何就绪的最长时间（毫秒）：超时后放弃重试，避免无谓的逐帧刷新 */
    private static final long ROLL_RETRY_TIMEOUT_MS = 1200L;
    /**
     * 集成模式：点击封面后封面绕自身竖直中轴转开这个角度，背面的控制面板从相反方向转正。
     */
    private static final float FLIP_ANGLE = 180f;
    /**
     * 集成模式：封面翻转与背面面板转正的时长（毫秒）。由 Activity 直接引用，
     * 两个面共用同一个时长与同一条缓动曲线，才不会各走各的。
     */
    public static final long FLIP_DURATION_MS = 460L;
    /** 翻面交接窗口（进度比例）：正面在转平前淡出、背面在转平后淡入，两面在 90° 处贴边交接 */
    public static final float FLIP_FADE = 0.075f;
    /** 翻面中段的轻微后退量：卡片像被提起来再放平，掩盖逐帧旋转的颗粒感 */
    public static final float FLIP_DEPTH_ZOOM = 0.06f;
    /** 翻面时侧面阴影的最大不透明度（0 ~ 255）：越接近侧对观众越暗，模拟受光变化 */
    private static final int FLIP_SHADE_MAX = 140;
    /** 加载动画每帧的旋转角度（度）：6° ≈ 每秒 60 帧转一圈多一点。 */
    private static final float LOADING_STEP_DEGREES = 6f;
    /** 加载动画转到背面时铺的深色底板颜色（模拟卡片背面）。 */
    private static final int LOADING_BACK_COLOR = 0xFF1B1B22;
    /** CSS: rotateY = -85° * tanh(offset * 0.85) —— 陡峭的 V 形，两侧快速侧对观众 */
    private static final float ROTATE_MAX = 85f;
    private static final float ROTATE_CURVE = 0.85f;
    /** CSS: opacity = max(0, 1 - |offset| * 0.22) */
    private static final float OPACITY_BASE = 1f;
    private static final float OPACITY_FALLOFF = 0.22f;
    /* ---- 倒影：对应 CSS below 3px linear-gradient(rgba(255,255,255,0.45), transparent 65%) ---- */
    /** 竖屏倒影可见高度占卡片边长的比例（CSS 掩码 transparent 65%） */
    private static final float REFLECTION_RATIO_PORTRAIT = 0.65f;
    /** 横屏倒影按整卡镜像烘焙，实际绘制高度由可用空间决定 */
    private static final float REFLECTION_RATIO_LAND = 1f;
    private static final float REFLECTION_ALPHA_PORTRAIT = 0.45f;
    private static final float REFLECTION_ALPHA_LAND = 0.45f;
    /**
     * 竖屏「卡片 + 倒影」整块在可视区间内居中时上下留出的空隙（dp）：用于把完整的倒影长度
     * 排进可视区间，取值需大于倒影间隙与安全边距之和。
     */
    private static final float PORTRAIT_BLOCK_MARGIN = 16f;
    /** 竖屏卡片边长的兜底下限（视图宽度的比例）——空间紧张时优先保住卡片，倒影按剩余空间缩短 */
    private static final float PORTRAIT_MIN_CARD_WIDTH_RATIO = 0.42f;
    /**
     * 倒影高度比例的量化步长：几何微调后比例只落在 0.05 的整数倍上，倒影缓存键保持稳定，
     * 不会因为几像素的变化而反复重新烘焙（最多几像素的拉伸，肉眼不可见）。
     */
    private static final float REFLECTION_RATIO_STEP = 0.05f;
    /** 封面信息的两行文字：字号、左右内边距、距卡片下沿的距离都按卡片边长等比换算 */
    private static final float INFO_TITLE_RATIO = 0.082f;
    private static final float INFO_SUB_RATIO = 0.056f;
    private static final float INFO_PAD_RATIO = 0.062f;
    private static final float INFO_BOTTOM_RATIO = 0.055f;
    private static final float INFO_LINE_GAP = 1.35f;
    /** 封面信息区渐隐遮罩的高度占卡片边长的比例 */
    private static final float INFO_SCRIM_RATIO = 0.30f;
    /** 极小卡片（紧凑档位）下的字号下限，保证文字仍然可辨认 */
    private static final float INFO_TITLE_MIN_PX = 11f;
    private static final float INFO_SUB_MIN_PX = 8f;
    private static final float INFO_SUB_ALPHA = 0.78f;
    /** 横屏卡片变小后全分辨率烘焙也足够轻量 */
    private static final int REFLECTION_DOWNSCALE_LAND = 1;

    /** Skia 3D 相机中 1 个单位 = 72px，默认视距只有 8 单位（576px） */
    private static final float CAMERA_UNIT = 72f;

    private final Camera camera = new Camera();
    private final Matrix cardMatrix = new Matrix();
    private final Paint coverPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    /** 卡片不透明底板：保证中心卡绘制时能完全遮住下方侧卡。 */
    private final Paint cardBoardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 卡片圆角边框与底部投影。 */
    private final Paint cardBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path cardClipPath = new Path();
    private final Paint reflectionPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    /** 低透明度时垫在倒影下面的背景色层，避免倒影重叠处透出下层卡片。 */
    private final Paint reflectionBackdropPaint = new Paint();
    /** 低透明度下的压暗滤镜缓存（索引 0 ~ 255）：按原本的距离渐隐还原卡片亮度。 */
    private final LightingColorFilter[] dimFilters = new LightingColorFilter[256];
    /** 卡片之外的舞台背景：由设置里的「封面流背景」写入，见 {@link #setStageColor(int)} */
    private final Paint stagePaint = new Paint();
    private int stageColor = 0xFF000000;
    /** 封面位图变化时的回调（真实封面解码完成、在线封面下载完），用于重算背景主题色 */
    private OnCoverUpdatedListener coverUpdatedListener;
    private final RectF reflectionRect = new RectF();
    /** 封面绘制矩形：恒为卡片边长，保证封面与倒影同宽（位图尺寸与卡片边长不一致时不再错位） */
    private final RectF coverRect = new RectF();
    /** 设置里的「封面信息」：是否把歌曲名 / 作者 / 专辑名画在每张封面底部 */
    private boolean coverInfoEnabled;
    /** 封面信息区上方的半透明渐隐遮罩，保证浅色封面上的白字也清晰 */
    private final Paint infoScrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 歌曲名 / 作者·专辑名两个画笔，字号按卡片边长换算（见 updateCoverInfoMetrics） */
    private final Paint infoTitlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint infoSubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF infoScrimRect = new RectF();
    private Shader infoScrimShader;
    /** 文本左右内边距、可用宽度与两条基线（卡片局部坐标，原点在卡片中心） */
    private float infoPadX;
    private float infoMaxWidth;
    private float infoTitleBaseline;
    private float infoSubBaseline;
    /** 省略后的两行文字缓存：键为曲目 id，卡片边长或开关变化时清空 */
    private final HashMap<Long, CoverInfo> coverInfoCache = new HashMap<Long, CoverInfo>();
    /** 一张封面底部要绘制的两行文字（已按可用宽度省略） */
    private static final class CoverInfo {
        final String title;
        final String subtitle;
        CoverInfo(String title, String subtitle) {
            this.title = title;
            this.subtitle = subtitle;
        }
    }
    private final List<Track> tracks = new ArrayList<Track>();
    private final FrameTask frameTask = new FrameTask();

    private CoverArtLoader artLoader;
    private OnItemSelectedListener selectedListener;
    private OnItemClickListener itemClickListener;

    private float position;
    private float target;
    private float dragStartTarget;
    private float downX;
    /** 竖向拖动时的按下 Y（竖向封面流使用） */
    private float downY;
    private float cardSize;
    private float cardHalf;
    private float cardCornerRadius;
    private float gap;
    private float centerX;
    private float centerY;
    private float originY;
    /** 竖向封面流的横向消失点（仅竖向模式使用） */
    private float originX;
    private float density;
    private float perspective;
    private float depthStep;
    private float touchSlop;
    private boolean reflectionEnabled;

    /** 参与绘制/命中的左右张数：竖屏 1（3 张）、横屏分栏 3（7 张）、横屏浮层 4（9 张） */
    private int neighbourCount = NEIGHBOURS_PORTRAIT;
    private float maxDistance = NEIGHBOURS_PORTRAIT;  // CSS: visibility = abs <= N（命中范围）
    /** 绘制范围：比 maxDistance 多出 EDGE_FADE_SPAN 格，供边界卡片淡入/淡出 */
    private float drawDistance = NEIGHBOURS_PORTRAIT + EDGE_FADE_SPAN;
    /** 倒影高度占卡片边长的比例（按可用空间反算，位图与绘制矩形严格等比） */
    private float reflectionHeightRatio = REFLECTION_RATIO_PORTRAIT;
    private boolean landscape;
    /** 横屏浮层舞台：封面流占满全屏，歌词与控制栏浮在其上下。 */
    private boolean overlayStage;
    /** 竖屏竖向封面流：卡片沿纵向排布（把横屏非分栏的封面流旋转 90° 竖过来）。 */
    private boolean verticalStage;
    /** 横屏分栏舞台一次展示的封面数：{@link #SPLIT_COVERS_SEVEN} 或 {@link #SPLIT_COVERS_FIVE} */
    private int splitCoverCount = SPLIT_COVERS_SEVEN;

    private boolean dragging;
    /** Cover Flow 卡片动画：iOS6 纵深递进模式。 */
    private boolean ios6Style;
    private boolean ios6Square;
    /** iOS6 模式按实际距离排序时复用的索引缓冲。 */
    private final int[] ios6DrawOrder = new int[32];
    /** 「播放时渲染」模式：绘制时不请求真实封面，拖动中只画占位封面（由 Activity 设置）。 */
    private boolean liveCoverLoading = true;
    private boolean settling;
    /** 停稳后「补齐可见封面」是否已经执行过：每次拖动/切歌复位，确保静止时只做一次 */
    private boolean settledCoversFilled;
    private boolean dragMoved;
    private int pressedIndex = -1;
    /** 解析导入曲目时，中心封面持续绕 Y 轴旋转的加载动画是否正在进行。 */
    private boolean loadingAnimating;
    /** 加载动画当前的旋转角度（0 ~ 360）。 */
    private float loadingAngle;
    private long loadingLastFrameUptime;
    private static final float LOADING_DEGREES_PER_SECOND = 540f;
    /** 全局动画速率倍率（1.0 = 原本速度）：由 MainActivity 从设置读取后注入。 */
    private float animationSpeedScale = 1f;
    /** 加载动画的帧驱动：字段持有，停止时才能把消息队列里的回调移除。 */
    private final Runnable loadingTask = new LoadingTask();
    /** 加载动画转到背面时的深色底板画笔（卡片局部坐标，颜色每帧设置）。 */
    private final Paint loadingBackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 翻面时叠在封面上的侧光阴影画笔：越接近侧对观众越暗，读起来才有立体感。 */
    private final Paint flipShadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /**
     * 卡片间距倍率（设置里的「封面间距」）：所有形态的间距比例都会乘上它，
     * 1.0 = 各形态原本的 CSS 间距。
     */
    private float gapScale = 1f;
    /** 卡片大小倍率（设置里的「封面大小」）：各形态算出的卡片边长都乘上它，1.0 = 原本尺寸 */
    private float cardSizeScale = 1f;
    /**
     * 「卡片透明度」默认值（22%）：正好等于各形态原本的距离渐隐系数，
     * 因此出厂设置在视觉上与旧版本一致；设为 0 时所有卡片完全不透明。
     */
    private static final float CARD_TRANSPARENCY_DEFAULT = 0.22f;
    /** 卡片透明度系数（0 = 完全不透明，1 = 最透明），由 Activity 从设置写入。 */
    private float cardTransparency = CARD_TRANSPARENCY_DEFAULT;
    private int reportedIndex = -1;
    private VelocityTracker velocityTracker;
    /** 朝向切换过渡是否进行中（由 {@link RollTask} 逐帧推进，结束后置回 false）。 */
    private boolean rolling;
    /**
     * 是否启用「旋转归位」过渡（设置里的「屏幕切换动画」）：
     * false 时不旋转，交给 Activity 用淡入衔接。
     */
    private boolean rollAnimationEnabled = true;
    /**
     * 过渡的起始旋转角：竖屏浮层舞台 → 横屏浮层舞台为 -{@link #ROLL_ANGLE}
     * （卡片从「上一朝向」的倾斜姿态转回正向），反向切换取正号。
     */
    private float rollStartAngle;
    /** 整面封面墙起手时的旋转角与缩放：applyRollFrame 把它归位到 0° / 1.0。 */
    private float rollStartRotation;
    private float rollStartScale = 1f;
    /** 过渡开始的时刻（{@link SystemClock#uptimeMillis()}）。 */
    private long rollStartTime;
    private final RollTask rollTask = new RollTask();
    /** 「待启动」过渡的逐帧重试任务：几何就绪后立即起步，不再只依赖 onSizeChanged 回调 */
    private final RollRetryTask rollRetryTask = new RollRetryTask();
    /**
     * 「待启动」的过渡标记：刚 inflate 出来的封面流宽高还是 0（cardSize 也为 0），
     * 此时起动画会被几何判断直接吞掉 —— 看上去就是动画「没生效」。
     * 因此先记下方向，等几何就绪后再真正起步（见 playOrientationRoll）。
     */
    private boolean pendingRoll;
    /** 记录待启动过渡的时刻：超过 ROLL_RETRY_TIMEOUT_MS 仍未就绪就放弃重试 */
    private long pendingRollStart;
    /** 待启动过渡的方向（true = 由竖屏浮层舞台切到横屏浮层舞台）。 */
    private boolean pendingRollFromPortrait;
    /** 待启动过渡中「上一朝向」的卡片边长（像素），用来算整面墙的起手缩放。 */
    private float pendingRollPreviousCardSize;
    /**
     * 集成模式：屏幕上只留下封面流，点击封面翻转出背面的播放控制面板
     * （面板由 MainActivity 摆在选中封面的位置上，见 {@link #getSelectedCardRect}）。
     */
    private boolean integratedMode;
    /** 选中卡片的翻转进度：0 = 正面朝观众，1 = 已完全转开（背面控制面板接管显示）。 */
    private float flipProgress;
    /** 翻转动画的目标进度（1 = 展开背面，0 = 转回封面）。 */
    private float flipTarget;
    private boolean flipping;
    private long flipStartTime;
    private float flipStartProgress;
    private final FlipTask flipTask = new FlipTask();
    private OnItemLongClickListener itemLongClickListener;
    /** 集成模式：滑动跟手翻转开关。 */
    private boolean slideFlipEnabled;
    private OnFlipGestureListener flipGestureListener;
    private boolean slideFlipTracking;
    private boolean slideFlipMoved;
    private float slideFlipDownX;
    private float slideFlipDownY;
    private float slideFlipStartProgress;
    /** 长按检测：按下后延时触发，一旦移动超过 slop 或被抬起就撤销。 */
    private final LongPressTask longPressTask = new LongPressTask();
    /** 本次触摸是否已经触发过长按（触发后不再当作点击）。 */
    private boolean longPressFired;

    public CoverFlowView(Context context) {
        this(context, null);
    }

    public CoverFlowView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        perspective = 800f * density;    // 真实数值在 onSizeChanged 中按卡片尺寸重算
        depthStep = 100f * density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        stagePaint.setColor(stageColor);
        cardBoardPaint.setColor(0xFF000000);
        cardBoardPaint.setShadowLayer(10f * density, 0f, 4f * density, 0x99000000);
        cardBorderPaint.setStyle(Paint.Style.STROKE);
        cardBorderPaint.setStrokeWidth(Math.max(1f, density));
        cardBorderPaint.setColor(0x33FFFFFF);
        setFocusable(true);
        setFocusableInTouchMode(true);
        artLoader = new CoverArtLoader(context);
        artLoader.setListener(new CoverLoadedHandler());
    }

    public void setOnItemSelectedListener(OnItemSelectedListener listener) {
        selectedListener = listener;
    }

    public void setOnItemClickListener(OnItemClickListener listener) {
        itemClickListener = listener;
    }

    public void setOnItemLongClickListener(OnItemLongClickListener listener) {
        itemLongClickListener = listener;
    }

    /** 集成模式滑动翻转的实时进度回调。 */
    public interface OnFlipGestureListener {
        void onFlipProgress(float progress);
        void onFlipSettled(float target, float current);
    }

    public void setOnFlipGestureListener(OnFlipGestureListener listener) {
        flipGestureListener = listener;
    }

    public void setSlideFlipEnabled(boolean enabled) {
        slideFlipEnabled = enabled;
    }

    /**
     * 封面位图变化时的回调：主题色背景要等真实封面解码完成才能算准。
     */
    public interface OnCoverUpdatedListener {
        void onCoverUpdated(Track track);
    }

    public void setOnCoverUpdatedListener(OnCoverUpdatedListener listener) {
        coverUpdatedListener = listener;
    }

    /** 设置卡片之外的舞台背景色（ARGB），只重绘背景，不重算几何。 */
    public void setStageColor(int color) {
        if (stageColor == color) {
            return;
        }
        stageColor = color;
        stagePaint.setColor(color);
        invalidate();
    }

    /** 当前舞台背景色（ARGB）。 */
    public int getStageColor() {
        return stageColor;
    }

    /** 某首歌当前的封面位图（真实封面或占位封面），供计算背景主题色使用。 */
    public Bitmap getCoverBitmap(Track track) {
        return track == null ? null : artLoader.getCover(track);
    }

    /**
     * 集成模式（见 {@link PlayerPreferences#isIntegratedMode}）：开启后点击封面不再直接播放，
     * 而是由 Activity 翻转出背面的播放控制面板；长按封面则回调 {@link OnItemLongClickListener}。
     * 关闭时若有面板处于展开状态，会立即收起。
     */
    public void setIntegratedMode(boolean enabled) {
        if (integratedMode == enabled) {
            return;
        }
        integratedMode = enabled;
        if (!enabled) {
            collapseFlip();
        }
        invalidate();
    }

    /**
     * 横屏舞台形态（由 Activity 按当前横屏布局模式设置）：
     * false = 左侧 3:1 分栏舞台；true = 占满全屏的浮层舞台。
     */
    public void setOverlayStage(boolean overlay) {
        if (overlayStage == overlay) {
            return;
        }
        overlayStage = overlay;
        requestLayout();
        invalidate();
    }

    /**
     * 竖屏「竖向封面流」：true 时把整个封面流旋转 90° 竖过来 ——
     * 卡片沿纵向排布、绕 X 轴侧倾，上下滑动切换歌曲；几何、间距、纵深与透明度
     * 全部沿用横屏非分栏（浮层）模式的那一套，只是把横轴换成纵轴。
     * 该模式不绘制倒影：卡片上下相邻，倒影会与其它卡片重叠。
     * 由 Activity 按当前布局写入（只有竖屏第二种模式为 true）。
     */
    public void setVerticalStage(boolean vertical) {
        if (verticalStage == vertical) {
            return;
        }
        verticalStage = vertical;
        updateGeometry(getWidth(), getHeight());
    }

    /**
     * 播放「朝向切换」过渡：整面封面墙从上一朝向的 90° 姿态旋转归位，同时缩放并淡入到
     * 正向姿态；每张封面还各自承担一半转角、并错峰起步 —— 合起来就是「每张封面旋转 90°
     * 切到横屏」的观感。
     *
     * <p>用于竖屏浮层舞台（{@code activity_main_portrait_overlay}）与横屏浮层舞台
     * （{@code activity_main_overlay}）之间切换：两者都是「封面流占满全屏、歌词在上、
     * 透明控制栏在下」，用旋转过渡衔接比直接换版更连贯。
     *
     * <p>新布局是刚 inflate 出来的（宽高与 cardSize 都还是 0），此时起动画会被几何判断
     * 吞掉，看上去就是「动画不生效」。因此这里只记下起手姿态，等几何就绪后再起步。
     *
     * @param fromPortrait     true = 由竖屏浮层舞台切到横屏浮层舞台；false = 反向
     * @param previousCardSize 上一朝向的卡片边长（像素）：用来算整面墙的起手缩放，
     *                         让新布局的封面一开始就是上一朝向的大小，换版更像一次连续变化
     */
    public void playOrientationRoll(boolean fromPortrait, float previousCardSize) {
        // 设置里选择了「淡入」时不旋转，交给 Activity 的淡入衔接
        if (!rollAnimationEnabled || tracks.isEmpty() || ROLL_ANGLE <= 0f) {
            return;
        }
        pendingRoll = true;
        pendingRollFromPortrait = fromPortrait;
        pendingRollPreviousCardSize = previousCardSize;
        pendingRollStart = SystemClock.uptimeMillis();
        startPendingRoll();
        if (pendingRoll) {
            removeCallbacks(rollRetryTask);
            postOnAnimation(rollRetryTask);
        }
    }

    /** 真正起步旋转过渡（几何已就绪时才会走到这里）。 */
    private void startRoll(boolean fromPortrait, float previousCardSize) {
        rollStartAngle = fromPortrait ? -ROLL_ANGLE : ROLL_ANGLE;
        // 整面封面墙承担另一半转角；起手缩放取「上一朝向的卡片边长 / 当前卡片边长」
        rollStartRotation = rollStartAngle * (1f - ROLL_CARD_SHARE);
        rollStartScale = 1f;
        if (previousCardSize > 0f && cardSize > 0f) {
            rollStartScale = clamp(previousCardSize / cardSize, ROLL_SCALE_MIN, ROLL_SCALE_MAX);
        }
        rollStartTime = SystemClock.uptimeMillis();
        rolling = true;
        // 过渡期间由 applyRollFrame 逐帧写旋转 / 缩放 / 透明度，取消 setTracks 的整视图淡入
        animate().cancel();
        setPivotX(getWidth() / 2f);
        setPivotY(getHeight() / 2f);
        applyRollFrame(0f);
        removeCallbacks(rollTask);
        postOnAnimation(rollTask);
    }

    /**
     * 把过渡进度（0 ~ 1）写到整面封面墙上：旋转角与缩放从起手姿态归位到 0° / 1.0，
     * 透明度同步淡入 —— 新布局一开始就与上一朝向的尺寸、角度相近，换版因此不会被看成硬切。
     */
    private void applyRollFrame(float eased) {
        setRotation(rollStartRotation * (1f - eased));
        float scale = rollStartScale + (1f - rollStartScale) * eased;
        setScaleX(scale);
        setScaleY(scale);
        setAlpha(ROLL_MIN_ALPHA + (1f - ROLL_MIN_ALPHA) * eased);
    }

    /** 几何就绪后启动之前记下的过渡（由 onSizeChanged 或 RollRetryTask 调用）。 */
    private void startPendingRoll() {
        if (!pendingRoll || cardSize <= 0f || getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        pendingRoll = false;
        removeCallbacks(rollRetryTask);
        startRoll(pendingRollFromPortrait, pendingRollPreviousCardSize);
    }

    /**
     * 是否启用「旋转归位」过渡（设置里的「屏幕切换动画」）。
     *
     * <p>关闭时 {@link #playOrientationRoll(boolean, float)} 直接返回，过渡交给 Activity
     * 的淡入；若切换开关时旋转正在进行，立即取消并把封面墙恢复为正向姿态。
     */
    public void setRollAnimationEnabled(boolean enabled) {
        if (rollAnimationEnabled == enabled) {
            return;
        }
        rollAnimationEnabled = enabled;
        if (!enabled) {
            // 关闭时把「待启动」的过渡一并丢弃，避免下一次布局完成时又突然转一下
            pendingRoll = false;
            removeCallbacks(rollRetryTask);
        }
        if (!enabled && rolling) {
            rolling = false;
            removeCallbacks(rollTask);
            applyRollFrame(1f);
            invalidate();
        }
    }

    /**
     * 横屏分栏舞台一次展示的封面数（7 张或 5 张，由 Activity 按设置写入）。
     * 数量变化会影响卡片边长、间距比例与可视张数，因此要立即重算几何。
     */
    public void setSplitCoverCount(int count) {
        int value = count == SPLIT_COVERS_FIVE ? SPLIT_COVERS_FIVE : SPLIT_COVERS_SEVEN;
        if (splitCoverCount == value) {
            return;
        }
        splitCoverCount = value;
        updateGeometry(getWidth(), getHeight());
    }

    /**
     * 卡片间距倍率（设置里的「封面间距」，由 Activity 按当前档位写入）。
     * 只影响间距，不改变卡片大小与倒影，因此改完直接重算几何即可。
     *
     * @param scale 倍率，1.0 = 各形态原本的间距；≤ 0 时按 1.0 处理
     */
    public void setGapScale(float scale) {
        float value = scale <= 0f ? 1f : scale;
        if (Math.abs(gapScale - value) < 0.001f) {
            return;
        }
        gapScale = value;
        updateGeometry(getWidth(), getHeight());
    }

    /** 切换 Cover Flow 卡片动画：false = 当前效果，true = iOS6 纵深递进效果。 */
    public void setIos6Style(boolean enabled) {
        if (ios6Style == enabled) {
            return;
        }
        ios6Style = enabled;
        if (getWidth() > 0 && getHeight() > 0) {
            updateGeometry(getWidth(), getHeight());
        }
        invalidate();
    }

    /** iOS6 卡片形状：false = 默认圆角与细描边，true = 直角且无白色描边。 */
    public void setIos6CardShape(boolean square) {
        if (ios6Square == square) {
            return;
        }
        ios6Square = square;
        updateCardShape();
        invalidate();
    }

    private void updateCardShape() {
        cardCornerRadius = ios6Square ? 0f : cardSize * 0.035f;
        cardClipPath.reset();
        if (ios6Square) {
            cardClipPath.addRect(-cardHalf, -cardHalf, cardHalf, cardHalf,
                    Path.Direction.CW);
        } else {
            cardClipPath.addRoundRect(-cardHalf, -cardHalf, cardHalf, cardHalf,
                    cardCornerRadius, cardCornerRadius, Path.Direction.CW);
        }
    }
    /**
     * 设置里的「封面信息」：是否把歌曲名 / 作者 / 专辑名画在每张封面的底部。
     * 切换后立即重绘（文字尺寸只依赖卡片边长，不需要重算几何）。
     *
     * @param enabled true 时在封面上绘制歌曲信息
     */
    public void setCoverInfoEnabled(boolean enabled) {
        if (coverInfoEnabled == enabled) {
            return;
        }
        coverInfoEnabled = enabled;
        coverInfoCache.clear();
        invalidate();
    }
    /**
     * 「渲染模式」：false = 播放时渲染（只对需要联网的曲目生效）。
     *
     * <p>开启后，<b>在线搜索加入与歌单导入</b>的曲目在绘制过程只画占位封面、不发起
     * 真实封面与倒影的后台解码，等开始播放时由 Activity 调用
     * {@link #refreshCovers()} 统一补上。<b>本地曲目不受影响</b>，仍按「即时渲染」
     * 处理（本地封面解码很快，没有必要延迟）。</p>
     */
    public void setLiveCoverLoading(boolean enabled) {
        if (liveCoverLoading == enabled) {
            return;
        }
        liveCoverLoading = enabled;
        invalidate();
    }
    /**
     * 在线封面 / 歌词到达后调用：让可见范围的卡片重新取一次封面。
     *
     * <p>只调用 {@link #invalidate()} 只会重绘，图上仍然是之前缓存的占位封面
     * （渐变方块）。这里对可见范围内每张卡片重新发起一次 {@code requestCover}
     * （内部按 key 去重，重复调用开销极小），真实封面解码完成后由
     * {@link CoverArtLoader.OnCoverLoadedListener} 再触发一次重绘。</p>
     */
    public void refreshCovers() {
        if (artLoader == null) {
            return;
        }
        // 外部（在线封面到达、开始播放）要求强制补取：忽略「刚失败过」的退避间隔
        settledCoversFilled = true;
        requestVisibleCovers(true, true);
        invalidate();
    }

    /** 本地封面下载完成后清掉对应歌曲的旧内存图，再重新补取可见封面。 */
    public void reloadCovers(java.util.Set<String> cacheKeys) {
        if (artLoader == null) {
            return;
        }
        if (cacheKeys != null) {
            for (int i = 0; i < tracks.size(); i++) {
                Track track = tracks.get(i);
                if (cacheKeys.contains(OnlineMedia.key(track))) {
                    artLoader.clearCover(track);
                }
            }
        }
        refreshCovers();
    }

    /**
     * 静止后补齐可见范围的封面（每次停稳只执行一次）。
     *
     * <p>滑动 / 吸附期间卡片一进入绘制范围就已经发起解码（见 drawCard），这里只做
     * 最后一次兜底：把中心前后各 {@code neighbourCount + 2} 张再强制取一次，
     * 覆盖拖动过程中因队列限流被丢弃的请求。</p>
     */
    private void fillVisibleCovers() {
        if (artLoader == null || tracks.isEmpty() || settledCoversFilled) {
            return;
        }
        settledCoversFilled = true;
        // 静止补齐忽略「刚失败过」的退避：快速甩动时这些卡片的解码可能刚刚失败过
        // （failedAt 会挡住 1.5 秒），不强制的话它们会一直停在占位图上。
        // includeDeferred = false：延迟曲目（在线 / 歌单导入）等播放时再补，本地曲目照常补齐
        requestVisibleCovers(true, false);
    }

    /**
     * 「渲染模式：播放时渲染」是否对这首曲目生效。
     *
     * <p>只有需要联网的曲目（在线搜索加入、LX 歌单导入）才延迟到播放时加载；
     * 本地曲目不受渲染模式影响，始终按「即时渲染」处理 —— 否则本地封面也会
     * 变成拖动时不加载、必须点播放才出现。</p>
     */
    private boolean defersCover(Track track) {
        return !liveCoverLoading && track != null && (track.online || track.imported);
    }

    /**
     * 对当前可见范围发起一次封面请求。
     *
     * @param force           忽略「刚失败过」的退避间隔
     * @param includeDeferred 是否包含「播放时渲染」需要延迟的曲目（开始播放时为 true）
     */
    private void requestVisibleCovers(boolean force, boolean includeDeferred) {
        requestCoversAround(Math.round(position), force, includeDeferred);
    }

    /**
     * 对指定下标前后各 {@code neighbourCount + 2} 张卡片发起封面请求。
     *
     * <p>松手 / 跳转时用它预取目标窗口：吸附动画要跑几百毫秒，这段动画期间
     * 目标卡片已经全部可见，提前排队可以让解码和动画同时进行，停稳时封面已经就绪，
     * 而不是等动画结束才从占位图开始加载。</p>
     */
    private void requestCoversAround(int center, boolean force, boolean includeDeferred) {
        if (artLoader == null || tracks.isEmpty()) {
            return;
        }
        // +2：屏幕边缘常有一半露在外面的卡片，只 +1 会漏掉它们
        int span = Math.max(neighbourCount + 2, ios6Style ? 6 : 0);
        // 从外向内入队，中心卡片最后入队；本地队列同优先级后进先出，
        // 因此中心与紧邻卡片会最先解码。
        for (int distance = span; distance >= 0; distance--) {
            int left = center - distance;
            if (left >= 0 && left < tracks.size()) {
                requestCoverAt(left, force, includeDeferred);
            }
            if (distance == 0) {
                continue;
            }
            int right = center + distance;
            if (right >= 0 && right < tracks.size()) {
                requestCoverAt(right, force, includeDeferred);
            }
        }
    }

    private void requestCoverAt(int index, boolean force, boolean includeDeferred) {
        Track track = tracks.get(index);
        if (!includeDeferred && defersCover(track)) {
            return;
        }
        artLoader.requestCover(track, force);
    }
    /**
     * 开始「等待解析」的加载动画：中间那张封面绕自身竖直中轴持续旋转。
     *
     * <p>只用于需要网络解析的导入曲目；解析结束（成功或失败）后调用
     * {@link #stopLoadingAnimation()}。动画叠加在原有 3D 变换之后，
     * 因此不会改变卡片的透明度渐隐、透视缩放与位置。</p>
     */
    public void startLoadingAnimation() {
        if (loadingAnimating) {
            return;
        }
        loadingAnimating = true;
        loadingAngle = 0f;
        loadingLastFrameUptime = android.os.SystemClock.uptimeMillis();
        removeCallbacks(loadingTask);
        post(loadingTask);
    }

    /** 停止加载动画并复位角度（可重复调用）。 */
    public void stopLoadingAnimation() {
        boolean wasAnimating = loadingAnimating;
        loadingAnimating = false;
        removeCallbacks(loadingTask);
        if (!wasAnimating && loadingAngle == 0f) {
            return;
        }
        loadingAngle = 0f;
        invalidate();
    }

    /** 加载动画是否正在进行（Activity 据此避免重复启动）。 */
    public boolean isLoadingAnimationRunning() {
        return loadingAnimating;
    }

    /**
     * 卡片大小倍率（设置里的「封面大小」，由 Activity 按当前档位写入）：卡片边长乘上它，
     * 间距与倒影随之等比变化，改完直接重算几何即可。
     *
     * @param scale 倍率，1.0 = 各形态原本的卡片大小；≤ 0 时按 1.0 处理
     */
    public void setCardSizeScale(float scale) {
        float value = scale <= 0f ? 1f : scale;
        if (Math.abs(cardSizeScale - value) < 0.001f) {
            return;
        }
        cardSizeScale = value;
        updateGeometry(getWidth(), getHeight());
    }

    /**
     * 卡片透明度（设置里的「卡片透明度」，由 Activity 按百分比写入）：
     * 0 = 所有卡片完全不透明，并按原本的距离渐隐压暗；100 = 两侧卡片最透明。
     * 中间卡片始终不透明。默认 22% 与各形态原本的距离渐隐一致。
     */
    public void setCardTransparency(int percent) {
        int value = percent < 0 ? 0 : (percent > 100 ? 100 : percent);
        float next = value / 100f;
        if (Math.abs(next - cardTransparency) < 0.0005f) {
            return;
        }
        cardTransparency = next;
        invalidate();
    }

    public void setTracks(List<Track> list) {
        tracks.clear();
        if (list != null) {
            tracks.addAll(list);
        }
        position = tracks.isEmpty() ? 0f : (float) Math.floor(tracks.size() / 2.0);
        target = position;
        reportedIndex = -1;
        pressedIndex = -1;
        dragging = false;
        settling = false;
        settledCoversFilled = false;
        removeCallbacks(frameTask);
        // 换歌单时把封面恢复到正面（背面控制面板由 Activity 负责收起）
        collapseFlip();
        if (tracks.isEmpty()) {
            invalidate();
            return;
        }
        setAlpha(0f);
        animate().alpha(1f).setDuration(420L).start();
        invalidate();
        reportSelection();
    }

    public int getSelectedIndex() {
        if (tracks.isEmpty()) {
            return -1;
        }
        int index = Math.round(target);
        if (index < 0) {
            index = 0;
        }
        if (index >= tracks.size()) {
            index = tracks.size() - 1;
        }
        return index;
    }

    public void setSelectedIndex(int index) {
        if (tracks.isEmpty()) {
            return;
        }
        if (index < 0) {
            index = 0;
        }
        if (index >= tracks.size()) {
            index = tracks.size() - 1;
        }
        target = index;
        settledCoversFilled = false;
        if (Math.abs(position - target) > 0.001f) {
            requestCoversAround(Math.round(target), true, false);
            startSettling();
        } else {
            // 已经停在目标上：不会有缓动帧，直接补一次封面
            fillVisibleCovers();
        }
        reportSelection();
        invalidate();
    }

    /**
     * 瞬间跳转到指定下标：直接把 position 与 target 设为目标值，不走逐帧缓动。
     *
     * <p>跨越大跨度时（例如点歌单里索引很靠后的歌），逐帧缓动会让中间经过的每张
     * 卡片都绘制一帧，既卡顿又「闪烁」。解析成功、按 id 定位这类「结果已经确定、
     * 必须立刻对齐」的场景改用它；手指拖动与上下首按钮仍走
     * {@link #setSelectedIndex(int)} 的平滑过渡。</p>
     *
     * @param index 目标下标（越界会被夹到 [0, size-1]）
     */
    public void jumpToIndex(int index) {
        if (tracks.isEmpty()) {
            return;
        }
        int value = index < 0 ? 0 : (index >= tracks.size() ? tracks.size() - 1 : index);
        // 停掉可能在跑的缓动与加载旋转，否则它们会继续改 position 并触发重绘
        settling = false;
        settledCoversFilled = false;
        removeCallbacks(frameTask);
        stopLoadingAnimation();
        dragging = false;
        velocityTracker = null;
        position = value;
        target = value;
        invalidate();
        fillVisibleCovers();
        reportSelection();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        updateGeometry(width, height);
        // 几何就绪：若之前记着一次「朝向切换」过渡，现在才真正起步
        startPendingRoll();
    }

    /**
     * 可视区间（内边距）变化后重新计算几何。{@link #setPadding} 不会改变视图尺寸，
     * 因此不会触发 {@link #onSizeChanged}，必须由调用方显式刷新。
     */
    public void refreshGeometry() {
        updateGeometry(getWidth(), getHeight());
    }

    /** 背面的播放控制面板当前是否处于展开状态（由 {@link #startFlip} 驱动）。 */
    public boolean isFlipped() {
        return flipProgress > 0.001f;
    }

    /**
     * 当前翻转进度：0 = 完全正面（封面），1 = 完全背面（控制面板）。
     *
     * <p>Activity 用它作为下一次翻转的起点：中途被打断时从当前进度接着走，
     * 而不是硬跳回 0 或 1 重来（那会让翻转显得很生硬）。
     */
    public float getFlipProgress() {
        return flipProgress;
    }

    /**
     * 翻转所用的透视焦距（像素），与封面自身 camera 的视距一致。
     *
     * <p>Activity 把它设给背面控制面板的相机距离：两个面的焦距相同，
     * 旋转过程中的宽度变化才会严格同步，交叉淡入时不会出现「宽度对不上」的抖动。
     */
    public float getFlipPerspective() {
        return perspective;
    }

    /**
     * 当前朝向下的卡片边长（像素）。
     *
     * <p>Activity 在换朝向之前先记下它，重建布局后再交给
     * {@link #playOrientationRoll(boolean, float)}：起手缩放取「上一朝向的卡片边长 /
     * 当前卡片边长」，新布局的封面因此一开始就是上一朝向的大小，换版不会被看成硬切。
     */
    public float getCardSize() {
        return cardSize;
    }

    /**
     * 集成模式：展开 / 收起选中封面的背面。
     *
     * <p>true 时封面绕自身竖直中轴转开 {@link #FLIP_ANGLE} 度（半程恰好侧对观众，之后不再绘制正面），
     * 同时（由 Activity 摆好的）背面控制面板从相反方向转正，两者互补形成一次完整翻转。
     *
     * @param open true = 翻到背面，false = 转回封面
     */
    public void startFlip(boolean open) {
        float wanted = open ? 1f : 0f;
        if (Math.abs(flipTarget - wanted) < 0.001f && Math.abs(flipProgress - wanted) < 0.001f) {
            return;
        }
        flipTarget = wanted;
        flipStartProgress = flipProgress;
        flipStartTime = SystemClock.uptimeMillis();
        if (!flipping) {
            flipping = true;
            postOnAnimation(flipTask);
        }
        invalidate();
    }

    /** 立即收起背面（无动画）：换布局、换歌单或退出集成模式时使用。 */
    public void collapseFlip() {
        removeCallbacks(flipTask);
        flipping = false;
        flipProgress = 0f;
        flipTarget = 0f;
        invalidate();
    }

    /**
     * 由 Activity 的单一动画驱动翻转进度（集成模式）。
     *
     * <p>封面与背面的控制面板因此共用同一个时钟与同一条曲线，
     * 不会出现两个面各走各的、中途错位的情况。
     *
     * @param progress 0 = 完全正面（封面），1 = 完全背面（控制面板）
     */
    public void setFlipProgress(float progress) {
        // 外部驱动时停掉内部的帧任务，避免两条时钟互相覆盖
        removeCallbacks(flipTask);
        flipping = false;
        float value = progress < 0f ? 0f : (progress > 1f ? 1f : progress);
        flipProgress = value;
        flipTarget = value;
        invalidate();
    }

    /**
     * 选中封面在视图坐标系里的正方形区域（未叠加旋转时的卡片范围），
     * 供 Activity 把背面的控制面板精确铺在该封面上；视图还没测量出尺寸时返回空矩形。
     */
    public void getSelectedCardRect(Rect out) {
        if (tracks.isEmpty() || cardSize <= 0f) {
            out.setEmpty();
            return;
        }
        float half = cardHalf;
        out.set(Math.round(centerX - half), Math.round(centerY - half),
                Math.round(centerX + half), Math.round(centerY + half));
    }

    /**
     * 选中封面的封面位图（真实封面或占位封面），供集成模式的背面板生成背景
     * （高斯模糊 / 上下轴对称）；曲库为空或视图还没就绪时返回 null。
     *
     * <p>返回的是缓存中的位图，调用方只读使用，不要回收。
     */
    public Bitmap getSelectedCover() {
        if (tracks.isEmpty() || artLoader == null) {
            return null;
        }
        int index = getSelectedIndex();
        if (index < 0 || index >= tracks.size()) {
            return null;
        }
        return artLoader.getCover(tracks.get(index));
    }

    /** 当前是否为竖向封面流（竖屏第二种模式，且确实处于竖屏）。 */
    private boolean isVertical() {
        return verticalStage && !landscape;
    }

    private void updateGeometry(int width, int height) {
        centerX = width / 2f;
        // 顶部内边距（如竖屏的歌词面板占位）：卡片排在它下面，不会被歌词挡住
        float topInset = getPaddingTop();
        float usableHeight = height - topInset - getPaddingBottom();
        if (usableHeight < 1f) {
            topInset = 0f;
            usableHeight = height;
        }
        float base;
        landscape = width > height;
        if (isVertical()) {
            // 竖向封面流（竖屏第二种模式）：卡片沿纵向排布，边长取视图宽度的 78%；
            // 纵向区间是「顶部歌词条下沿 ~ 屏幕底部」（底部控制栏是渐隐浮层，不预留），
            // 该模式不画倒影（见下面的 reflectionTarget），区间只需容纳卡片本身。
            float stageHeight = Math.max(1f, height - topInset - getPaddingBottom());
            float limit = stageHeight - VERTICAL_BLOCK_MARGIN * density;
            float floor = width * VERTICAL_MIN_CARD_WIDTH_RATIO;
            if (limit < floor) {
                limit = floor;
            }
            base = Math.min(width * VERTICAL_CARD_WIDTH_RATIO, limit);
        } else if (landscape) {
            if (overlayStage) {
                // 浮层舞台（封面流占满全屏）：歌词条下沿是唯一硬边界，底部控制栏只是渐隐浮层，
                // 不计入可用高度 —— 否则两张浮层会吃掉近一半高度，卡片随之缩成中间一小团。
                // 卡片边长按「卡片 + 完整倒影」排进「歌词条下沿 ~ 屏幕底部」这一段反算，
                // 再受舞台宽度比例限制，卡片链因此能像 HTML 那样几乎铺满整个屏幕。
                float stageHeight = Math.max(1f, height - topInset);
                float limit = (stageHeight - OVERLAY_BLOCK_MARGIN * density)
                        / (1f + REFLECTION_RATIO_OVERLAY);
                float floor = height * OVERLAY_MIN_CARD_HEIGHT;
                if (limit < floor) {
                    limit = floor;
                }
                base = Math.min(width * LAND_CARD_WIDTH_RATIO, limit);
            } else if (splitCoverCount == SPLIT_COVERS_FIVE) {
                // 分栏舞台「一次展示 5 张封面」：透视 / 纵深 / 旋转 / 透明度 / 间距 / 消失点
                // 全部照搬参考 HTML，卡片边长则按「链条末端落在舞台边缘」与「卡片 + 完整倒影
                // 排进舞台高度」取小（见 fillSplitFiveCardSize）
                base = fillSplitFiveCardSize(width, usableHeight);
            } else {
                // 分栏舞台（左侧 3/4）只排 7 张卡片：卡片边长按“舞台宽度 × 0.42”取，
                // 再受“可用高度 × 0.66”限制，使 |offset| ≤ 3 的卡片链投影后正好铺满舞台宽度
                base = Math.min(width * LAND_CARD_WIDTH_RATIO_SPLIT,
                        usableHeight * LAND_CARD_HEIGHT_LIMIT_SPLIT);
            }
        } else if (overlayStage) {
            // 竖屏浮层舞台（封面流占满全屏）：歌词条下沿是唯一硬边界，底部控制栏只是渐隐浮层，
            // 不计入可用高度 —— 卡片边长按「卡片 + 完整 65% 倒影」排进「歌词条下沿 ~ 屏幕底部」
            // 反算，再受舞台宽度比例限制，卡片因此比标准竖屏更大、真正铺满屏幕。
            float stageHeight = Math.max(1f, height - topInset - getPaddingBottom());
            float limit = (stageHeight - OVERLAY_BLOCK_MARGIN * density)
                    / (1f + REFLECTION_RATIO_PORTRAIT);
            float floor = width * PORTRAIT_MIN_CARD_WIDTH_RATIO;
            if (limit < floor) {
                limit = floor;
            }
            base = Math.min(width * PORTRAIT_OVERLAY_CARD_WIDTH_RATIO, limit);
        } else {
            // 竖屏只排 3 张卡片：卡片取视图宽度的 0.70，两侧卡片才会顶到屏幕边缘、不留空。
            // 上限按「卡片 + 完整 65% 倒影」整块能排进歌词面板与控制面板之间的可视区间反算，
            // 倒影长度因此与参考 HTML 完全一致，不会被底部控制栏挤成一小截；
            // 空间实在不够时用兜底下限保住卡片，倒影改为按剩余空间缩短。
            base = width * PORTRAIT_CARD_WIDTH_RATIO;
            float bandLimit = (usableHeight - PORTRAIT_BLOCK_MARGIN * density)
                    / (1f + REFLECTION_RATIO_PORTRAIT);
            float floor = width * PORTRAIT_MIN_CARD_WIDTH_RATIO;
            if (bandLimit < floor) {
                bandLimit = floor;
            }
            if (base > bandLimit) {
                base = bandLimit;
            }
        }
        // 设置里的「封面大小」倍率：卡片边长乘上它，间距与倒影随之等比变化
        cardSize = base * cardSizeScale;
        // 安全兜底：放大后的卡片不能高过可用高度，否则会被上下裁掉
        float maxCardSize = Math.max(1f, usableHeight);
        if (cardSize > maxCardSize) {
            cardSize = maxCardSize;
        }
        cardHalf = cardSize / 2f;
        updateCardShape();

        // CSS: .card { top: 50% } + .stage { perspective-origin: 50% 45% }
        // 卡片中心在 50% 高度、消失点在 45% 高度 → 越远的卡片越向消失点收拢（略微上浮）；
        // 横屏分栏 5 张模式照搬参考 HTML，消失点取 40% 高度
        if (isVertical()) {
            // 竖向封面流：卡片链在纵向区间里居中；消失点由「一列」变成「一行」（横向 45%），
            // 两侧卡片沿该列向消失点收拢，与横屏浮层模式形成镜像。
            float stageHeight = Math.max(1f, height - topInset - getPaddingBottom());
            centerY = topInset + stageHeight * 0.5f;
            originY = centerY;
            originX = width * VERTICAL_ORIGIN_X_RATIO;
        } else if (landscape && overlayStage) {
            // 浮层模式：卡片顶端紧贴歌词条下沿，下半部分自然沉入透明控制栏的渐隐里
            // （控制栏遮罩是从下往上变透明的，压在其中的部分几乎不会被压暗）；
            // 消失点也以「歌词条下沿 ~ 屏幕底部」为基准，与后面整块居中用的区间一致
            centerY = topInset + cardHalf;
            originY = topInset + (height - topInset) * originYRatio();
        } else {
            centerY = topInset + usableHeight
                    * (landscape ? CENTER_Y_RATIO_LAND : CENTER_Y_RATIO_PORTRAIT);
            originY = topInset + usableHeight * originYRatio();
        }
        // 卡片不越出视图：上下各留 4dp；浮层模式只按屏幕边缘判断（浮层是覆盖层，允许被压住）
        boolean softBands = overlayStage;
        float minCenterY = (softBands ? 0f : topInset) + cardHalf + 4f * density;
        float maxCenterY = height - (softBands ? 0f : getPaddingBottom())
                - cardHalf - 4f * density;
        if (centerY < minCenterY) {
            centerY = minCenterY;
        }
        if (maxCenterY > minCenterY && centerY > maxCenterY) {
            centerY = maxCenterY;
        }
        // 视距与纵深按形态取值：5 张模式用更短的视距与更陡的纵深，卡片少时才不会显得平铺
        perspective = cardSize * perspectiveRatio();
        depthStep = cardSize * depthRatio();
        // x / z / rotateY / opacity 四个公式通用，只有卡片数、间距与倒影强度不同
        // 卡片数要先定下来：竖屏的间距比例要按它反算，链条末端才能落在舞台边缘
        if (isVertical()) {
            neighbourCount = NEIGHBOURS_OVERLAY;                       // 与横屏非分栏模式一致：共 9 张
        } else if (landscape) {
            if (overlayStage) {
                neighbourCount = NEIGHBOURS_OVERLAY;                   // 9 张
            } else {
                neighbourCount = splitCoverCount == SPLIT_COVERS_FIVE
                        ? NEIGHBOURS_SPLIT_FIVE : NEIGHBOURS_SPLIT;    // 5 张 / 7 张
            }
        } else {
            neighbourCount = NEIGHBOURS_PORTRAIT;                      // 3 张
        }
        gap = cardSize * gapRatio(width);           // CSS: --gap = --cw * (0.48 / 0.56 / 0.58 / 反算值)
        maxDistance = neighbourCount;                    // CSS: visibility = abs <= N（命中范围）
        drawDistance = neighbourCount + EDGE_FADE_SPAN;  // 边界外再留 0.75 格用于淡入/淡出
        if (ios6Style) {
            // 竖屏保留中心上下各约 2 张为主体，再让第 3 格在屏幕边缘渐隐，补满空间
            drawDistance = isVertical() ? 3.8f : Math.max(drawDistance, 5.5f);
        }
        float reflectionGapValue = 3f * density;    // CSS: below 3px
        // 竖屏、横屏分栏 5 张、横屏浮层三种形态都按「卡片 + 倒影」整块居中，倒影预留固定长度；
        // 竖屏浮层（封面流占满全屏）同样如此；只有横屏分栏 7 张仍是整卡镜像、按剩余空间压缩
        boolean overlayBlock = overlayStage;
        boolean blockCentered = !isVertical() && (!landscape || splitFiveStage() || overlayBlock);
        float reflectionTarget;
        if (isVertical()) {
            // 竖向封面流（竖屏第二种模式）不画倒影：卡片沿纵轴排布、上下两侧都是卡片，
            // 倒影会与相邻卡片重叠成一团，去掉后画面更干净
            reflectionTarget = 0f;
        } else if (!landscape) {
            reflectionTarget = REFLECTION_RATIO_PORTRAIT;
        } else if (overlayBlock) {
            reflectionTarget = REFLECTION_RATIO_OVERLAY;
        } else if (blockCentered) {
            reflectionTarget = REFLECTION_RATIO_SPLIT_FIVE;
        } else {
            reflectionTarget = REFLECTION_RATIO_LAND;
        }
        float reflectionHeight = cardSize * reflectionTarget;
        // 整块居中时的可视区间：浮层模式只以歌词条下沿为硬边界（底部控制栏是渐隐浮层），
        // 竖屏与分栏 5 张模式则用内边距算出的可用高度
        float bandTop = topInset;
        float bandHeight = overlayBlock ? Math.max(1f, height - topInset) : usableHeight;
        // 倒影若越过可视区间会被硬裁切，这里压缩到剩余空间，让渐隐自然收尾
        float available;
        if (blockCentered) {
            // 整块居中：倒影可用高度只看「卡片 + 倒影」这一整块
            available = bandHeight - cardSize - reflectionGapValue - 6f * density;
        } else {
            available = height - (centerY + cardHalf) - reflectionGapValue - 6f * density;
        }
        if (reflectionTarget <= 0f) {
            // 该形态不画倒影（竖向封面流）：既不占高度，也不烘焙位图
            reflectionHeight = 0f;
            reflectionHeightRatio = 0f;
        } else {
            if (reflectionHeight > available) {
                reflectionHeight = available;
            }
            if (reflectionHeight < 0f) {
                reflectionHeight = 0f;
            }
            // 比例量化到 REFLECTION_RATIO_STEP 的整数倍：几何微调后烘焙键保持稳定，
            // 不会因几像素的变化重新烘焙整库倒影（最多几像素的拉伸，肉眼不可见）。
            float ratio = cardSize > 0f ? reflectionHeight / cardSize : reflectionTarget;
            int ratioSteps = Math.round(ratio / REFLECTION_RATIO_STEP);
            if (ratioSteps < 1) {
                ratioSteps = 1;
            }
            reflectionHeightRatio = ratioSteps * REFLECTION_RATIO_STEP;
            reflectionHeight = reflectionHeightRatio * cardSize;
        }
        if (blockCentered) {
            // 竖屏、横屏 5 张与横屏浮层：卡片 + 倒影作为一整块在可视区间里垂直居中。
            // 竖屏的歌词面板与控制面板都是覆盖层，这样卡片不会被歌词压住，
            // 倒影也不会沉进底部控制栏；横屏浮层模式则让预留的倒影正好落到屏幕底部。
            float block = cardSize + reflectionGapValue + reflectionHeight;
            centerY = bandTop + Math.max(0f, (bandHeight - block) / 2f) + cardHalf;
            originY = bandTop + bandHeight * originYRatio();
            // 极端比例下再夹一次，保证整块不越出可视区间
            float minY = bandTop + cardHalf + 4f * density;
            float maxY = bandTop + bandHeight - cardHalf - 4f * density;
            if (centerY < minY) {
                centerY = minY;
            }
            if (maxY > minY && centerY > maxY) {
                centerY = maxY;
            }
        }
        // 位图比例已与绘制矩形等比（见上面的量化），drawCard 按该比例缩放绘制
        if (reflectionTarget <= 0f) {
            // 竖向封面流不画倒影：无需烘焙，也不为它占用位图缓存
            reflectionEnabled = false;
        } else if (landscape) {
            float reflectionAlpha = splitFiveStage() ? REFLECTION_ALPHA_SPLIT_FIVE
                    : (overlayBlock ? REFLECTION_ALPHA_OVERLAY : REFLECTION_ALPHA_LAND);
            artLoader.setReflectionProfile(reflectionHeightRatio, reflectionAlpha,
                    REFLECTION_DOWNSCALE_LAND);
        } else {
            artLoader.setReflectionProfile(reflectionHeightRatio, REFLECTION_ALPHA_PORTRAIT, 1);
        }
        // 封面与倒影共用一个正方形绘制矩形：封面位图尺寸（448~640）与卡片边长不一定相同，
        // 两者必须按同一个目标矩形绘制，否则会出现「倒影比封面大」的错位
        coverRect.set(-cardHalf, -cardHalf, cardHalf, cardHalf);
        reflectionRect.set(-cardHalf, cardHalf + reflectionGapValue, cardHalf,
                cardHalf + reflectionGapValue + reflectionHeight);
        reflectionEnabled = reflectionHeight > 1f;   // 竖向封面流不画倒影，其余形态保留
        // 封面信息（歌曲名 / 作者 / 专辑名）：字号、内边距与基线都按卡片边长换算，
        // 这样自定义封面大小、切换布局后文字的观感保持一致
        updateCoverInfoMetrics();
        coverInfoCache.clear();
        invalidate();
    }

    /**
     * 间距比例（相对卡片边长）。CSS 的 0.48 是按 9 张卡片排满全屏推出来的；卡片数减少后
     * 必须把间距放宽，投影后的链条末端才仍能落在舞台边缘 —— 否则两侧会留下大片空白。
     * <ul>
     *     <li>横屏浮层舞台（9 张）：比 CSS 原值放宽 25% 的 {@link #GAP_RATIO_OVERLAY}，
     *         卡片链才几乎铺满整个屏幕宽度；</li>
     *     <li>横屏分栏 7 张：以 {@link #GAP_RATIO_SPLIT} 为间距比例上限（两侧卡片有足够
     *         露出，不会被居中卡片挡住）；仅当极端舞台比例下 0.56 会让最外侧卡片越出舞台时，
     *         才收窄到“链条末端落在舞台边缘”的反算值（见 splitGapRatio）。</li>
     *     <li>横屏分栏 5 张：用参考 HTML 的 {@link #GAP_RATIO_SPLIT_FIVE}，舞台改由卡片边长铺满；</li>
     *     <li>竖屏 3 张：按“链条末端正好落在舞台边缘”反算，下限 {@link #GAP_RATIO_PORTRAIT}。</li>
     * </ul>
     * 以上取值最后都会乘上设置里「封面间距」的倍率（{@link #gapScale}，见
     * {@link #setGapScale(float)}）：调大间距时两侧卡片会向外散开，甚至在舞台边缘被裁切。
     */
    private float gapRatio(int width) {
        float ratio;
        if (isVertical()) {
            ratio = GAP_RATIO_OVERLAY;      // 与横屏非分栏模式一致（0.60）
        } else if (landscape) {
            if (overlayStage) {
                ratio = GAP_RATIO_OVERLAY;
            } else if (splitCoverCount == SPLIT_COVERS_FIVE) {
                ratio = GAP_RATIO_SPLIT_FIVE;   // CSS: --gap = --cw * 0.58（参考 HTML 原值）
            } else {
                ratio = splitGapRatio(width);
            }
        } else {
            ratio = fillGapRatio(width, NEIGHBOURS_PORTRAIT, GAP_RATIO_PORTRAIT);
        }
        return scaledGapRatio(ratio);
    }

    /**
     * 乘上设置里「封面间距」的倍率（{@link #gapScale}），再夹在 {@link #GAP_RATIO_MIN}
     * 与 {@link #GAP_RATIO_MAX} 之间。所有舞台形态的间距都经由这一个入口受设置影响，
     * 卡片边长与倒影不受影响。
     */
    private float scaledGapRatio(float ratio) {
        float value = ratio * gapScale;
        if (value < GAP_RATIO_MIN) {
            return GAP_RATIO_MIN;
        }
        if (value > GAP_RATIO_MAX) {
            return GAP_RATIO_MAX;
        }
        return value;
    }

    /**
     * 横屏分栏 7 张模式的间距比例：以上限 {@link #GAP_RATIO_SPLIT} 为准（此时相邻卡片有
     * 足够的重叠露出，不会被居中卡片完全挡住）；仅当某些极端舞台比例下 0.56 会让最外侧卡片
     * 越出舞台时，才收窄到“链条末端落在舞台边缘”的反算值。
     */
    private float splitGapRatio(int width) {
        float fit = fillGapRatio(width, NEIGHBOURS_SPLIT, 0f);
        return fit < GAP_RATIO_SPLIT ? fit : GAP_RATIO_SPLIT;
    }

    /** 当前是否为横屏分栏舞台的「一次展示 5 张封面」模式 */
    private boolean splitFiveStage() {
        return landscape && !overlayStage && splitCoverCount == SPLIT_COVERS_FIVE;
    }

    /** 视距比例（相对卡片边长）：CSS 为 1200 / 280，5 张模式用参考实现的 2000 / 300 */
    private float perspectiveRatio() {
        return splitFiveStage() ? PERSPECTIVE_RATIO_SPLIT_FIVE : PERSPECTIVE_RATIO;
    }

    /** 纵深比例（相对卡片边长）：CSS 为 z = -|offset| * 160，5 张模式用参考实现的 50 / 300 */
    private float depthRatio() {
        return splitFiveStage() ? DEPTH_RATIO_SPLIT_FIVE : DEPTH_RATIO;
    }

    /** rotateY 上限：CSS 为 -85°（曲率 0.85），5 张模式用参考实现的 -82°（曲率 0.75） */
    private float rotateMax() {
        return splitFiveStage() ? ROTATE_MAX_SPLIT_FIVE : ROTATE_MAX;
    }

    private float rotateCurve() {
        return splitFiveStage() ? ROTATE_CURVE_SPLIT_FIVE : ROTATE_CURVE;
    }

    /**
     * 非当前卡片统一的纵深层级。除居中的卡片外，其余封面的「大小与形状」都与紧邻的两张
     * 完全相同，因此计算投影缩放与旋转角时把距离收敛到 1 格：|offset| ≤ 1 时连续过渡
     * （拖动过程中当前卡片平滑地收缩、侧转），|offset| > 1 时不再随距离变小或继续侧倾。
     */
    private float uniformDistance(float distance) {
        return distance < 1f ? distance : 1f;
    }

    /**
     * 透视缩放：scale = perspective / (perspective + z)。非当前卡片统一取第 1 格的量，
     * 所以两侧封面尺寸全部一致；只有居中卡片为 1.0（正向、不缩放）。
     */
    private float perspectiveScale(float distance) {
        return perspective / (perspective + uniformDistance(distance) * depthStep);
    }

    /**
     * rotateY：两侧卡片统一收敛到第 1 格的旋转角（形状一致），居中卡片仍为 0°；
     * 拖动过程中随 |offset| 从 0 连续过渡到该角度。
     */
    private float cardRotation(float offset) {
        float uniform = clamp(offset, -1f, 1f);
        return (float) (-rotateMax() * Math.tanh(uniform * rotateCurve()));
    }
 
    /**
     * 竖向封面流切换歌曲时的「翻页」动态倾斜（绕 X 轴，度）：仅竖向模式生效。
     * 只有「正在交换位置」的那两张卡片朝相反方向翻转、互相咬合（|offset| = 0.5 时最强，
     * 中心与 |offset| ≥ 1 处平滑归零），其余封面保持静态扇形、完全不参与。
     * 倾斜量只由 position 决定，与滑动方向、速度、target 都无关：拖动、甩动、松手吸附
     * 共用同一条连续曲线，因此不会出现「松手瞬间突然拧一下」。
     * 符号与 drawCard 里的 -rotate 属同一套，两者叠加后才是一致的翻页动作。
     * 停在整数位置后自动回到 0。
     */
    private float wheelTilt(float offset) {
        if (!isVertical()) {
            return 0f;
        }
        // 过渡进度：位置处在两个整数之间时 0 < phase < 1。跨过整点时 phase 由 1 回到 0，
        // sin 在两端都是 0，因此整条曲线连续、跨过整点也没有跳变。
        float phase = position - (float) Math.floor(position);
        float envelope = (float) Math.sin(Math.PI * phase);
        if (envelope <= 0.002f) {
            return 0f;
        }
        // 只有正在交换位置的那两张卡片参与：|offset| ≥ 1 完全不倾斜（其余封面保持静态
        // 扇形，不会出现「除中间封面外全都在抖」）；中心处由两侧平滑交接。
        float near = 1f - Math.abs(offset);
        if (near <= 0f) {
            return 0f;
        }
        float side = clamp(offset * 2f, -1f, 1f);
        return -VERTICAL_WHEEL_TILT * envelope * side * near;
    }
 
    /** opacity = max(0, base - |offset| * falloff)：5 张模式用参考实现的 1.1 - 0.12d */
    private float opacityBase() {
        return splitFiveStage() ? OPACITY_BASE_SPLIT_FIVE : OPACITY_BASE;
    }

    private float opacityFalloff() {
        return splitFiveStage() ? OPACITY_FALLOFF_SPLIT_FIVE : OPACITY_FALLOFF;
    }

    /**
     * 低透明度下的压暗滤镜：只乘 RGB、保留位图 alpha，因此卡片仍然不透明，
     * 但亮度与「原本距离渐隐」一致。dim 为 0 时返回 null（不压暗）。
     */
    private LightingColorFilter dimFilter(float dim) {
        int level = Math.round(clamp(dim, 0f, 1f) * 255f);
        if (level <= 0) {
            return null;
        }
        LightingColorFilter filter = dimFilters[level];
        if (filter == null) {
            int channel = 255 - level;
            filter = new LightingColorFilter(
                    (channel << 16) | (channel << 8) | channel, 0);
            dimFilters[level] = filter;
        }
        return filter;
    }

    /** 消失点纵向位置：CSS 为 45%，5 张模式用参考实现的 40% */
    private float originYRatio() {
        return splitFiveStage() ? ORIGIN_Y_RATIO_SPLIT_FIVE : ORIGIN_Y_RATIO;
    }

    /**
     * 反算横屏分栏 5 张模式的卡片边长：让投影后最外侧卡片（第 2 格）的外沿正好落在
     * 舞台左右边缘，同时保证「卡片 + 完整 65% 倒影」能排进舞台高度，两者取小。
     * 间距固定为参考 HTML 的 --cw * 0.58，因此舞台只能靠卡片尺寸来铺满。
     * 两侧卡片尺寸统一取第 1 格的透视缩放（与紧邻的两张同尺寸同形状），链条因此更长，
     * 卡片比“越远越小”时略小一点，5 张仍完整排在舞台内。
     *
     * @param width        舞台宽度
     * @param usableHeight 舞台可用高度
     * @return 卡片边长（像素）
     */
    private float fillSplitFiveCardSize(float width, float usableHeight) {
        float ratio = PERSPECTIVE_RATIO_SPLIT_FIVE;
        float depth = DEPTH_RATIO_SPLIT_FIVE;
        float scaleSide = ratio / (ratio + depth);   // 两侧卡片统一的透视缩放（第 1 格）
        float rotation = (float) Math.toRadians(
                ROTATE_MAX_SPLIT_FIVE * Math.tanh(ROTATE_CURVE_SPLIT_FIVE));
        float halfExtent = scaleSide * (float) Math.abs(Math.cos(rotation)) * 0.5f;
        float extent = NEIGHBOURS_SPLIT_FIVE * GAP_RATIO_SPLIT_FIVE * scaleSide + halfExtent;
        float widthLimit = (width * 0.5f - 4f * density) / extent;
        float blockLimit = (usableHeight - SPLIT_FIVE_BLOCK_MARGIN * density)
                / (1f + REFLECTION_RATIO_SPLIT_FIVE);
        float size = Math.min(width * LAND_CARD_WIDTH_RATIO_SPLIT_FIVE, widthLimit);
        if (size > blockLimit) {
            size = blockLimit;
        }
        float heightLimit = usableHeight * LAND_CARD_HEIGHT_LIMIT_SPLIT_FIVE;
        if (size > heightLimit) {
            size = heightLimit;
        }
        if (size < 1f) {
            size = 1f;
        }
        return size;
    }

    /**
     * 反算间距比例：让投影后最外侧卡片（第 neighbours 格）的外沿正好落在舞台左右边缘。
     * 水平位移同样要乘投影缩放（screenX = offset · gap · scale），因此
     * 两侧卡片尺寸统一、缩放恒为第 1 格的量，所以链条末端 = neighbours · gap · scale(1)
     * + 半个投影卡宽（旋转后的宽度）。
     *
     * @param width      舞台宽度
     * @param neighbours 左右各可见的张数
     * @param minRatio   间距比例的下限
     */
    private float fillGapRatio(int width, int neighbours, float minRatio) {
        if (width <= 0f || cardSize <= 0f || neighbours <= 0) {
            return minRatio;
        }
        float scaleSide = perspectiveScale(1f);    // 两侧卡片统一的透视缩放（第 1 格）
        float rotation = (float) Math.toRadians(rotateMax() * Math.tanh(rotateCurve()));
        float halfExtent = cardSize * scaleSide * (float) Math.abs(Math.cos(rotation)) * 0.5f;
        float target = width * 0.5f - 4f * density;
        float ratio = (target - halfExtent) / scaleSide / cardSize / neighbours;
        if (ratio < minRatio) {
            return minRatio;
        }
        if (ratio > GAP_RATIO_MAX) {
            return GAP_RATIO_MAX;
        }
        return ratio;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        // 卡片之外的背景：纯黑 / 自定义 HEX 颜色 / 跟随当前播放歌曲封面主题色
        canvas.drawRect(0f, 0f, getWidth(), getHeight(), stagePaint);
        if (tracks.isEmpty() || cardSize <= 0f) {
            return;
        }
        if (ios6Style) {
            drawIos6Cards(canvas);
            return;
        }
        int anchor = Math.round(position);
        int flipCard = (integratedMode && flipProgress > 0f)
                ? getSelectedIndex() : -1;
        // 由远及近绘制，保证中间的卡片压在上层；翻转中的卡片最后绘制，始终在最上方。
        for (int step = (int) Math.ceil(drawDistance); step >= 0; step--) {
            int left = anchor - step;
            int right = anchor + step;
            if (left != flipCard) drawCard(canvas, left);
            if (step != 0 && right != flipCard) drawCard(canvas, right);
        }
        if (flipCard >= 0) {
            drawCard(canvas, flipCard);
        }
    }

    /**
     * iOS6 模式：静止时按最近中心卡排序，中心卡压住两侧；分页动画期间目标卡置顶，
     * 整段动画层级不翻转。
     */
    /** iOS6 中相邻卡片的间距。 */
    private float ios6CenterGap() {
        return cardSize * (isVertical() ? 0.60f : 0.82f);
    }

    /** iOS6 两侧卡片的堆叠间距。 */
    private float ios6StackSpacing() {
        return cardSize * (isVertical() ? 0.40f : 0.38f);
    }

    private void drawIos6Cards(Canvas canvas) {
        int front = Math.max(0, Math.min(Math.round(position), tracks.size() - 1));
        int first = (int) Math.floor(position - drawDistance) - 1;
        int last = (int) Math.ceil(position + drawDistance) + 1;
        int count = 0;
        for (int index = first; index <= last && count < ios6DrawOrder.length; index++) {
            if (index >= 0 && index < tracks.size()) {
                ios6DrawOrder[count++] = index;
            }
        }
        // 由远及近绘制：先画距离中心最远的卡，再画相邻侧卡，中心卡最后绘制。
        for (int i = 1; i < count; i++) {
            int current = ios6DrawOrder[i];
            float currentFrontDistance = Math.abs(current - front);
            float currentPositionDistance = Math.abs(current - position);
            int j = i - 1;
            while (j >= 0) {
                int previous = ios6DrawOrder[j];
                float previousFrontDistance = Math.abs(previous - front);
                float previousPositionDistance = Math.abs(previous - position);
                boolean moveBack = previousFrontDistance < currentFrontDistance
                        || (previousFrontDistance == currentFrontDistance
                                && previousPositionDistance < currentPositionDistance);
                if (!moveBack) {
                    break;
                }
                ios6DrawOrder[j + 1] = previous;
                j--;
            }
            ios6DrawOrder[j + 1] = current;
        }
        int flipCard = (integratedMode && flipProgress > 0f)
                ? getSelectedIndex() : front;
        for (int i = 0; i < count; i++) {
            if (ios6DrawOrder[i] != front && ios6DrawOrder[i] != flipCard) {
                drawCard(canvas, ios6DrawOrder[i]);
            }
        }
        // 中心卡最后单独绘制：无论排序是否并列，它都必须覆盖两侧。
        if (front != flipCard) drawCard(canvas, front);
        drawCard(canvas, flipCard);
    }

    private void drawCard(Canvas canvas, int index) {
        if (index < 0 || index >= tracks.size()) {
            return;
        }
        float offset = index - position;
        float distance = Math.abs(offset);
        if (distance > drawDistance) {
            return;
        }

        // ---- 核心 Cover Flow 参数（与 CSS 一一对应） ----
        boolean ios6 = ios6Style;
        boolean vertical = isVertical();
        boolean ios6Vertical = ios6 && vertical;
        float scale;
        float screenX;
        float screenY;
        float rotate;
        float alpha01;
        float dim01;
        if (ios6) {
            float centerGap = ios6CenterGap();
            float stackSpacing = ios6StackSpacing();
            float logicalX;
            if (distance < 1f) {
                logicalX = offset * centerGap;
            } else {
                float sign = offset < 0f ? -1f : 1f;
                logicalX = sign * (centerGap + (distance - 1f) * stackSpacing);
            }
            float depth = distance > 0.5f ? -cardSize * 0.5f : -cardSize * distance;
            float perspective = cardSize * 2.5f;
            scale = perspective / (perspective - depth);
            screenX = ios6Vertical ? centerX : centerX + logicalX * scale;
            screenY = ios6Vertical ? centerY + logicalX * scale : centerY;
            rotate = distance < 0.5f
                    ? -offset * 100f
                    : (offset < 0f ? 50f : -50f);
            alpha01 = 1f;
            dim01 = Math.min(0.5f, distance);
            if (ios6Vertical && distance > 2.2f) {
                alpha01 *= clamp((drawDistance - distance)
                        / (drawDistance - 2.2f), 0f, 1f);
            }
        } else {
            scale = perspectiveScale(distance);
            screenX = vertical
                    ? originX + (centerX - originX) * scale
                    : centerX + offset * gap * scale;
            screenY = vertical
                    ? centerY + offset * gap * scale
                    : originY + (centerY - originY) * scale;
            rotate = cardRotation(offset);
            float opacityScale = opacityFalloff() / CARD_TRANSPARENCY_DEFAULT;
            float referenceAlpha = clamp(opacityBase() - distance * opacityFalloff(), 0f, 1f);
            alpha01 = clamp(opacityBase() - cardTransparency * distance * opacityScale,
                    0f, 1f);
            dim01 = 0f;
            if (alpha01 > referenceAlpha && alpha01 > 0.001f) {
                dim01 = 1f - referenceAlpha / alpha01;
            }
        }
        float half = cardHalf * scale;
        if (screenX + half < -4f * density || screenX - half > getWidth() + 4f * density
                || screenY + half < -4f * density || screenY - half > getHeight() + 4f * density) {
            return;   // 完全位于屏幕之外
        }
        if (!ios6 && distance > maxDistance) {
            alpha01 *= clamp((drawDistance - distance) / EDGE_FADE_SPAN, 0f, 1f);
        }
        int alpha = (int) (alpha01 * 255f);
        if (alpha <= 2) {
            return;
        }
        // 朝向切换过渡：本张卡片当前还差多少才归位（0 = 已经归位，不必额外处理）
        float roll = rollAngleFor(distance);
        if (roll != 0f) {
            // 归位进度 0 ~ 1：起手时最淡、最小，落定时回到正常透明度
            float settled = 1f - Math.abs(roll) / ROLL_ANGLE;
            alpha01 *= ROLL_MIN_ALPHA + (1f - ROLL_MIN_ALPHA) * settled;
            alpha = (int) (alpha01 * 255f);
        }
        // 集成模式：封面与背面的控制面板是同一张卡片的正反面。
        // 进度到一半时卡片正好侧对观众（宽度为 0），正面在那一瞬间完全不可见，
        // 因此这里直接跳过正面，改用硬切换 —— 不会发灰，也不会出现两层叠影。
        float flip = flipAmountFor(index);
        if (flip >= 0.5f) {
            return;
        }
        if (flip > 0f) {
            // 与背面面板的淡入互补：正面在转平前的最后一小段淡出，
            // 面板在转平后的一小段淡入 —— 两面在 90° 附近贴边交接，不会突然跳一下
            float face = (0.5f - flip) / FLIP_FADE;
            if (face < 0f) {
                face = 0f;
            } else if (face > 1f) {
                face = 1f;
            }
            alpha01 *= face;
            alpha = (int) (alpha01 * 255f);
        }

        Track track = tracks.get(index);
        // 「播放时渲染」只对需要联网的曲目（在线搜索加入 / 歌单导入）生效：
        // 本地曲目始终即时加载 —— 拖动中已经缓存好的封面照常绘制（否则滑过再滑回
        // 会突然变成占位图），延迟曲目松手后也不主动解码，等播放时刷新。
        boolean deferHere = defersCover(track);
        Bitmap cover = (deferHere && dragging)
                ? artLoader.getCover(track, false)
                : artLoader.getCover(track);
        if (cover == null) {
            return;
        }
        // 卡片一进入绘制范围就发起解码，而不是等停稳后再补：滑动 / 吸附期间
        // 目标卡片已经可见，解码与动画并行，停稳时封面才不会还是占位图。
        // 非强制请求进的是低优先级队列，松手时还会用 requestCoversAround 把目标
        // 窗口以高优先级提前，避免被拖动过程中划过的卡片挡住。
        if (!deferHere) {
            artLoader.requestCover(track);
        }
        canvas.save();
        // 先按消失点（perspective-origin）做透视缩放，再把卡片中心移到投影后的位置；
        // 旋转中心仍是卡片自身中心（对应 CSS transform-origin: center center）。
        // 竖向封面流把横纵轴整体对调：消失点由「一行」变成「一列」，位移仍放进缩放空间里，
        // 因此纵向排布、向该列收拢的效果与横屏完全镜像。
        if (ios6) {
            canvas.translate(screenX, screenY);
            canvas.scale(scale, scale);
        } else if (vertical) {
            canvas.translate(originX, centerY);
            canvas.scale(scale, scale);
            canvas.translate(centerX - originX, offset * gap);
        } else {
            canvas.translate(centerX, originY);
            canvas.scale(scale, scale);            // 纵深：后退 + 变小（水平位移一并缩放）
            canvas.translate(offset * gap, centerY - originY);
        }

        cardMatrix.reset();
        camera.save();
        // CSS 的 perspective 相当于长焦镜头；而 Skia 相机默认视距仅 576px，
        // 大角度旋转时近边会被夸张放大，这里换算成与 perspective 一致的像素视距
        camera.setLocation(0f, 0f,
                -(ios6 ? cardSize * 2.5f : perspective) / CAMERA_UNIT);
        if (ios6) {
            if (ios6Vertical) {
                // 上方卡片顶部朝上，下方卡片底部朝上；两侧倾斜方向相反。
                // 角度随距离收敛到 18°，中心卡保持 0°。
                float verticalTilt = Math.min(44f, distance * 66f);
                float direction = offset < 0f ? -1f : 1f;
                camera.rotateX(direction * verticalTilt - wheelTilt(offset));
            } else {
                camera.rotateY(rotate);
            }
        } else if (vertical) {
            // 竖向封面流：绕 X 轴侧倾（横屏模式是 rotateY），再叠加切换歌曲时的
            // 「翻页」动态倾斜（wheelTilt），形成两张卡片互相咬合的过渡。
            // 取负号：竖向排布时上下两侧的倾斜方向与横屏左右两侧互为镜像 ——
            // 居中卡上方的封面「封面上方在上、封面下方在下」，居中卡下方的封面
            // 则「封面下方在上、封面上方在下」，两者正好相反。
            camera.rotateX(-rotate - wheelTilt(offset));
        } else {
            camera.rotateY(rotate);
        }
        if (flip > 0f) {
            // 集成模式：绕卡片自身竖直中轴转入背面（旋转中心仍是卡片中心），
            // 与背面控制面板的 90° 起始角互补，形成一次完整的翻转。
            camera.rotateY(-FLIP_ANGLE * flip);
        }
        // 等待解析时的加载动画：只让正中间那张卡片绕自身竖直中轴持续旋转。
        // 叠加在原有 3D 变换之后，因此不改变透明度渐隐、透视缩放与位置。
        boolean loadingHere = loadingAnimating && Math.abs(offset) < 0.1f;
        if (loadingHere) {
            camera.rotateY(-loadingAngle);
        }
        camera.getMatrix(cardMatrix);
        camera.restore();
        canvas.concat(cardMatrix);
        if (flip > 0f) {
            // 翻面中段轻微后退：卡片像被提起来再放平，掩盖逐帧旋转的颗粒感
            float zoom = 1f - FLIP_DEPTH_ZOOM * (float) Math.sin(Math.PI * flip);
            canvas.scale(zoom, zoom);
        }
        if (roll != 0f) {
            // 朝向切换过渡：在屏幕平面内绕卡片自身中心旋转（对应「每张封面都旋转 90°
            // 切换到横屏」），并轻微缩小，落定时回到原尺寸与正向姿态。
            float settled = 1f - Math.abs(roll) / ROLL_ANGLE;
            canvas.rotate(roll);
            float zoom = ROLL_MIN_SCALE + (1f - ROLL_MIN_SCALE) * settled;
            canvas.scale(zoom, zoom);
        }

        if (reflectionEnabled) {
            Bitmap reflection = artLoader.getReflection(track);
            if (reflection != null) {
                // 卡片透明度调到 0% 时，倒影位图本身的 alpha 渐变仍会透出下层卡片。
                // 透明度低于默认值时先在倒影区域垫一层与舞台同色的不透明背景：
                // 倒影亮度保持原样，但重叠处只显示上层倒影，不再互相透视。
                float backdrop = clamp((CARD_TRANSPARENCY_DEFAULT - cardTransparency)
                        / CARD_TRANSPARENCY_DEFAULT, 0f, 1f);
                if (backdrop > 0f) {
                    reflectionBackdropPaint.setColor(stageColor);
                    reflectionBackdropPaint.setAlpha((int) (backdrop * alpha));
                    canvas.drawRect(reflectionRect, reflectionBackdropPaint);
                }
                reflectionPaint.setAlpha(alpha);
                reflectionPaint.setColorFilter(dimFilter(dim01));
                canvas.drawBitmap(reflection, null, reflectionRect, reflectionPaint);
            } else {
                // 倒影尚未烘焙完成时交给后台处理，完成后回调刷新，避免在主线程生成位图。
                // 「播放时渲染」只在手指拖动期间延迟倒影；松手进入吸附动画后就开始烘焙，
                // 不再等到完全停稳，否则快速甩动后要再等一轮动画才看到倒影。
                if (!deferHere || !dragging) {
                    artLoader.requestReflection(track);
                }
            }
        }

        coverPaint.setAlpha(alpha);
        coverPaint.setColorFilter(dimFilter(dim01));
        if (ios6) {
            cardBoardPaint.setAlpha(alpha);
            canvas.drawRoundRect(-cardHalf, -cardHalf, cardHalf, cardHalf,
                    cardCornerRadius, cardCornerRadius, cardBoardPaint);
            // 封面裁进卡片形状内，避免方形封面边角压到相邻卡片的视觉边缘。
            canvas.save();
            canvas.clipPath(cardClipPath);
        }
        // 按 coverRect（卡片边长）绘制：封面位图是固定的 448~640px，而卡片边长随屏幕变化，
        // 若直接按位图原始尺寸绘制，封面会比拉到卡片宽度的倒影窄一圈，看起来「倒影更大」
        canvas.drawBitmap(cover, null, coverRect, coverPaint);
        if (ios6) {
            canvas.restore();
        }
        // 封面信息：歌曲名 / 作者 / 专辑名画在封面底部（跟随卡片一起做 3D 变换）
        if (coverInfoEnabled) {
            LightingColorFilter dim = dimFilter(dim01);
            infoTitlePaint.setColorFilter(dim);
            infoSubPaint.setColorFilter(dim);
            if (ios6) {
                canvas.save();
                canvas.clipPath(cardClipPath);
            }
            drawCoverInfo(canvas, track, alpha);
            if (ios6) {
                canvas.restore();
            }
            infoTitlePaint.setColorFilter(null);
            infoSubPaint.setColorFilter(null);
        }
        if (flip > 0f) {
            // 侧面阴影：越接近侧对观众越暗，让翻转有真实的受光变化（不只是被压扁）
            float facing = (float) Math.cos(Math.PI * flip);
            int shade = (int) (alpha * (FLIP_SHADE_MAX / 255f) * (1f - facing));
            if (shade > 0) {
                flipShadePaint.setColor(0xFF000000);
                flipShadePaint.setAlpha(Math.min(shade, 255));
                canvas.drawRect(-cardHalf, -cardHalf, cardHalf, cardHalf, flipShadePaint);
            }
        }
        // 转到背面（90° ~ 270°）时铺一层深色底板，否则会看到镜像的封面图
        if (loadingHere) {
            float facing = (float) Math.cos(loadingAngle * Math.PI / 180.0);
            if (facing < 0f) {
                loadingBackPaint.setColor(LOADING_BACK_COLOR);
                loadingBackPaint.setAlpha((int) (alpha * (0.6f + 0.4f * -facing)));
                canvas.drawRect(-cardHalf, -cardHalf, cardHalf, cardHalf, loadingBackPaint);
            }
        }
        if (ios6 && !ios6Square) {
            cardBorderPaint.setAlpha((int) (alpha * 0.35f));
            canvas.drawRoundRect(-cardHalf, -cardHalf, cardHalf, cardHalf,
                    cardCornerRadius, cardCornerRadius, cardBorderPaint);
        }
        canvas.restore();
    }

    // ------------------------------------------------------------------ 交互

    // ------------------------------------------------------------------ 封面信息
    /** 把歌曲名 / 作者 · 专辑名画在卡片底部（卡片局部坐标，原点在卡片中心）。 */
    private void drawCoverInfo(Canvas canvas, Track track, int alpha) {
        if (infoScrimShader == null || cardSize <= 0f) {
            return;
        }
        CoverInfo info = coverInfoFor(track);
        if (info.title.length() == 0 && info.subtitle.length() == 0) {
            return;
        }
        infoScrimPaint.setAlpha(alpha);
        canvas.drawRect(infoScrimRect, infoScrimPaint);
        infoTitlePaint.setAlpha(alpha);
        if (info.title.length() > 0) {
            canvas.drawText(info.title, -cardHalf + infoPadX, infoTitleBaseline, infoTitlePaint);
        }
        infoSubPaint.setAlpha((int) (alpha * INFO_SUB_ALPHA));
        if (info.subtitle.length() > 0) {
            canvas.drawText(info.subtitle, -cardHalf + infoPadX, infoSubBaseline, infoSubPaint);
        }
    }
    /** 省略后的两行文字按曲目 id 缓存，避免每帧重新测量文本宽度。 */
    private CoverInfo coverInfoFor(Track track) {
        CoverInfo cached = coverInfoCache.get(Long.valueOf(track.id));
        if (cached != null) {
            return cached;
        }
        CoverInfo info = new CoverInfo(ellipsize(infoTitlePaint, track.title),
                ellipsize(infoSubPaint, coverInfoSubtitle(track)));
        coverInfoCache.put(Long.valueOf(track.id), info);
        return info;
    }
    /** 「作者 · 专辑」；缺一项时只显示存在的那一项，都没有则留空。 */
    private static String coverInfoSubtitle(Track track) {
        String artist = track.artist == null ? "" : track.artist.trim();
        String album = track.hasKnownAlbum() ? track.album.trim() : "";
        if (artist.length() > 0 && album.length() > 0) {
            return artist + " · " + album;
        }
        if (artist.length() > 0) {
            return artist;
        }
        return album;
    }
    /** 超出可用宽度时截断并加省略号（breakText 一次算完，不产生多余对象）。 */
    private String ellipsize(Paint paint, String text) {
        if (text == null) {
            return "";
        }
        String value = text.trim();
        if (value.length() == 0) {
            return "";
        }
        if (paint.measureText(value) <= infoMaxWidth) {
            return value;
        }
        String ellipsis = "…";
        float limit = infoMaxWidth - paint.measureText(ellipsis);
        if (limit <= 0f) {
            return ellipsis;
        }
        int count = paint.breakText(value, true, limit, null);
        if (count < 1) {
            return ellipsis;
        }
        return value.substring(0, count) + ellipsis;
    }
    /** 按卡片边长换算封面信息的字号、内边距、基线与渐隐遮罩。 */
    private void updateCoverInfoMetrics() {
        if (cardSize <= 0f) {
            return;
        }
        infoPadX = cardSize * INFO_PAD_RATIO;
        infoMaxWidth = Math.max(1f, cardSize - 2f * infoPadX);
        float titleSize = Math.max(INFO_TITLE_MIN_PX, cardSize * INFO_TITLE_RATIO);
        float subSize = Math.max(INFO_SUB_MIN_PX, cardSize * INFO_SUB_RATIO);
        infoTitlePaint.setTextSize(titleSize);
        infoTitlePaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        infoTitlePaint.setColor(0xFFFFFFFF);
        infoSubPaint.setTextSize(subSize);
        infoSubPaint.setColor(0xFFFFFFFF);
        float bottom = cardHalf - cardSize * INFO_BOTTOM_RATIO;
        // Paint 没有 getDescent()，字体下沿用底延量 descent() 取
        infoSubBaseline = bottom - infoSubPaint.descent();
        infoTitleBaseline = infoSubBaseline - subSize * INFO_LINE_GAP;
        float scrimTop = cardHalf - cardSize * INFO_SCRIM_RATIO;
        infoScrimRect.set(-cardHalf, scrimTop, cardHalf, cardHalf);
        infoScrimShader = new LinearGradient(0f, scrimTop, 0f, cardHalf,
                new int[]{0x00000000, 0x99000000, 0xE6000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        infoScrimPaint.setShader(infoScrimShader);
    }
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // 设置页返回后即使 Activity 没重建，也在下一次触摸时立即读取最新开关。
        slideFlipEnabled = PlayerPreferences.isIntegratedSlideFlipEnabled(getContext());
        if (tracks.isEmpty() || cardSize <= 0f) {
            return super.onTouchEvent(event);
        }
        if (slideFlipEnabled && integratedMode) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                int pressed = indexAtPoint(event.getX(), event.getY());
                // 从当前中心卡片起手：跟手翻转；从侧边卡片或空白处起手：恢复原来的切歌拖动。
                if (pressed == getSelectedIndex()) {
                    return handleSlideFlip(event);
                }
            } else if (slideFlipTracking) {
                return handleSlideFlip(event);
            }
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                handleDown(event);
                return true;
            case MotionEvent.ACTION_MOVE:
                handleMove(event);
                return true;
            case MotionEvent.ACTION_UP:
                handleUp(event, false);
                return true;
            case MotionEvent.ACTION_CANCEL:
                handleUp(event, true);
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    /** 集成模式：卡片翻转跟随横向手指位移，不再触发切歌拖动。 */
    private boolean handleSlideFlip(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                slideFlipTracking = true;
                slideFlipMoved = false;
                slideFlipDownX = event.getX();
                slideFlipDownY = event.getY();
                slideFlipStartProgress = flipProgress;
                dragging = true;
                dragMoved = false;
                longPressFired = false;
                pressedIndex = indexAtPoint(event.getX(), event.getY());
                removeCallbacks(longPressTask);
                // 保留集成模式原有的长按封面打开设置。
                postDelayed(longPressTask, ViewConfiguration.getLongPressTimeout());
                removeCallbacks(flipTask);
                flipping = false;
                ViewParent parent = getParent();
                if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
                if (flipGestureListener != null) {
                    flipGestureListener.onFlipProgress(flipProgress);
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!slideFlipTracking) return true;
                float dx = event.getX() - slideFlipDownX;
                float dy = event.getY() - slideFlipDownY;
                if (!slideFlipMoved && isVertical()
                        && Math.abs(dy) > Math.abs(dx)
                        && Math.abs(dy) > touchSlop) {
                    // 竖向封面流：上下滑仍然切换卡片，不进入翻转。
                    slideFlipTracking = false;
                    dragging = true;
                    dragMoved = false;
                    downX = slideFlipDownX;
                    downY = slideFlipDownY;
                    dragStartTarget = target;
                    removeCallbacks(longPressTask);
                    handleMove(event);
                    return true;
                }
                if (!slideFlipMoved && Math.abs(dx) > touchSlop) {
                    slideFlipMoved = true;
                    dragMoved = true;
                    removeCallbacks(longPressTask);
                }
                if (slideFlipMoved) {
                    // 正面时左/右滑都翻开，背面时左/右滑都合上。
                    float travel = Math.abs(dx) / Math.max(1f, cardSize);
                    float progress = slideFlipStartProgress <= 0.5f
                            ? slideFlipStartProgress + travel
                            : slideFlipStartProgress - travel;
                    progress = Math.max(0f, Math.min(1f, progress));
                    setFlipProgress(progress);
                    if (flipGestureListener != null) {
                        flipGestureListener.onFlipProgress(progress);
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!slideFlipTracking) return true;
                slideFlipTracking = false;
                dragging = false;
                removeCallbacks(longPressTask);
                if (longPressFired) {
                    return true;
                }
                float target;
                if (!slideFlipMoved) {
                    // 轻点仍保留原来的翻转开合行为。
                    target = flipProgress > 0.5f ? 0f : 1f;
                } else {
                    target = flipProgress >= 0.5f ? 1f : 0f;
                }
                if (flipGestureListener != null) {
                    flipGestureListener.onFlipSettled(target, flipProgress);
                }
                return true;
            default:
                return true;
        }
    }

    private void handleDown(MotionEvent event) {
        removeCallbacks(frameTask);
        settling = false;
        // 新手势开始：静止补齐的「只做一次」标记复位，松手停稳后会重新补一次
        settledCoversFilled = false;
        dragging = true;
        dragMoved = false;
        longPressFired = false;
        removeCallbacks(longPressTask);
        postDelayed(longPressTask, ViewConfiguration.getLongPressTimeout());
        downX = event.getX();
        downY = event.getY();      // 竖向封面流按纵向位移拖动（上下滑动切换歌曲）
        dragStartTarget = target;
        pressedIndex = indexAtPoint(event.getX(), event.getY());
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain();
        }
        velocityTracker.clear();
        velocityTracker.addMovement(event);
        ViewParent parent = getParent();
        if (parent != null) {
            parent.requestDisallowInterceptTouchEvent(true);
        }
    }

    private void handleMove(MotionEvent event) {
        if (!dragging) {
            return;
        }
        if (velocityTracker != null) {
            velocityTracker.addMovement(event);
        }
        // 竖向封面流按纵向位移拖动，标准竖屏与横屏仍按横向位移
        boolean vertical = isVertical();
        float delta = vertical ? (event.getY() - downY) : (event.getX() - downX);
        if (!dragMoved && Math.abs(delta) > touchSlop) {
            dragMoved = true;
            // 已经变成拖动，撤销长按
            removeCallbacks(longPressTask);
        }
        if (!dragMoved) {
            return;
        }
        target = clamp(dragStartTarget - delta / (ios6Style
                        ? ios6CenterGap() * 0.95f : gap),
                0f, tracks.size() - 1f);
        position = target;   // 拖动时完全跟手
        reportSelection();
        invalidate();
    }

    private void handleUp(MotionEvent event, boolean cancelled) {
        if (!dragging) {
            return;
        }
        dragging = false;
        removeCallbacks(longPressTask);
        float velocity = 0f;
        if (velocityTracker != null) {
            velocityTracker.addMovement(event);
            velocityTracker.computeCurrentVelocity(1000);
            velocity = isVertical() ? velocityTracker.getYVelocity() : velocityTracker.getXVelocity();
            velocityTracker.recycle();
            velocityTracker = null;
        }

        if (!cancelled && !dragMoved && !longPressFired && pressedIndex >= 0) {
            // 轻点卡片：非当前卡片→居中；当前卡片→播放（长按已消费时不再当作点击）
            if (pressedIndex == getSelectedIndex()) {
                if (itemClickListener != null) {
                    itemClickListener.onItemClick(pressedIndex);
                }
            } else {
                target = pressedIndex;
            }
            pressedIndex = -1;
            requestCoversAround(Math.round(target), true, false);
            startSettling();
            reportSelection();
            invalidate();
            return;
        }
        pressedIndex = -1;

        if (ios6Style) {
            // iOS6：按松手速度做惯性抛出，减速吸附；速度越高滑得越远。
            float divisor = ios6CenterGap() * 0.95f;
            float indexVelocity = divisor <= 0f ? 0f : -velocity / divisor;
            float projected = target + indexVelocity * 0.22f;
            float base = Math.round(target);
            int next = Math.round(projected);
            int min = Math.max(0, Math.round(base) - 3);
            int max = Math.min(tracks.size() - 1, Math.round(base) + 3);
            if (next < min) {
                next = min;
            } else if (next > max) {
                next = max;
            }
            target = clamp(next, 0f, tracks.size() - 1f);
            requestCoversAround(Math.round(target), true, false);
            startSettling();
            reportSelection();
            invalidate();
            return;
        }

        int steps = 0;
        if (Math.abs(velocity) > MIN_FLING_VELOCITY) {
            steps = Math.round(-velocity / FLING_DIVIDER);
            if (steps > MAX_FLING_STEPS) {
                steps = MAX_FLING_STEPS;
            }
            if (steps < -MAX_FLING_STEPS) {
                steps = -MAX_FLING_STEPS;
            }
        }
        float base = Math.round(target);
        target = clamp(base + steps, 0f, tracks.size() - 1f);
        // 松手时目标已经确定：先以高优先级预取目标窗口，吸附动画期间即可完成解码
        requestCoversAround(Math.round(target), true, false);
        startSettling();
        reportSelection();
        invalidate();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (tracks.isEmpty()) {
            return super.onKeyDown(keyCode, event);
        }
        // 竖向封面流用上、下键切换歌曲；横屏与标准竖屏仍用左、右键
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            setSelectedIndex(getSelectedIndex() - 1);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            setSelectedIndex(getSelectedIndex() + 1);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void startSettling() {
        if (settling) {
            return;
        }
        settling = true;
        postOnAnimation(frameTask);
    }

    /**
     * 设置全局动画速率倍率（0.5 = 慢一半，2.0 = 快一倍，1.0 = 原本速度）。
     *
     * <p>倍率被夹在 0.25 ~ 4.0 之间：过小会让缓动步长趋近 0，帧动画看起来像卡死；
     * 过大则单帧步长被 {@link #SETTLE_FACTOR} 的上限拦住，避免缓动过冲越界。</p>
     */
    public void setAnimationSpeedScale(float scale) {
        if (scale <= 0f) {
            scale = 0.25f;
        }
        if (scale > 4f) {
            scale = 4f;
        }
        animationSpeedScale = scale;
    }

    private final class FrameTask implements Runnable {
        @Override
        public void run() {
            float delta = target - position;
            if (Math.abs(delta) < 0.0005f) {
                position = target;
                settling = false;
                // 完全静止（停在整数下标）：把可见范围的封面补齐一次，避免快速滑动后留占位图
                fillVisibleCovers();
                reportSelection();
                invalidate();
                return;
            }
            // 缓动步长随动画倍率缩放：慢速（0.5x）步长减半、快速（2.0x）步长翻倍；
            // 上限 0.6 保证极端倍率下也不会单帧跨过半程造成过冲
            float step = SETTLE_FACTOR * animationSpeedScale;
            if (step > 0.6f) {
                step = 0.6f;
            }
            position += delta * step;
            invalidate();
            postOnAnimation(this);
        }
    }

    /**
     * 朝向切换过渡时长（毫秒）：随动画倍率缩放，倍率越大时长越短。
     * 下限 40ms：倍率极端时也不会出现零时长（进度计算会失去意义）。
     */
    private long rollDurationMs() {
        return Math.max(40L, (long) (ROLL_DURATION_MS / animationSpeedScale));
    }

    /**
     * 朝向切换过渡：某张卡片当前的旋转角（0 表示已经归位）。
     * 距离中心越远的卡片越晚开始旋转（错峰），形成「封面墙旋转着铺开」的效果。
     * 每张卡片只承担 {@link #ROLL_CARD_SHARE} 的转角，另一半由整面封面墙承担
     * （见 {@link #applyRollFrame}），合起来正好是「每张封面旋转 90°」。
     */
    private float rollAngleFor(float distance) {
        if (!rolling) {
            return 0f;
        }
        float raw = (SystemClock.uptimeMillis() - rollStartTime) / (float) rollDurationMs();
        float delay = Math.min(distance, 4f) / 4f * ROLL_STAGGER;
        float progress = (raw - delay) / (1f - ROLL_STAGGER);
        if (progress <= 0f) {
            return rollStartAngle * ROLL_CARD_SHARE;
        }
        if (progress >= 1f) {
            return 0f;
        }
        return rollStartAngle * ROLL_CARD_SHARE * (1f - easeOutCubic(progress));
    }

    /**
     * 某张卡片当前的翻转进度：只有集成模式下处于选中状态的封面会翻转，
     * 其余卡片恒为 0（保持正面朝观众）。
     */
    private float flipAmountFor(int index) {
        if (!integratedMode || flipProgress <= 0f) {
            return 0f;
        }
        return index == getSelectedIndex() ? flipProgress : 0f;
    }

    /** 翻转动画时长（毫秒）：随动画倍率缩放，倍率越大时长越短。 */
    private long flipDurationMs() {
        return Math.max(40L, (long) (FLIP_DURATION_MS / animationSpeedScale));
    }

    /** 翻转动画的帧驱动：逐帧推进 flipProgress，直到到达目标（0 或 1）。 */
    private final class FlipTask implements Runnable {
        @Override
        public void run() {
            if (!flipping) {
                return;
            }
            float raw = (SystemClock.uptimeMillis() - flipStartTime) / (float) flipDurationMs();
            if (raw >= 1f) {
                flipProgress = flipTarget;
                flipping = false;
                invalidate();
                return;
            }
            // 与背面面板所用 AccelerateDecelerateInterpolator 完全相同的曲线，
            // 封面淡出与面板淡入因此严格互补，中途不会出现发灰的断层
            flipProgress = flipStartProgress + (flipTarget - flipStartProgress) * easeFlip(raw);
            invalidate();
            postOnAnimation(this);
        }
    }

    /** 缓出三次曲线：起步快、收尾慢，旋转落定时有一个自然的「稳一下」。 */
    private static float easeOutCubic(float t) {
        float inverse = 1f - t;
        return 1f - inverse * inverse * inverse;
    }

    /**
     * 朝向切换过渡的帧驱动：每帧刷新「整面封面墙」的旋转 / 缩放 / 透明度，
     * 并触发重绘，让每张卡片各自的归位转角（{@link #rollAngleFor}）同步推进。
     */
    private final class RollTask implements Runnable {
        @Override
        public void run() {
            if (!rolling) {
                return;
            }
            float raw = (SystemClock.uptimeMillis() - rollStartTime) / (float) rollDurationMs();
            if (raw >= 1f) {
                applyRollFrame(1f);
                rolling = false;
                invalidate();
                return;
            }
            applyRollFrame(easeOutCubic(raw));
            invalidate();
            postOnAnimation(this);
        }
    }

    /**
     * 「待启动」过渡的逐帧重试：宽高与 cardSize 都就绪后立即起步。
     *
     * <p>只把起步时机交给 onSizeChanged 是不保险的：若布局回调先于
     * playOrientationRoll 发生，等待标记就永远不会被消费，旋转过渡随之「不生效」。
     * 这里主动逐帧检查几何，直到起步或超时。
     */
    private final class RollRetryTask implements Runnable {
        @Override
        public void run() {
            if (!pendingRoll) {
                return;
            }
            if (getWidth() > 0 && getHeight() > 0 && cardSize > 0f) {
                startPendingRoll();
                return;
            }
            if (SystemClock.uptimeMillis() - pendingRollStart <= ROLL_RETRY_TIMEOUT_MS) {
                postOnAnimation(this);
            }
        }
    }
    private final class CoverLoadedHandler implements CoverArtLoader.OnCoverLoadedListener {
        @Override
        public void onCoverLoaded(Track track) {
            postInvalidateOnAnimation();
            if (coverUpdatedListener != null) {
                coverUpdatedListener.onCoverUpdated(track);
            }
        }
    }

    private void reportSelection() {
        int index = getSelectedIndex();
        if (index < 0 || index == reportedIndex) {
            return;
        }
        reportedIndex = index;
        if (selectedListener != null) {
            selectedListener.onItemSelected(index);
        }
    }

    private int indexAtPoint(float x, float y) {
        if (tracks.isEmpty()) {
            return -1;
        }
        int anchor = Math.round(position);
        int maxStep = ios6Style ? Math.max(neighbourCount, (int) Math.ceil(drawDistance)) : neighbourCount;
        for (int step = 0; step <= maxStep; step++) {
            if (hitTest(anchor - step, x, y)) {
                return anchor - step;
            }
            if (step != 0 && hitTest(anchor + step, x, y)) {
                return anchor + step;
            }
        }
        return -1;
    }

    private boolean hitTest(int index, float x, float y) {
        if (index < 0 || index >= tracks.size()) {
            return false;
        }
        float offset = index - position;
        float distance = Math.abs(offset);
        if (ios6Style) {
            if (distance > drawDistance) {
                return false;
            }
            float centerGap = ios6CenterGap();
            float stackSpacing = ios6StackSpacing();
            float logicalX;
            if (distance < 1f) {
                logicalX = offset * centerGap;
            } else {
                float sign = offset < 0f ? -1f : 1f;
                logicalX = sign * (centerGap + (distance - 1f) * stackSpacing);
            }
            float depth = distance > 0.5f ? -cardSize * 0.5f : -cardSize * distance;
            float perspective = cardSize * 2.5f;
            float scale = perspective / (perspective - depth);
            float half = cardHalf * scale;
            if (isVertical()) {
                float cardCenterY = centerY + logicalX * scale;
                return x >= centerX - half && x <= centerX + half
                        && y >= cardCenterY - half && y <= cardCenterY + half;
            }
            float cardCenterX = centerX + logicalX * scale;
            return x >= cardCenterX - half && x <= cardCenterX + half
                    && y >= centerY - half && y <= centerY + half;
        }
        if (distance > maxDistance) {
            return false;
        }
        // 与 drawCard 完全一致：两侧卡片统一取第 1 格的尺寸，命中框才不会与画面错位
        float scale = perspectiveScale(distance);
        float half = cardHalf * scale;
        // 与 drawCard 一致：水平位置向消失点收拢，中心高度也按同一透视比例收缩
        // 竖向封面流：命中框同样把横纵轴对调，点击位置与画面保持一致
        float cardCenterX = isVertical()
                ? originX + (centerX - originX) * scale
                : centerX + offset * gap * scale;
        float cardCenterY = isVertical()
                ? centerY + offset * gap * scale
                : originY + (centerY - originY) * scale;
        return x >= cardCenterX - half && x <= cardCenterX + half
                && y >= cardCenterY - half && y <= cardCenterY + half;
    }

    /**
     * 长按检测：按下后延时触发。长按封面通知 Activity 打开设置界面
     * （所有界面形态都支持；被消费掉的长按不会再触发「轻点播放」）。
     */
    private final class LongPressTask implements Runnable {
        @Override
        public void run() {
            if (!dragging || dragMoved || pressedIndex < 0
                    || itemLongClickListener == null) {
                return;
            }
            longPressFired = true;
            itemLongClickListener.onItemLongClick(pressedIndex);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(frameTask);
        removeCallbacks(loadingTask);
        removeCallbacks(longPressTask);
        removeCallbacks(flipTask);
        if (artLoader != null) {
            artLoader.shutdown();
        }
    }

    private static float clamp(float value, float min, float max) {
        if (value < min) {
            return min;
        }
        if (value > max) {
            return max;
        }
        return value;
    }

    /**
     * 翻转缓动：0.5 * (1 - cos(πt))，与 Android 的 AccelerateDecelerateInterpolator 完全相同。
     *
     * <p>封面用 {@code flipProgress} 淡出、背面面板用同一条曲线淡入，
     * 两者透明度之和恒为 1，中途不会出现「发灰」的断层，翻转看起来才连续。
     */
    private static float easeFlip(float t) {
        return 0.5f * (1f - (float) Math.cos(Math.PI * t));
    }

    /**
     * 加载动画的帧驱动：每帧让中心封面多转 6°（约 1 秒转大半圈）。
     *
     * <p>角度对 360 取模，长时间等待也不会无限增长；停止时由
     * {@link #stopLoadingAnimation()} 清回调并复位。</p>
     */
    private final class LoadingTask implements Runnable {
        @Override
        public void run() {
            if (!loadingAnimating) {
                return;
            }
            // 按真实时间推进，而不是按帧数：以 90Hz 屏幕的 540°/秒为基准，
            // 60Hz / 120Hz 设备上的旋转速度保持一致。
            long now = android.os.SystemClock.uptimeMillis();
            long delta = now - loadingLastFrameUptime;
            loadingLastFrameUptime = now;
            if (delta < 0L) delta = 0L;
            if (delta > 100L) delta = 100L;
            loadingAngle = (loadingAngle + LOADING_DEGREES_PER_SECOND
                    * animationSpeedScale * delta / 1000f) % 360f;
            invalidate();
            postOnAnimation(this);
        }
    }
}
