package com.xycs.lingyuereader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer

/** 从一张照片里认二维码。照片由系统相机拍，灵阅不要相机权限。 */
object QrCode {
    /** 图里的二维码写着什么；没有认出来时为空。 */
    fun read(image: ByteArray): String? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(image, 0, image.size, size)
        val long = maxOf(size.outWidth, size.outHeight)
        if (long <= 0) return null
        // 先看小一点的图：快，也不容易被纹理骗；密的码要大图才认得出。
        return SIZES.map { side -> generateSequence(1) { it * 2 }.first { long / it <= side } }.distinct().firstNotNullOfOrNull { step ->
            BitmapFactory.decodeByteArray(image, 0, image.size, BitmapFactory.Options().apply { inSampleSize = step })?.let(::read)
        }
    }

    private fun read(bitmap: Bitmap): String? {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
        return listOf(source, source.invert()).firstNotNullOfOrNull {
            try {
                MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(it)), HINTS).text
            } catch (_: NotFoundException) {
                null
            }
        }
    }

    private val SIZES = listOf(1200, 3000)
    private val HINTS = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true, DecodeHintType.CHARACTER_SET to "UTF-8")
}
