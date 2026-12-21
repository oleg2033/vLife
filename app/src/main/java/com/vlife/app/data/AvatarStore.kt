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
 * Хранит загруженные пользователем аватары в filesDir/avatars.
 * В базе данных хранится абсолютный путь к файлу аватара.
 */
object AvatarStore {

    private const val DIR_NAME = "avatars"
    private const val MAX_SIDE = 768
    private const val JPEG_QUALITY = 90

    /** Похоже ли значение поля avatar на путь к локальному файлу, а не на эмодзи. */
    fun isLocalPath(value: String): Boolean =
        value.startsWith("/") || value.startsWith("file://")

    fun fileFromPath(value: String): File =
        File(if (value.startsWith("file://")) Uri.parse(value).path.orEmpty() else value)

    fun avatarsDir(context: Context): File =
        File(context.filesDir, DIR_NAME).also { it.mkdirs() }

    /**
     * Копирует выбранное из галереи изображение во временный файл в папке аватаров,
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
            val target = File(avatarsDir(context), "pending_${UUID.randomUUID()}.jpg")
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

    /**
     * Переносит выбранный файл на постоянное место: avatars/<characterId>.jpg.
     * Если файл уже лежит там, возвращает его путь без изменений.
     */
    fun finalize(context: Context, sourcePath: String, characterId: Long): String? {
        return try {
            val source = fileFromPath(sourcePath)
            if (!source.exists()) return null
            val dir = avatarsDir(context)
            val target = File(dir, "$characterId.jpg")
            if (source.canonicalPath == target.canonicalPath) return target.absolutePath

            File(dir, "$characterId.png").delete()
            target.delete()
            if (!source.renameTo(target)) {
                source.copyTo(target, overwrite = true)
                source.delete()
            }
            target.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    /** Удаляет файл аватара, если это локальный файл приложения. */
    fun delete(path: String?) {
        if (path.isNullOrBlank() || !isLocalPath(path)) return
        runCatching { fileFromPath(path).delete() }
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
