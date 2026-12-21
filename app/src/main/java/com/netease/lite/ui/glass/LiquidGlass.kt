// 液体玻璃：一块可以直接用的「玻璃」容器。
//
// 用法（参考 AppShell）：
//
//   val backdrop = rememberGlassBackdrop(vm.liquidGlass)
//   Box(Modifier.fillMaxSize()) {
//       AnimatedContent(Modifier.fillMaxSize().captureGlassBackdrop(backdrop), ...) { ... }
//       MiniPlayer(vm, backdrop, Modifier.align(Alignment.BottomCenter))
//   }
//
// 绘制顺序：脚下那层内容 → 提饱和 → 模糊 → 折射
// → 半透明底 → 自己的内容 → 边缘高光。几何量都在这里现算（圆角半径从 Shape 取），
// 不依赖 miuix。
//
// 背景层的位置换算和 miuix 的 LayerBackdrop 是同一套：玻璃节点从「页面内容层」里
// 按自身坐标取一块，四周多录一圈 padding，折射采样才不会越出图层。

package com.netease.lite.ui.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * 底部迷你播放条占用的高度（含条两侧与底部留白）。
 *
 * 玻璃条是**盖在内容上**的 —— 内容不铺到条下面，玻璃底下就没有东西可以透出来。
 * 代价是列表最后一行会被条压住，所以外壳通过这个值告诉各页「底部要留多少空」。
 * 默认 0：不在外壳里没有这个约定。
 */
val LocalGlassBarInset = staticCompositionLocalOf { 0.dp }

/**
 * 液体玻璃容器：把 [backdrop] 中压在自己下面的那块内容模糊、折射，再叠半透明底色，
 * [content] 画在最上层。
 *
 * [backdrop] 为 null（开关关了，或系统低于 Android 12 拿不到 RenderEffect）时退化为
 * 「半透明底 + 高光边」，圆角仍按 [shape] 裁切，不会出现黑块。
 *
 * @param containerColor 叠在玻璃上的半透明底色。深色皮肤用黑、浅色皮肤用白，
 *   透明度 0.35–0.55 之间最像「玻璃」；再浓就把下面的折射全盖住了。
 * @param blurDp 模糊半径。
 * @param refractionDp 折射带宽度与最大位移。0 = 只模糊不弯折。
 * @param dispersion 色散强度（0 关）。>0 走 7 次采样的彩色 shader，非必要不开。
 * @param saturation 玻璃下那层的饱和度，参考值是 1.5；1 = 不变。
 * @param edgeColor 边缘高光色。
 */
@Composable
fun LiquidGlass(
    backdrop: GlassBackdrop?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    containerColor: Color = Color(0x66FFFFFF),
    blurDp: Dp = 4.dp,
    refractionDp: Dp = 24.dp,
    dispersion: Float = 0f,
    saturation: Float = 1.25f,
    edgeColor: Color = Color.White.copy(alpha = 0.35f),
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier.then(
            LiquidGlassElement(
                backdrop = backdrop,
                shape = shape,
                containerColor = containerColor,
                blurDp = blurDp,
                refractionDp = refractionDp,
                dispersion = dispersion,
                saturation = saturation,
                edgeColor = edgeColor,
            ),
        ),
        content = content,
    )
}

private class LiquidGlassElement(
    val backdrop: GlassBackdrop?,
    val shape: Shape,
    val containerColor: Color,
    val blurDp: Dp,
    val refractionDp: Dp,
    val dispersion: Float,
    val saturation: Float,
    val edgeColor: Color,
) : ModifierNodeElement<LiquidGlassNode>() {

    override fun create(): LiquidGlassNode = LiquidGlassNode(
        backdrop, shape, containerColor, blurDp, refractionDp, dispersion, saturation, edgeColor,
    )

    override fun update(node: LiquidGlassNode) {
        node.backdrop = backdrop
        node.shape = shape
        node.containerColor = containerColor
        node.blurDp = blurDp
        node.refractionDp = refractionDp
        node.dispersion = dispersion
        node.saturation = saturation
        node.edgeColor = edgeColor
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "liquidGlass"
        properties["backdrop"] = backdrop
        properties["shape"] = shape
        properties["containerColor"] = containerColor
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LiquidGlassElement) return false
        return backdrop === other.backdrop &&
            shape == other.shape &&
            containerColor == other.containerColor &&
            blurDp == other.blurDp &&
            refractionDp == other.refractionDp &&
            dispersion == other.dispersion &&
            saturation == other.saturation &&
            edgeColor == other.edgeColor
    }

    override fun hashCode(): Int {
        var result = backdrop?.hashCode() ?: 0
        result = 31 * result + shape.hashCode()
        result = 31 * result + containerColor.hashCode()
        result = 31 * result + blurDp.hashCode()
        result = 31 * result + refractionDp.hashCode()
        result = 31 * result + dispersion.hashCode()
        result = 31 * result + saturation.hashCode()
        result = 31 * result + edgeColor.hashCode()
        return result
    }
}

