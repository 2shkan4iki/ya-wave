package com.yawave.app.ui.player

import androidx.compose.ui.graphics.ImageBitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Crops the bottom region starting at [startYFraction], downscales to [maxWidth],
 * and applies Mario Klingemann StackBlur.
 */
fun createBlurredBottomBitmap(
    source: ImageBitmap,
    startYFraction: Float = 0.55f,
    blurRadius: Int = 24,
    maxWidth: Int = 180,
): ImageBitmap? {
    val srcWidth = source.width
    val srcHeight = source.height
    if (srcWidth <= 0 || srcHeight <= 0 || maxWidth <= 0) return null

    // Center-crop to 3:4 aspect ratio first to match ContentScale.Crop inside the 3:4 container.
    val targetAspect = 3f / 4f
    val srcAspect = srcWidth.toFloat() / srcHeight.toFloat()
    val cropX: Int
    val cropY: Int
    val cropW: Int
    val cropH: Int
    if (srcAspect > targetAspect) {
        cropH = srcHeight
        cropW = (srcHeight * targetAspect).roundToInt().coerceIn(1, srcWidth)
        cropX = (srcWidth - cropW) / 2
        cropY = 0
    } else {
        cropW = srcWidth
        cropH = (srcWidth / targetAspect).roundToInt().coerceIn(1, srcHeight)
        cropX = 0
        cropY = (srcHeight - cropH) / 2
    }

    val clampedStart = startYFraction.coerceIn(0f, 0.99f)
    val bottomOffset = (cropH * clampedStart).toInt().coerceIn(0, cropH - 1)
    val regionY = cropY + bottomOffset
    val regionHeight = (cropH - bottomOffset).coerceAtLeast(1)

    return downsampleAndBlurRegion(
        source = source,
        cropX = cropX,
        cropY = regionY,
        regionWidth = cropW,
        regionHeight = regionHeight,
        blurRadius = blurRadius,
        maxWidth = maxWidth,
    )
}

/**
 * Downscales the full [source] bitmap to [maxWidth] and applies Mario Klingemann StackBlur.
 */
fun createBlurredFullBitmap(
    source: ImageBitmap,
    blurRadius: Int = 28,
    maxWidth: Int = 140,
): ImageBitmap? {
    val srcWidth = source.width
    val srcHeight = source.height
    if (srcWidth <= 0 || srcHeight <= 0 || maxWidth <= 0) return null

    return downsampleAndBlurRegion(
        source = source,
        cropX = 0,
        cropY = 0,
        regionWidth = srcWidth,
        regionHeight = srcHeight,
        blurRadius = blurRadius,
        maxWidth = maxWidth,
    )
}

