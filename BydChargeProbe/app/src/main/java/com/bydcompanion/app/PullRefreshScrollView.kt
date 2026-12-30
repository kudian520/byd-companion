package com.bydcompanion.app

import android.content.Context
import android.graphics.Color
import android.os.Build
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.min

/**
 * 零依赖下拉刷新容器（纯原生 ScrollView，不引入 androidx）。
 * 内容位于顶部时向下拖动超过阈值触发 [onPullRefresh]，刷新结束调用 [finishRefresh] 收起。
 *
 * 注意：顶部空白区域的子 View 往往不消费 DOWN，事件直接由 ScrollView.onTouchEvent 接管，
 * 后续 MOVE 不再经过 onInterceptTouchEvent，因此两条路径都要做下拉判定。
 */
class PullRefreshScrollView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : ScrollView(context, attrs) {

    var onPullRefresh: (() -> Unit)? = null
    /** 设置页只需按钮操作，关闭下拉手势。 */
    var pullEnabled = true
    /** 充电记录 / 历史行程页到底部时加载下一页。 */
    var onLoadMore: (() -> Unit)? = null
    var loadMoreEnabled = false

    private var loadMoreArmed = true
    private var loadMorePosted = false

    /** 一批数据追加完成后重新武装触底监听，允许继续上拉加载下一批。 */
    fun notifyLoadMoreReady() {
        loadMoreArmed = true
        loadMorePosted = false
        if (loadMoreEnabled) checkLoadMore()
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        checkLoadMore()
    }

    private fun checkLoadMore() {
        if (!loadMoreEnabled || onLoadMore == null || !loadMoreArmed || loadMorePosted) return
        val child = getChildAt(0) ?: return
        val maxScroll = (child.bottom - height).coerceAtLeast(0)
        val edge = (32f * context.resources.displayMetrics.density).toInt()
        // 距底部 32dp 内触发；内容不足一屏时立即补下一批，避免无法上拉
        if (scrollY >= maxScroll - edge || maxScroll <= 0) {
            loadMorePosted = true
            post {
                loadMorePosted = false
                if (loadMoreEnabled && loadMoreArmed) {
                    loadMoreArmed = false
                    onLoadMore?.invoke()
                }
            }
        }
    }

    private val accent = Color.rgb(0, 122, 255)
    private val touchSlop = 10f * context.resources.displayMetrics.density
    private val threshold = (56f * context.resources.displayMetrics.density).toInt()
    private val maxPull = (96f * context.resources.displayMetrics.density).toInt()

    private val arrow = TextView(context).apply {
        text = "↓"
        textSize = 17f
        setTextColor(accent)
        setPadding(0, 0, (8f * context.resources.displayMetrics.density).toInt(), 0)
    }
    private val spinner = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
        isIndeterminate = true
        visibility = View.GONE
        if (Build.VERSION.SDK_INT >= 21) {
            indeterminateTintList = android.content.res.ColorStateList.valueOf(accent)
        }
    }
    private val hint = TextView(context).apply {
        textSize = 12.5f
        setTextColor(accent)
    }
    private val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        visibility = View.GONE
        val pd = (12f * context.resources.displayMetrics.density).toInt()
        setPadding(0, pd, 0, pd)
        addView(arrow)
        addView(spinner)
        addView(hint)
    }
    private val inner = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(header, LinearLayout.LayoutParams(MATCH_PARENT, 0))
    }

    private var startY = 0f
    private var pulling = false
    private var canIntercept = false
    private var refreshing = false
    private var pull = 0

    init {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        addView(inner, LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    fun setContent(v: View) {
        inner.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /** 网络任务全部结束后由界面调用，收起刷新头。 */
    fun finishRefresh() {
        refreshing = false
        pulling = false
        pull = 0
        applyHeader(0)
    }

    private fun startRefresh() {
        refreshing = true
        pull = threshold
        applyHeader(threshold)
        onPullRefresh?.invoke()
    }

    private fun applyHeader(h: Int) {
        header.visibility = if (h > 0) View.VISIBLE else View.GONE
        header.layoutParams.height = h
        header.requestLayout()
        arrow.visibility = if (refreshing) View.GONE else View.VISIBLE
        spinner.visibility = if (refreshing) View.VISIBLE else View.GONE
        hint.text = when {
            refreshing -> "正在刷新…"
            h >= threshold -> "松开即刷新"
            else -> "下拉刷新"
        }
    }

    private fun beginPull(y: Float) {
        startY = y
        pulling = false
        canIntercept = pullEnabled && scrollY <= 0 && !refreshing
    }

    private fun shouldStartPull(y: Float): Boolean =
        pullEnabled && canIntercept && !refreshing && scrollY <= 0 && y - startY > touchSlop

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> beginPull(ev.y)
            MotionEvent.ACTION_MOVE -> {
                if (shouldStartPull(ev.y)) {
                    pulling = true
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> beginPull(ev.y)
            MotionEvent.ACTION_MOVE -> {
                if (!pulling && shouldStartPull(ev.y)) pulling = true
                if (pulling) {
                    pull = min(maxOf(0, ((ev.y - startY) * 0.5f).toInt()), maxPull)
                    applyHeader(pull)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (pulling) {
                    pulling = false
                    if (ev.actionMasked == MotionEvent.ACTION_UP && pull >= threshold) {
                        startRefresh()
                    } else {
                        pull = 0
                        applyHeader(0)
                    }
                    return true
                }
            }
        }
        return super.onTouchEvent(ev)
    }
}