private class LiquidGlassNode(
    var backdrop: GlassBackdrop?,
    var shape: Shape,
    var containerColor: Color,
    var blurDp: Dp,
    var refractionDp: Dp,
    var dispersion: Float,
    var saturation: Float,
    var edgeColor: Color,
) : Modifier.Node(),
    DrawModifierNode,
    GlobalPositionAwareModifierNode {

    /** 自己这一块（带 padding）的录制层。 */
    private var layer: GraphicsLayer? = null
    private var coordinates: LayoutCoordinates? = null

    /** 上一次建出来的 effect 和它的参数；参数没变就别每帧重建 shader。 */
    private var cachedSpec: GlassSpec? = null
    private var cachedEffect: RenderEffect? = null

    /** 这个节点自己的 shader 缓存 —— 不能和别的玻璃块共用（uniform 会互相覆盖）。 */
    private var shaderCache: GlassShaderCache? = null

    private val shapePath = Path()

    override fun onAttach() {
        layer = requireGraphicsContext().createGraphicsLayer()
    }

    override fun onDetach() {
        layer?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
        layer = null
        coordinates = null
        cachedSpec = null
        cachedEffect = null
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
    }

    override fun ContentDrawScope.draw() {
        val glass = layer
        val bd = backdrop
        val mine = coordinates
        val bdCoords = bd?.coordinates
        if (glass == null || bd == null || mine == null || bdCoords == null ||
            !mine.isAttached || !bdCoords.isAttached
        ) {
            drawFlat()
            return
        }

        // 玻璃块在「页面内容层」里的位置。捕获层和玻璃是兄弟关系，坐标都在同一个
        // 根上，localPositionOf 能把嵌套的 transform 也算进去。
        val offset = try {
            bdCoords.localPositionOf(mine, Offset.Zero)
        } catch (_: Exception) {
            // 两边还没挂到同一棵树上（或正在被移除）时会抛。宁可退成平底也不崩。
            drawFlat()
            return
        }

        // 读一下内容代次：页面滚动会把它 +1，快照观察据此把玻璃的重绘接上
        // （兄弟节点之间不会互相冒失效，见 GlassBackdrop.generation）。
        @Suppress("UNUSED_VARIABLE")
        val contentGeneration = bd.generation

        val refractionPx = if (glassRefractionSupported) refractionDp.toPx() else 0f
        val blurPx = if (glassRenderEffectSupported) blurDp.toPx() else 0f
        // padding 只服务折射：shader 会往玻璃边缘外侧多采样 refractionAmount 那么远。
        val paddingPx = refractionPx

        val layerWidth = (size.width + paddingPx * 2f).roundToInt().coerceAtLeast(1)
        val layerHeight = (size.height + paddingPx * 2f).roundToInt().coerceAtLeast(1)

        val radii = cornerRadiiOf(shape, size, layoutDirection, this)
        val spec = GlassSpec(
            width = layerWidth,
            height = layerHeight,
            padding = paddingPx,
            blur = blurPx,
            refraction = refractionPx,
            dispersion = dispersion,
            saturation = saturation,
            radii = radii,
        )
        if (spec != cachedSpec) {
            cachedSpec = spec
            if (glassRefractionSupported && shaderCache == null) {
                shaderCache = GlassShaderCache()
            }
            cachedEffect = buildGlassEffect(
                glassSize = size,
                radii = radii,
                paddingPx = paddingPx,
                blurPx = blurPx,
                refractionPx = refractionPx,
                dispersion = dispersion,
                saturation = saturation,
                shaderCache = shaderCache,
            )
        }
        glass.renderEffect = cachedEffect

        // 录自己这一块：把页面内容层按「玻璃坐标 - 自身位置 - padding」平移进来。
        // 顺序必须是先录、后画 —— 兄弟节点里捕获层先画，这里才取得到本帧内容。
        glass.record(IntSize(layerWidth, layerHeight)) {
            translate(paddingPx - offset.x, paddingPx - offset.y) {
                drawLayer(bd.layer)
            }
        }

        shapePath.reset()
        shapePath.addOutline(shape.createOutline(size, layoutDirection, this))

        // ① 玻璃底：图层四周多录了 padding，画的时候往回挪 padding。
        clipPath(shapePath) {
            translate(-paddingPx, -paddingPx) { drawLayer(glass) }
        }
        // ② 半透明底色
        drawPath(shapePath, containerColor)
        // ③ 自己的内容，跟着圆角裁
        clipPath(shapePath) { this@draw.drawContent() }
        // ④ 边缘高光：2dp 的描边裁掉外半边，剩下的 1dp 全部落在形状内侧，
        //    不会溢出到圆角外面。
        clipPath(shapePath) {
            drawPath(shapePath, highlightBrush(size.height), style = Stroke(width = 2.dp.toPx()))
        }
    }

    /** 没有背景层 / 系统不支持 RenderEffect 时的兜底：半透明底 + 高光边。 */
    private fun ContentDrawScope.drawFlat() {
        shapePath.reset()
        shapePath.addOutline(shape.createOutline(size, layoutDirection, this))
        drawPath(shapePath, containerColor)
        clipPath(shapePath) { this@drawFlat.drawContent() }
        clipPath(shapePath) {
            drawPath(shapePath, highlightBrush(size.height), style = Stroke(width = 2.dp.toPx()))
        }
    }

    /** 边缘高光：上沿亮、两侧淡、下沿略回亮，比一圈死白线更像玻璃。 */
    private fun highlightBrush(height: Float): Brush = Brush.verticalGradient(
        0f to edgeColor,
        0.45f to edgeColor.copy(alpha = edgeColor.alpha * 0.25f),
        1f to edgeColor.copy(alpha = edgeColor.alpha * 0.6f),
        startY = 0f,
        endY = height,
    )
}

