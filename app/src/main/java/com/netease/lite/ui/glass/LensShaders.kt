// 液体玻璃：折射/模糊那一层效果。
//
// AGSL shader 改编自 Kyant0/AndroidLiquidGlass（Apache-2.0）。改动只有三处：
//   1. 不依赖 miuix 的 BackdropEffectScope，直接拿 `android.graphics.RuntimeShader`
//      给 GraphicsLayer 的 `renderEffect` 用；
//   2. 圆角半径由本项目的 Shape 现算，不再从 scope 上取；
//   3. shader 实例按源码缓存一份 —— 每帧重新编译一次的话，玻璃条会直接卡成 PPT。

package com.netease.lite.ui.glass

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ColorMatrixColorFilter
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asAndroidColorFilter
import androidx.compose.ui.graphics.asComposeRenderEffect

/**
 * 把「玻璃下面那层」处理成液体玻璃的样子。
 *
 * 顺序固定为：**先去饱和/提饱和 → 再模糊 → 最后折射**。折射 shader 是
 * 按屏幕像素采样它下面那张图，所以它必须排在模糊之后 —— 反过来的话采样到的是
 * 还没糊的原始像素，边缘会露出清晰的内容。
 *
 * @param glassSize 玻璃本身（不含 padding）的像素尺寸。shader 的 `size` uniform 取它，
 *   不是带 padding 的图层尺寸 —— shader 里 `centeredCoord = coord + offset - size/2`
 *   已经把 padding 通过 `offset = -padding` 扣掉了，再多算一遍反而会让 SDF 中心偏移。
 * @param radii 四角半径（px，顺序 TL / TR / BR / BL）。
 * @param paddingPx 玻璃四周留出的余量，折射位移再大也不会采到图层外面去。
 * @param blurPx 模糊半径（px）。
 * @param refractionPx 折射位移（px）。0 = 只模糊不弯折。
 * @param dispersion 色散强度（0 关）。>0 时走彩色版本 shader，开销约 7 次采样。
 * @param saturation 饱和度，1 = 不变。玻璃下那层压一点提亮更好看，1.25 左右。
 */
internal fun buildGlassEffect(
    glassSize: Size,
    radii: FloatArray,
    paddingPx: Float,
    blurPx: Float,
    refractionPx: Float,
    dispersion: Float,
    saturation: Float = 1.25f,
    shaderCache: GlassShaderCache? = null,
): RenderEffect? {
    if (!glassRenderEffectSupported) return null

    var effect: RenderEffect? = null

    if (saturation != 1f) {
        effect = chain(effect, colorFilterEffect(saturationFilter(saturation)))
    }

    if (blurPx > 0f) {
        effect = chain(
            effect,
            android.graphics.RenderEffect
                .createBlurEffect(blurPx, blurPx, android.graphics.Shader.TileMode.CLAMP)
                .asComposeRenderEffect(),
        )
    }

    if (refractionPx > 0f && glassRefractionSupported) {
        effect = chain(
            effect,
            lensEffect(
                glassSize = glassSize,
                radii = radii,
                paddingPx = paddingPx,
                refractionPx = refractionPx,
                dispersion = dispersion,
                shaderCache = shaderCache,
            ),
        )
    }

    return effect
}

/** 内旋（inset）阴影之类的地方也要用到「只模糊」，单独留一个入口。 */
internal fun blurEffect(radiusPx: Float): RenderEffect? {
    if (!glassRenderEffectSupported || radiusPx <= 0f) return null
    return android.graphics.RenderEffect
        .createBlurEffect(radiusPx, radiusPx, android.graphics.Shader.TileMode.CLAMP)
        .asComposeRenderEffect()
}

/**
 * 把 [outer] 接在 [inner] 的输出后面。
 *
 * `createChainEffect(effect, input)` 的语义是「effect 作用在 input 的结果上」，
 * 所以新加的效果永远排在最外层 —— 与 miuix 的 `chain()` 保持同一方向。
 */
@RequiresApi(Build.VERSION_CODES.S)
private fun chain(inner: RenderEffect?, outer: RenderEffect): RenderEffect =
    if (inner != null) {
        android.graphics.RenderEffect
            .createChainEffect(outer.asAndroidRenderEffect(), inner.asAndroidRenderEffect())
            .asComposeRenderEffect()
    } else {
        outer
    }

@RequiresApi(Build.VERSION_CODES.S)
private fun colorFilterEffect(filter: androidx.compose.ui.graphics.ColorFilter): RenderEffect =
    android.graphics.RenderEffect
        .createColorFilterEffect(filter.asAndroidColorFilter())
        .asComposeRenderEffect()

