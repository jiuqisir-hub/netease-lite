// 液体玻璃：背景捕获层。
//
// shader 与结构参考 Kyant0/AndroidLiquidGlass（Apache-2.0）；捕获管线思路
// 来自 compose-miuix-ui 的 miuix-blur 模块（同样 Apache-2.0）。
// 这里是**重新实现**的一版，没有引入 miuix
// 依赖 —— 内置 miuix-blur 0.9.x 的 class 元数据要求 Kotlin 2.3+，而本项目的
// Kotlin 版本由 AGP 9 内置（2.2.x），拉进来会直接读不了元数据。
//
// 管线三段：
//   1. [Modifier.captureGlassBackdrop] 把页面内容录进一张 GraphicsLayer；
//   2. [LiquidGlass] 在自己的尺寸上再录一块（从那张层里按坐标裁出这一块）；
//   3. 给这块图打 RenderEffect（饱和度 → 模糊 → 折射 shader），裁成圆角画出来，
//      再叠半透明底色与边缘高光。
//
// 效果受系统版本限制：RenderEffect 要 Android 12（API 31），折射 shader 要
// Android 13（API 33）。低版本自动退回「半透明底色 + 描边」，不闪退、不黑块。

package com.netease.lite.ui.glass

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.toIntSize

/** 能否用 RenderEffect（模糊 + 折射都建在它上面）。Android 12 / API 31 起。 */
val glassRenderEffectSupported: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** 折射要 runtime shader，Android 13 / API 33 起。低版本只有模糊，没有「液体」那种弯折感。 */
val glassRefractionSupported: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

/**
 * 一张**已经录好页面内容**的图层。玻璃块从里面按坐标取自己下面那一块。
 *
 * 用 [rememberGlassBackdrop] 建，用 [captureGlassBackdrop] 把内容录进去。
 */
@Stable
class GlassBackdrop internal constructor(val layer: GraphicsLayer) {

    /** 被捕获的那个容器的坐标，用来算「玻璃块在这张层里的位置」。 */
    internal var coordinates: LayoutCoordinates? by mutableStateOf(null)

    /**
     * 内容代次：每把页面内容重录一次就 +1。
     *
     * 玻璃块和捕获层是兄弟节点 —— 页面滚动时 Compose 的绘制失效只冒到最近的图层，
     * 不会跨分支通知玻璃那一支，玻璃里就会一直冻着旧画面。玻璃在 draw 里读一下
     * 这个数，快照观察就会在内容变化时把它那一层标脏，下一帧重新取图。
     */
    internal var generation: Int by mutableIntStateOf(0)
}

/**
 * 建一张背景捕获层。[enabled] 传设置里的开关。
 *
 * 返回 null 表示这台设备/这个开关下不启用玻璃 —— 调用方拿到 null 就走纯色兜底，
 * 不要在调用方再判版本。
 */
@Composable
fun rememberGlassBackdrop(enabled: Boolean): GlassBackdrop? {
    if (!enabled || !glassRenderEffectSupported) return null
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdrop(layer) }
}

/**
 * 把这一层容器的内容录进 [backdrop]。
 *
 * 放在「页面内容」那一层（外壳里 `AnimatedContent` 的那条 modifier 链上），玻璃块则是
 * 它的兄弟节点、盖在上面 —— 顺序必须是「先录、后画」，玻璃块才能取到压在自己底下的那一块。
 * 内容下面要先有一层不透明底（外壳里 `.background(skin.bg0)`），否则空白处录下来是透明的。
 */
fun Modifier.captureGlassBackdrop(backdrop: GlassBackdrop?): Modifier =
    if (backdrop == null) this else this then GlassCaptureElement(backdrop)

private class GlassCaptureElement(
    val backdrop: GlassBackdrop,
) : ModifierNodeElement<GlassCaptureNode>() {

    override fun create(): GlassCaptureNode = GlassCaptureNode(backdrop)

    override fun update(node: GlassCaptureNode) {
        node.backdrop = backdrop
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "captureGlassBackdrop"
        properties["backdrop"] = backdrop
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GlassCaptureElement) return false
        return backdrop === other.backdrop
    }

    override fun hashCode(): Int = System.identityHashCode(backdrop)
}

private class GlassCaptureNode(
    var backdrop: GlassBackdrop,
) : Modifier.Node(),
    DrawModifierNode,
    GlobalPositionAwareModifierNode {

    override fun ContentDrawScope.draw() {
        // 先照常画到屏幕上，再把同一份内容录进层里。
        drawContent()
        val outer = this
        backdrop.layer.record(size.toIntSize()) {
            outer.drawContent()
        }
        // 录完把代次推一格：读这个值的玻璃块会被标脏，下一帧才会来取新内容。
        backdrop.generation++
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (coordinates.isAttached) backdrop.coordinates = coordinates
    }

    override fun onDetach() {
        backdrop.coordinates = null
    }
}