/** effect 的输入参数，用来判断要不要重建（FloatArray 要用 contentEquals 比较）。 */
private class GlassSpec(
    val width: Int,
    val height: Int,
    val padding: Float,
    val blur: Float,
    val refraction: Float,
    val dispersion: Float,
    val saturation: Float,
    val radii: FloatArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GlassSpec) return false
        return width == other.width &&
            height == other.height &&
            padding == other.padding &&
            blur == other.blur &&
            refraction == other.refraction &&
            dispersion == other.dispersion &&
            saturation == other.saturation &&
            radii.contentEquals(other.radii)
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + padding.hashCode()
        result = 31 * result + blur.hashCode()
        result = 31 * result + refraction.hashCode()
        result = 31 * result + dispersion.hashCode()
        result = 31 * result + saturation.hashCode()
        result = 31 * result + radii.contentHashCode()
        return result
    }
}

/**
 * 四角半径（px，顺序 TL / TR / BR / BL —— 与 shader 的 `radiusAt` 一致）。
 *
 * 非 [CornerBasedShape] 的形状退化成直角：shader 的 SDF 仍然是圆角矩形，只是半径为
 * 0，边缘的折射带照常出现。
 */
private fun cornerRadiiOf(
    shape: Shape,
    size: Size,
    layoutDirection: LayoutDirection,
    density: Density,
): FloatArray {
    val cornerShape = shape as? CornerBasedShape ?: return FloatArray(4)
    val maxRadius = size.minDimension / 2f
    val ltr = layoutDirection == LayoutDirection.Ltr
    val topLeft = (if (ltr) cornerShape.topStart else cornerShape.topEnd).toPx(size, density)
    val topRight = (if (ltr) cornerShape.topEnd else cornerShape.topStart).toPx(size, density)
    val bottomRight = (if (ltr) cornerShape.bottomEnd else cornerShape.bottomStart).toPx(size, density)
    val bottomLeft = (if (ltr) cornerShape.bottomStart else cornerShape.bottomEnd).toPx(size, density)
    return floatArrayOf(
        topLeft.coerceIn(0f, maxRadius),
        topRight.coerceIn(0f, maxRadius),
        bottomRight.coerceIn(0f, maxRadius),
        bottomLeft.coerceIn(0f, maxRadius),
    )
}