private fun saturationFilter(saturation: Float): androidx.compose.ui.graphics.ColorFilter {
    val inv = 1f - saturation
    val r = 0.213f * inv
    val g = 0.715f * inv
    val b = 0.072f * inv
    return ColorMatrixColorFilter(
        ColorMatrix(
            floatArrayOf(
                r + saturation, g, b, 0f, 0f,
                r, g + saturation, b, 0f, 0f,
                r, g, b + saturation, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )
}

// ---------------------------------------------------------------- 折射 shader

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun lensEffect(
    glassSize: Size,
    radii: FloatArray,
    paddingPx: Float,
    refractionPx: Float,
    dispersion: Float,
    shaderCache: GlassShaderCache?,
): RenderEffect {
    val withDispersion = dispersion > 0f
    val source = if (withDispersion) SHADER_LENS_DISPERSION else SHADER_LENS
    val shader = shaderCache?.obtain(source) ?: RuntimeShader(source)
    // `size` 传玻璃本身的尺寸（不含 padding）：shader 里算 SDF 用的是
    // `(coord + offset) - size/2`，padding 已经由 offset = -padding 扣掉。
    shader.setFloatUniform("size", glassSize.width, glassSize.height)
    shader.setFloatUniform("offset", -paddingPx, -paddingPx)
    shader.setFloatUniform("cornerRadii", radii)
    shader.setFloatUniform("refractionHeight", refractionPx)
    // 传负值：位移方向朝内，玻璃边缘才像被「压」进去。
    shader.setFloatUniform("refractionAmount", -refractionPx)
    shader.setFloatUniform("depthEffect", 0f)
    if (withDispersion) {
        shader.setFloatUniform("chromaticAberration", dispersion)
    }
    check(glassSize.width > 0f && glassSize.height > 0f)
    return android.graphics.RenderEffect
        .createRuntimeShaderEffect(shader, "content")
        .asComposeRenderEffect()
}

/**
 *「shader 源码 → 编译结果」的缓存，一个玻璃节点一份。
 *
 * 不做全局单例：uniform 是 shader 实例上的可变状态，两个玻璃块共用一份实例时，
 * 后画的会把尺寸/圆角覆盖掉，先画的那块折射就错位了。缓存跟着节点走，
 * 同一个节点的尺寸没变就不会重新编译。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class GlassShaderCache {
    private val compiled = HashMap<String, RuntimeShader>()

    fun obtain(source: String): RuntimeShader = compiled.getOrPut(source) { RuntimeShader(source) }
}

private const val ROUNDED_RECT_SDF = """
float radiusAt(float2 coord, float4 radii) {
    if (coord.x >= 0.0) {
        if (coord.y <= 0.0) return radii.y;
        else return radii.z;
    } else {
        if (coord.y <= 0.0) return radii.x;
        else return radii.w;
    }
}

float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}

float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, 0.0));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}
"""

private const val SHADER_LENS = """
uniform shader content;

uniform float2 size;
uniform float2 offset;
uniform float4 cornerRadii;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float depthEffect;

$ROUNDED_RECT_SDF

float circleMap(float x) {
    return 1.0 - sqrt(1.0 - x * x);
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = (coord + offset) - halfSize;
    float radius = radiusAt(centeredCoord, cornerRadii);

    float sd = sdRoundedRect(centeredCoord, halfSize, radius);
    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }
    sd = min(sd, 0.0);

    float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius) + depthEffect * normalize(centeredCoord));

    float2 refractedCoord = coord + d * grad;
    return content.eval(refractedCoord);
}
"""

private const val SHADER_LENS_DISPERSION = """
uniform shader content;

uniform float2 size;
uniform float2 offset;
uniform float4 cornerRadii;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float depthEffect;
uniform float chromaticAberration;

$ROUNDED_RECT_SDF

float circleMap(float x) {
    return 1.0 - sqrt(1.0 - x * x);
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = (coord + offset) - halfSize;
    float radius = radiusAt(centeredCoord, cornerRadii);

    float sd = sdRoundedRect(centeredCoord, halfSize, radius);
    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }
    sd = min(sd, 0.0);

    float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius) + depthEffect * normalize(centeredCoord));

    float2 refractedCoord = coord + d * grad;
    float dispersionIntensity = chromaticAberration * ((centeredCoord.x * centeredCoord.y) / (halfSize.x * halfSize.y));
    float2 dispersedCoord = d * grad * dispersionIntensity;

    half4 color = half4(0.0);

    half4 red = content.eval(refractedCoord + dispersedCoord);
    color.r += red.r / 3.5;
    color.a += red.a / 7.0;

    half4 orange = content.eval(refractedCoord + dispersedCoord * (2.0 / 3.0));
    color.r += orange.r / 3.5;
    color.g += orange.g / 7.0;
    color.a += orange.a / 7.0;

    half4 yellow = content.eval(refractedCoord + dispersedCoord * (1.0 / 3.0));
    color.r += yellow.r / 3.5;
    color.g += yellow.g / 3.5;
    color.a += yellow.a / 7.0;

    half4 green = content.eval(refractedCoord);
    color.g += green.g / 3.5;
    color.a += green.a / 7.0;

    half4 cyan = content.eval(refractedCoord - dispersedCoord * (1.0 / 3.0));
    color.g += cyan.g / 3.5;
    color.b += cyan.b / 3.0;
    color.a += cyan.a / 7.0;

    half4 blue = content.eval(refractedCoord - dispersedCoord * (2.0 / 3.0));
    color.b += blue.b / 3.0;
    color.a += blue.a / 7.0;

    half4 purple = content.eval(refractedCoord - dispersedCoord);
    color.r += purple.r / 7.0;
    color.b += purple.b / 3.0;
    color.a += purple.a / 7.0;

    return color;
}
"""
