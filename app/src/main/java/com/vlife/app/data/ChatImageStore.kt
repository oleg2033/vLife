package com.vlife.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Хранит изображения, которые пользователь отправляет в чат,
 * в filesDir/chat_images. В базе данных хранится абсолютный путь к файлу.
 * Перед сохранением фото уменьшается и поворачивается по EXIF.
 */
object ChatImageStore {

    private const val DIR_NAME = "chat_images"
    private const val MAX_SIDE = 1280
    private const val JPEG_QUALITY = 85

    fun imagesDir(context: Context): File =
        File(context.filesDir, DIR_NAME).also { it.mkdirs() }

    fun fileFromPath(value: String): File =
        File(if (value.startsWith("file://")) Uri.parse(value).path.orEmpty() else value)

    /**
     * Копирует выбранное из галереи изображение в файл приложения,
     * уменьшает до разумного размера и поворачивает по EXIF. Возвращает путь к файлу.
     */
    fun importFromUri(context: Context, uri: Uri): String? {
        return try {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val options = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_SIDE)
            }
            val decoded = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            } ?: return null

            val oriented = applyExifRotation(context, uri, decoded)
            val target = File(imagesDir(context), "img_${UUID.randomUUID()}.jpg")
            val saved = FileOutputStream(target).use { out ->
                oriented.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
            if (oriented !== decoded) oriented.recycle()
            decoded.recycle()
            if (!saved) {
                target.delete()
                null
            } else {
                target.absolutePath
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Сохраняет готовое изображение (JPG), полученное от сервера, и возвращает путь к файлу. */
    fun saveBytes(context: Context, bytes: ByteArray): String? {
        if (bytes.isEmpty()) return null
        return try {
            val target = File(imagesDir(context), "gen_${UUID.randomUUID()}.jpg")
            val saved = FileOutputStream(target).use { out -> out.write(bytes); true }
            if (saved) target.absolutePath else { target.delete(); null }
        } catch (_: Exception) {
            null
        }
    }

    /** Удаляет файл изображения, если он лежит в папке чата. */
    fun delete(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching { fileFromPath(path).delete() }
    }

    /** Удаляет файлы в папке чата, на которые больше не ссылается ни одно сообщение. */
    fun deleteOrphans(context: Context, usedPaths: Collection<String>) {
        val used = usedPaths.map { fileFromPath(it).absolutePath }.toSet()
        runCatching {
            imagesDir(context).listFiles()?.forEach { file ->
                if (file.isFile && file.absolutePath !in used) file.delete()
            }
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        var w = width
        var h = height
        while (w / 2 >= maxSide && h / 2 >= maxSide) {
            w /= 2
            h /= 2
            sample *= 2
        }
        return sample
    }

    private fun applyExifRotation(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (_: Exception) {
            bitmap
        }
    }
}
