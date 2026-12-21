// 底部标签导航 —— 浮在内容上的玻璃胶囊 + 选中标签的滑动指示块。
//
// 形态是「浮在内容上的玻璃胶囊 + 选中的标签有一块会滑过去的指示块」，
// 这里用 [LiquidGlass] 做同样的形状：胶囊、玻璃底、选中块用弹簧从旧标签滑到新标签。
// 它不负责内容，只负责切路由 —— 选中状态由 [AppViewModel.route] 反推，所以从侧栏、
// 顶栏搜索图标、返回键切换页面时，底栏的高亮自己会对上，不用各处再通知一遍。

package com.netease.lite.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netease.lite.AppViewModel
import com.netease.lite.Route
import com.netease.lite.ui.glass.GlassBackdrop
import com.netease.lite.ui.glass.LiquidGlass

/** 底栏的一个标签。[match] 判断当前路由算不算停在这个标签上。 */
private class GlassTab(
    val label: String,
    val icon: ImageVector,
    val route: Route,
    val match: (Route) -> Boolean,
)

private val GLASS_TABS = listOf(
    // Startup 在已登录状态下画的就是每日推荐，所以它也算「每日」这一格。
    GlassTab("每日", Icons.Radio, Route.Daily) { it is Route.Daily || it is Route.Startup },
    GlassTab("推荐", Icons.Album, Route.Recommend) { it is Route.Recommend },
    GlassTab("搜索", Icons.Search, Route.Search) { it is Route.Search },
    // 最后一格是「我的」：设置页现在从「我的」里进，高亮也留在这一格。
    GlassTab("我的", Icons.Artist, Route.Mine) { it is Route.Mine || it is Route.Settings },
)

/**
 * 底部标签导航条。浮在页面内容之上，四个标签：每日 / 推荐 / 搜索 / 我的。
 *
 * 迷你岛展开时是四格（每日 / 推荐 / 搜索 / 我的），均匀铺满；
 * 迷你岛向下滑收起后才会多出中间那一格「正在播放 / 已暂停」按钮
 * （小封面 + 状态字，字变强调色；选中指示块仍留在当前页面那格）；
 * 在标签栏任意位置向上滑会把岛拉回原位（[onExpandIsland]），点它进整页播放器。
 *
 * 不在这些顶层页面上时（歌单、专辑、评论……）没有选中项，指示块会藏起来；
 * 此时点任意标签一样能切过去。
 *
 * @param backdrop 页面内容的捕获层；为 null（液体玻璃关了，或系统低于 Android 12）
 *   时 [LiquidGlass] 自己退化成半透明底 + 高光边，形状一致。
 * @param islandCollapsed 迷你岛是否已收起成这一格（由 AppShell 持有）。
 * @param onExpandIsland 在这一格上向上滑时回调，把岛展开回标签栏上方。
 */