private fun downsampleAndBlurRegion(
    source: ImageBitmap,
    cropX: Int,
    cropY: Int,
    regionWidth: Int,
    regionHeight: Int,
    blurRadius: Int,
    maxWidth: Int,
): ImageBitmap {
    val dstWidth = minOf(regionWidth, maxWidth).coerceAtLeast(1)
    val dstHeight = (regionHeight.toFloat() * dstWidth / regionWidth.toFloat())
        .roundToInt()
        .coerceAtLeast(1)

    val dstPixels = IntArray(dstWidth * dstHeight)
    val rowBuffer = IntArray(regionWidth)
    val scaleX = regionWidth.toFloat() / dstWidth.toFloat()
    val scaleY = regionHeight.toFloat() / dstHeight.toFloat()
    var lastAbsY = -1

    for (dy in 0 until dstHeight) {
        val localY = ((dy + 0.5f) * scaleY).toInt().coerceIn(0, regionHeight - 1)
        val absY = cropY + localY
        if (absY != lastAbsY) {
            source.readPixels(
                buffer = rowBuffer,
                startX = cropX,
                startY = absY,
                width = regionWidth,
                height = 1,
                bufferOffset = 0,
                stride = regionWidth,
            )
            lastAbsY = absY
        }

        val dstRowOffset = dy * dstWidth
        if (dstWidth == regionWidth) {
            rowBuffer.copyInto(dstPixels, destinationOffset = dstRowOffset)
        } else {
            for (dx in 0 until dstWidth) {
                val sx = ((dx + 0.5f) * scaleX - 0.5f).coerceIn(0f, (regionWidth - 1).toFloat())
                val x0 = sx.toInt()
                val x1 = min(x0 + 1, regionWidth - 1)
                val fx = sx - x0
                val w0 = 1f - fx

                val p0 = rowBuffer[x0]
                val p1 = rowBuffer[x1]

                val a = (((p0 ushr 24) and 0xFF) * w0 + ((p1 ushr 24) and 0xFF) * fx).roundToInt().coerceIn(0, 255)
                val r = (((p0 ushr 16) and 0xFF) * w0 + ((p1 ushr 16) and 0xFF) * fx).roundToInt().coerceIn(0, 255)
                val g = (((p0 ushr 8) and 0xFF) * w0 + ((p1 ushr 8) and 0xFF) * fx).roundToInt().coerceIn(0, 255)
                val b = ((p0 and 0xFF) * w0 + (p1 and 0xFF) * fx).roundToInt().coerceIn(0, 255)

                dstPixels[dstRowOffset + dx] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    if (blurRadius >= 1) {
        stackBlurPixels(dstPixels, dstWidth, dstHeight, blurRadius)
    }
    return intArrayToImageBitmap(dstPixels, dstWidth, dstHeight)
}

/**
 * In-place Mario Klingemann StackBlur over ARGB8888 [pixels].
 */
internal fun stackBlurPixels(
    pixels: IntArray,
    width: Int,
    height: Int,
    radius: Int,
) {
    if (width <= 0 || height <= 0 || radius < 1 || pixels.size < width * height) return

    val safeRadius = radius.coerceAtMost(120)
    val wm = width - 1
    val hm = height - 1
    val wh = width * height
    val div = safeRadius + safeRadius + 1

    val aChannel = IntArray(wh)
    val rChannel = IntArray(wh)
    val gChannel = IntArray(wh)
    val bChannel = IntArray(wh)

    val vmin = IntArray(max(width, height))

    var divsum = (div + 1) shr 1
    divsum *= divsum

    val stack = IntArray(div)
    val r1 = safeRadius + 1

    var yw = 0
    var yi = 0

    // Horizontal pass
    for (y in 0 until height) {
        var asum = 0
        var rsum = 0
        var gsum = 0
        var bsum = 0
        var aoutsum = 0
        var routsum = 0
        var goutsum = 0
        var boutsum = 0
        var ainsum = 0
        var rinsum = 0
        var ginsum = 0
        var binsum = 0

        for (i in -safeRadius..safeRadius) {
            val p = pixels[yi + min(wm, max(i, 0))]
            val stackIdx = i + safeRadius
            stack[stackIdx] = p
            val pa = (p ushr 24) and 0xFF
            val pr = (p ushr 16) and 0xFF
            val pg = (p ushr 8) and 0xFF
            val pb = p and 0xFF

            val rbs = r1 - abs(i)
            asum += pa * rbs
            rsum += pr * rbs
            gsum += pg * rbs
            bsum += pb * rbs

            if (i > 0) {
                ainsum += pa
                rinsum += pr
                ginsum += pg
                binsum += pb
            } else {
                aoutsum += pa
                routsum += pr
                goutsum += pg
                boutsum += pb
            }
        }

        var stackPointer = safeRadius

        for (x in 0 until width) {
            aChannel[yi] = asum / divsum
            rChannel[yi] = rsum / divsum
            gChannel[yi] = gsum / divsum
            bChannel[yi] = bsum / divsum

            asum -= aoutsum
            rsum -= routsum
            gsum -= goutsum
            bsum -= boutsum

            var stackStart = stackPointer - safeRadius + div
            if (stackStart >= div) stackStart -= div
            val outPixel = stack[stackStart]

            aoutsum -= (outPixel ushr 24) and 0xFF
            routsum -= (outPixel ushr 16) and 0xFF
            goutsum -= (outPixel ushr 8) and 0xFF
            boutsum -= outPixel and 0xFF

            if (y == 0) {
                vmin[x] = min(x + safeRadius + 1, wm)
            }
            val inPixel = pixels[yw + vmin[x]]
            stack[stackStart] = inPixel

            val inA = (inPixel ushr 24) and 0xFF
            val inR = (inPixel ushr 16) and 0xFF
            val inG = (inPixel ushr 8) and 0xFF
            val inB = inPixel and 0xFF

            ainsum += inA
            rinsum += inR
            ginsum += inG
            binsum += inB

            asum += ainsum
            rsum += rinsum
            gsum += ginsum
            bsum += binsum

            stackPointer++
            if (stackPointer >= div) stackPointer = 0

            val nextOut = stack[stackPointer]
            val nA = (nextOut ushr 24) and 0xFF
            val nR = (nextOut ushr 16) and 0xFF
            val nG = (nextOut ushr 8) and 0xFF
            val nB = nextOut and 0xFF

            aoutsum += nA
            routsum += nR
            goutsum += nG
            boutsum += nB

            ainsum -= nA
            rinsum -= nR
            ginsum -= nG
            binsum -= nB

            yi++
        }
        yw += width
    }

    val stackA = IntArray(div)
    val stackR = IntArray(div)
    val stackG = IntArray(div)
    val stackB = IntArray(div)

    // Vertical pass
    for (x in 0 until width) {
        var asum = 0
        var rsum = 0
        var gsum = 0
        var bsum = 0
        var aoutsum = 0
        var routsum = 0
        var goutsum = 0
        var boutsum = 0
        var ainsum = 0
        var rinsum = 0
        var ginsum = 0
        var binsum = 0

        var yp = -safeRadius * width
        for (i in -safeRadius..safeRadius) {
            yi = max(0, yp) + x
            val stackIdx = i + safeRadius
            val pa = aChannel[yi]
            val pr = rChannel[yi]
            val pg = gChannel[yi]
            val pb = bChannel[yi]
            stackA[stackIdx] = pa
            stackR[stackIdx] = pr
            stackG[stackIdx] = pg
            stackB[stackIdx] = pb

            val rbs = r1 - abs(i)
            asum += pa * rbs
            rsum += pr * rbs
            gsum += pg * rbs
            bsum += pb * rbs

            if (i > 0) {
                ainsum += pa
                rinsum += pr
                ginsum += pg
                binsum += pb
            } else {
                aoutsum += pa
                routsum += pr
                goutsum += pg
                boutsum += pb
            }

            if (i < hm) {
                yp += width
            }
        }

        yi = x
        var stackPointer = safeRadius
        for (y in 0 until height) {
            pixels[yi] = ((asum / divsum) shl 24) or
                ((rsum / divsum) shl 16) or
                ((gsum / divsum) shl 8) or
                (bsum / divsum)

            asum -= aoutsum
            rsum -= routsum
            gsum -= goutsum
            bsum -= boutsum

            var stackStart = stackPointer - safeRadius + div
            if (stackStart >= div) stackStart -= div

            aoutsum -= stackA[stackStart]
            routsum -= stackR[stackStart]
            goutsum -= stackG[stackStart]
            boutsum -= stackB[stackStart]

            if (x == 0) {
                vmin[y] = min(y + r1, hm) * width
            }
            val p = x + vmin[y]

            val inA = aChannel[p]
            val inR = rChannel[p]
            val inG = gChannel[p]
            val inB = bChannel[p]
            stackA[stackStart] = inA
            stackR[stackStart] = inR
            stackG[stackStart] = inG
            stackB[stackStart] = inB

            ainsum += inA
            rinsum += inR
            ginsum += inG
            binsum += inB

            asum += ainsum
            rsum += rinsum
            gsum += ginsum
            bsum += binsum

            stackPointer++
            if (stackPointer >= div) stackPointer = 0

            val nA = stackA[stackPointer]
            val nR = stackR[stackPointer]
            val nG = stackG[stackPointer]
            val nB = stackB[stackPointer]

            aoutsum += nA
            routsum += nR
            goutsum += nG
            boutsum += nB

            ainsum -= nA
            rinsum -= nR
            ginsum -= nG
            binsum -= nB

            yi += width
        }
    }
}
