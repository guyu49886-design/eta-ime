package com.eta.ime.ui.panels

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.eta.ime.keyboard.Palette

/**
 * 独立面板的通用骨架。
 *
 * 几何照抄小布输入法 `com.oplus.keyboard` 的 `res/layout/lib_input_clip_board_view.xml`：
 * 顶部 56dp 功能头（返回 / 标题 / 右侧状态）→ 中间竖向滚动列表 → 底部 40dp 操作条。
 * 面板 [root] 是 match_parent，铺满整个键盘区，不再和候选栏共用那一条 50dp。
 *
 * 不用 AndroidX：列表是 ScrollView + LinearLayout，滚动与点击互不抢手势
 * （旧实现把条目塞进 HorizontalScrollView，横向一滑就 ACTION_CANCEL，点击永远不触发）。
 */
class PanelScaffold(
    val ctx: Context,
    val palette: Palette,
    title: String,
    onClose: () -> Unit,
) {

    /** 面板根：铺满键盘区，不透明底，盖住下面的键盘 */
    val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
        setBackgroundColor(palette.bg)
        isClickable = true
        isFocusable = true
    }

    /** 标题栏：56dp 高，左返回 + 标题 + 右状态 */
    val head = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            ctx.px(PanelMetrics.HEADER)
        )
        setPadding(ctx.px(8f), 0, ctx.px(PanelMetrics.SIDE), 0)
    }

    /** 右侧状态文字（条数 / 提示） */
    val status = TextView(ctx).apply {
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(palette.textMuted)
        gravity = Gravity.CENTER_VERTICAL
    }

    /** 内容区：竖向滚动，列表都加在 [list] 里 */
    val scroll = ScrollView(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0, 1f
        )
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        clipToPadding = false
    }

    /** 列表容器：左右 16dp，顶部 4dp */
    val list = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(
            ctx.px(PanelMetrics.SIDE), ctx.px(4f),
            ctx.px(PanelMetrics.SIDE), ctx.px(12f)
        )
    }

    /** 底部操作条：40dp，默认隐藏，用 [addFootButton] 填 */
    val foot = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            ctx.px(PanelMetrics.FOOTER)
        )
        visibility = View.GONE
    }

    init {
        val back = TextView(ctx).apply {
            text = "\u2039"
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 26f)
            setTextColor(palette.text)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ctx.px(44f), ctx.px(44f))
            isClickable = true
            setOnClickListener { onClose() }
        }
        val titleView = TextView(ctx).apply {
            text = title
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(palette.text)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(ctx.px(6f), 0, 0, 0)
        }
        head.addView(back)
        head.addView(titleView)
        head.addView(status)

        scroll.addView(list, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        root.addView(head)
        root.addView(scroll)
        root.addView(foot)
    }

    fun add(item: View) = list.addView(item)

    fun clearList() = list.removeAllViews()

    /** 设置右侧状态文字；空串则隐藏 */
    fun setStatus(text: String) {
        status.text = text
        status.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }

    /** 底部加一个等宽按钮（小布的两个按钮各占一半） */
    fun addFootButton(text: String, color: Int = palette.text, onClick: () -> Unit) {
        foot.visibility = View.VISIBLE
        val tv = TextView(ctx).apply {
            this.text = text
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(color)
            gravity = Gravity.CENTER
            isClickable = true
            background = clickable(android.graphics.Color.TRANSPARENT, 0f, rippleColor())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener { onClick() }
        }
        foot.addView(tv)
    }

    fun footDivider() {
        foot.visibility = View.VISIBLE
        foot.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ctx.px(1f), ctx.px(20f)).also {
                it.gravity = Gravity.CENTER_VERTICAL
            }
            setBackgroundColor(if (palette.dark) 0x1FFFFFFF else 0x1F000000)
        })
    }

    fun rippleColor(): Int = if (palette.dark) 0x33FFFFFF else 0x1F000000

    /** 一张卡片：12dp 圆角、6dp 下间距、可点。返回内部竖排容器供调用方填内容 */
    fun card(onClick: (() -> Unit)? = null, onLongClick: (() -> Unit)? = null): LinearLayout {
        val c = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = clickable(
                if (palette.dark) 0xFF333436.toInt() else 0xFFFFFFFF.toInt(),
                ctx.px(PanelMetrics.CARD_RADIUS).toFloat(),
                rippleColor()
            )
            setPadding(ctx.px(14f), ctx.px(10f), ctx.px(14f), ctx.px(10f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).also { it.bottomMargin = ctx.px(PanelMetrics.CARD_GAP) }
        }
        if (onClick != null) {
            c.isClickable = true
            c.setOnClickListener { onClick() }
        }
        if (onLongClick != null) {
            c.isLongClickable = true
            c.setOnLongClickListener { onLongClick(); true }
        }
        return c
    }

    /** 卡片主文本 */
    fun cardTitle(text: String, maxLines: Int = 2): TextView = TextView(ctx).apply {
        this.text = text
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
        setTextColor(palette.text)
        this.maxLines = maxLines
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    /** 卡片副文本（来源应用 / 时间），弱化一级 */
    fun cardSub(text: String): TextView = TextView(ctx).apply {
        this.text = text
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(palette.textMuted)
        setPadding(0, ctx.px(3f), 0, 0)
    }

    /** 空态：居中一块提示 + 可选动作 */
    fun empty(text: String, actionText: String? = null, onAction: (() -> Unit)? = null) {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, ctx.px(28f), 0, ctx.px(28f))
        }
        box.addView(TextView(ctx).apply {
            this.text = text
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(palette.textMuted)
            gravity = Gravity.CENTER
        })
        if (actionText != null && onAction != null) {
            box.addView(TextView(ctx).apply {
                this.text = actionText
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(palette.accent)
                gravity = Gravity.CENTER
                setPadding(0, ctx.px(10f), 0, 0)
                isClickable = true
                setOnClickListener { onAction() }
            })
        }
        list.addView(box)
    }
}

/** 面板几何：全部取自小布输入法，单位 dp。 */
object PanelMetrics {
    const val HEADER = 56f        // guideline = 56dp
    const val FOOTER = 40f        // fl_func_layout height = dp_40
    const val CARD_RADIUS = 12f   // cardCornerRadius = dp_12
    const val CARD_GAP = 6f       // layout_marginBottom = dp_6
    const val SIDE = 16f          // layout_marginHorizontal = dp_16
    const val ICON = 24f          // item_tool_in_toolbar = dp_24
}

/** dp → px，四舍五入 */
fun Context.px(dp: Float): Int = (dp * resources.displayMetrics.density + 0.5f).toInt()

/** 纯色圆角底 */
fun solid(color: Int, radiusPx: Float): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = radiusPx
    setColor(color)
}

/** 圆角 + 水波纹（零资源依赖） */
fun clickable(color: Int, radiusPx: Float, rippleColor: Int): RippleDrawable =
    RippleDrawable(ColorStateList.valueOf(rippleColor), solid(color, radiusPx), null)
