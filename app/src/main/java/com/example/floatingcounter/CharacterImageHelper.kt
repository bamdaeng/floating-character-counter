package com.example.floatingcounter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 사용자가 선택한 캐릭터 이미지를 앱 내부 저장소에 안전하게 저장/불러오기 하는 도우미
 */
object CharacterImageHelper {
    private const val CUSTOM_IMAGE_NAME = "custom_character.png"
    private const val MAX_DIMENSION_PX = 512

    fun getCustomImageFile(context: Context): File =
        File(context.applicationContext.filesDir, CUSTOM_IMAGE_NAME)

    fun hasCustomImage(context: Context): Boolean =
        getCustomImageFile(context).let { it.exists() && it.length() > 0L }

    /**
     * 선택한 이미지 Uri를 최대 512px PNG(투명도 유지)로 변환해 저장하고 버전을 갱신합니다.
     */
    fun saveCustomImage(context: Context, uri: Uri): Boolean {
        return try {
            val bitmap = decodeScaledBitmap(context, uri) ?: return false
            val resized = scaleDownIfNeeded(bitmap, MAX_DIMENSION_PX)
            val dest = getCustomImageFile(context)
            FileOutputStream(dest).use { out ->
                resized.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            if (resized !== bitmap) bitmap.recycle()
            resized.recycle()
            CounterPrefs.bumpImageVersion(context)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun resetToDefault(context: Context) {
        val file = getCustomImageFile(context)
        if (file.exists()) {
            file.delete()
        }
        CounterPrefs.bumpImageVersion(context)
    }

    fun loadInto(context: Context, imageView: ImageView) {
        val file = getCustomImageFile(context)
        if (file.exists() && file.length() > 0L) {
            val bitmap = BitmapFactory.decodeFile(file.absolutePath)
            if (bitmap != null) {
                imageView.setImageBitmap(bitmap)
                return
            }
        }
        imageView.setImageResource(R.drawable.character_mascot)
    }

    private fun decodeScaledBitmap(context: Context, uri: Uri): Bitmap? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val largest = max(w, h)
                if (largest > MAX_DIMENSION_PX) {
                    val ratio = MAX_DIMENSION_PX.toFloat() / largest
                    decoder.setTargetSize(
                        (w * ratio).roundToInt().coerceAtLeast(1),
                        (h * ratio).roundToInt().coerceAtLeast(1)
                    )
                }
            }
        } else {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sampleSize = 1
            val largest = max(bounds.outWidth, bounds.outHeight)
            while (largest / (sampleSize * 2) >= MAX_DIMENSION_PX) {
                sampleSize *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }
        }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxSize: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val largest = max(w, h)
        if (largest <= maxSize) return bitmap
        val ratio = maxSize.toFloat() / largest
        val newW = (w * ratio).roundToInt().coerceAtLeast(1)
        val newH = (h * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }
}