@Composable
fun FloatingTabBar(
    vm: AppViewModel,
    backdrop: GlassBackdrop?,
    modifier: Modifier = Modifier,
    islandCollapsed: Boolean = false,
    onExpandIsland: () -> Unit = {},
) {
    val s = skin
    val density = LocalDensity.current
    val hasPlayer = vm.player.currentSong != null
    // 只有岛收起之后，中间那一格「正在播放」按钮才出现（五格）；
    // 岛展开时标签栏就是四格，四个标签均匀铺满。
    val showCenterSlot = hasPlayer && islandCollapsed
    val slots: List<GlassTab?> = if (showCenterSlot) {
        listOf(GLASS_TABS[0], GLASS_TABS[1], null, GLASS_TABS[2], GLASS_TABS[3])
    } else {
        GLASS_TABS
    }
    val selectedIndex = slots.indexOfFirst { it?.match(vm.route) == true }
    // 选中的指示块始终留在当前页面那一格 —— 岛收起、中间多出「正在播放」格时，
    // 指示块也不跟着跑到中间去（用户明确要求）。
    val highlightIndex = selectedIndex

    // 选中指示块的位置（格下标，可以带小数 = 动画中）。选中项变了就用弹簧滑过去。
    val indicator = remember { Animatable(selectedIndex.coerceAtLeast(0).toFloat()) }
    LaunchedEffect(highlightIndex) {
        if (highlightIndex >= 0) {
            indicator.animateTo(
                targetValue = highlightIndex.toFloat(),
                animationSpec = spring(stiffness = 800f, dampingRatio = 0.85f),
            )
        }
    }

    // 岛收起时，在整条标签栏上监听「上滑」把岛拉回来 —— 只挂在中间那一格上的话，
    // 手指稍微滑偏就抓不到，用户会觉得「老是滑不上去」。这里整条都吃这个手势，
    // 中间那格的点击照旧由它自己的 clickable 处理（未发生拖动时不会被这里消费）。
    val swiping = with(LocalDensity.current) { 20.dp.toPx() }
    val expandModifier = if (showCenterSlot) {
        Modifier.pointerInput(Unit) {
            var total = 0f
            detectVerticalDragGestures(
                onDragStart = { total = 0f },
                onDragEnd = { if (total < -swiping) onExpandIsland() },
            ) { change, dragAmount ->
                total += dragAmount
                change.consume()
            }
        }
    } else {
        Modifier
    }

    // 每一格的宽度（px）。指示块本身是空 Box，宽度和位移都按这个值算。
    var tabWidthPx by remember { mutableFloatStateOf(0f) }

    LiquidGlass(
        backdrop = backdrop,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 6.dp),
        shape = RoundedCornerShape(percent = 50),
        containerColor = s.bg1.copy(alpha = if (s.dark) 0.55f else 0.62f),
        edgeColor = Color.White.copy(alpha = if (s.dark) 0.30f else 0.62f),
        saturation = 1.35f,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .onSizeChanged {
                    // 4dp 的内边距在 onSizeChanged 之后才扣掉，所以这里自己从宽里减 8dp。
                    tabWidthPx = (it.width - with(density) { 8.dp.toPx() }) / slots.size
                }
                .then(expandModifier)
                .padding(4.dp),
        ) {
            // 选中指示块：一块 accentSoft 的小胶囊，在标签底下。
            if (highlightIndex >= 0 && tabWidthPx > 0f) {
                Box(
                    Modifier
                        .graphicsLayer { translationX = indicator.value * tabWidthPx }
                        .width(with(density) { tabWidthPx.toDp() })
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(percent = 50))
                        .background(s.accentSoft),
                )
            }
            Row(Modifier.fillMaxSize()) {
                slots.forEachIndexed { index, tab ->
                    if (tab == null) {
                        // 中间那格：有歌在放时的「正在播放」按钮；岛收起后它就是岛。
                        NowPlayingTabSlot(
                            vm = vm,
                            collapsed = islandCollapsed,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    } else {
                        val on = index == selectedIndex
                        // 按下时缩一点（按下时缩一点）。
                        val interaction = remember { MutableInteractionSource() }
                        val pressed by interaction.collectIsPressedAsState()
                        val scale by animateFloatAsState(if (pressed) 0.9f else 1f, label = "tabScale")
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                }
                                // 这里必须给 indication = null：MaterialTheme 的 ripple
                                // 默认取 LocalContentColor，而本项目没给这层赋值 → 默认是黑，
                                // 点一下整格就闪一块黑（用户反馈的「黑块」）。页签
                                // 同样不用 ripple，改用按压缩放做反馈。
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                    role = Role.Tab,
                                ) { vm.go(tab.route) }
                                .semantics { selected = on },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                                tint = if (on) s.accent else s.text2,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                tab.label,
                                color = if (on) s.accent else s.text2,
                                fontSize = 10.sp,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 标签栏中间的「正在播放」按钮 —— 迷你岛收起后就变成它。
 *
 * 显示正在播放歌曲的小封面（22dp 圆形）和状态字（播放中 / 已暂停）。
 * - 点一下：进整页「正在播放」；
 * - 向上滑：由整条标签栏的共用监听处理（见 FloatingTabBar 的 expandModifier）。
 */
@Composable
private fun NowPlayingTabSlot(
    vm: AppViewModel,
    collapsed: Boolean,
    modifier: Modifier = Modifier,
) {
    val s = skin
    val song = vm.player.currentSong ?: return
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f, label = "npTabScale")
    Column(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
            ) { vm.go(Route.NowPlaying) },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Cover(song.cover, 22.dp, 11.dp)
        Spacer(Modifier.height(2.dp))
        Text(
            if (vm.player.isPlaying) "播放中" else "已暂停",
            color = if (collapsed) s.accent else s.text2,
            fontSize = 10.sp,
            fontWeight = if (collapsed) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
