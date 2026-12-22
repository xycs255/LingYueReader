package com.xycs.lingyuereader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class QrCodeTest {
    /** 一张照片：桌面中间一个二维码，占一小块，有点歪。 */
    private fun photo(text: String?, dark: Int, light: Int, tilt: Float): ByteArray {
        val photo = Bitmap.createBitmap(2400, 1800, Bitmap.Config.ARGB_8888).apply { eraseColor(light) }
        if (text != null) {
            val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 700, 700, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"))
            val code = Bitmap.createBitmap(IntArray(700 * 700) { if (m[it % 700, it / 700]) dark else light }, 700, 700, Bitmap.Config.ARGB_8888)
            Canvas(photo).apply { rotate(tilt, 1200f, 900f); drawBitmap(code, 850f, 550f, null) }
        }
        return ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }

    @Test
    fun readsALinkFromAPhoto() {
        val link = "https://books.example/书源.json?a=1&b=2"
        assertEquals(link, QrCode.read(photo(link, Color.rgb(40, 40, 40), Color.rgb(230, 225, 215), 7f)))
        assertEquals("深色底、浅色码", link, QrCode.read(photo(link, Color.rgb(235, 235, 235), Color.rgb(30, 30, 40), 0f)))
        assertNull(QrCode.read(photo(null, 0, Color.LTGRAY, 0f)))
        assertNull("不是图片", QrCode.read("abc".toByteArray()))
    }
}
