package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.core.content.FileProvider
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

object ImageAttachmentHelper {
    private const val ATTACHMENTS_DIR = "attachments"
    private const val MAX_IMAGE_DIMENSION = 1600
    private const val JPEG_QUALITY = 85

    @Volatile
    private var sharedImageLoader: ImageLoader? = null

    fun getImageLoader(context: Context): ImageLoader {
        return sharedImageLoader ?: synchronized(this) {
            sharedImageLoader ?: ImageLoader.Builder(context.applicationContext)
                .memoryCache {
                    MemoryCache.Builder(context.applicationContext)
                        .maxSizePercent(0.20)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(File(context.applicationContext.cacheDir, "image_cache"))
                        .maxSizeBytes(50L * 1024L * 1024L)
                        .build()
                }
                .allowRgb565(true)
                .respectCacheHeaders(false)
                .build()
                .also { sharedImageLoader = it }
        }
    }

    fun parseImagePaths(encoded: String): List<String> {
        val trimmed = encoded.trim()
        if (trimmed.isBlank()) return emptyList()
        return if (trimmed.startsWith("[")) {
            try {
                val arr = JSONArray(trimmed)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val path = arr.optString(i, "").trim()
                        if (path.isNotBlank()) add(path)
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            listOf(trimmed)
        }
    }

    fun encodeImagePaths(paths: List<String>): String {
        val clean = paths.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return ""
        val arr = JSONArray()
        clean.forEach { arr.put(it) }
        return arr.toString()
    }

    fun getAttachmentsDir(context: Context): File {
        val dir = File(context.filesDir, ATTACHMENTS_DIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun createCameraImageFile(context: Context): Pair<File, Uri> {
        val dir = getAttachmentsDir(context)
        val file = File(dir, "cam_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.jpg")
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        return file to uri
    }

    suspend fun copyUriToInternalStorage(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        try {
            val dir = getAttachmentsDir(context)
            val destFile = File(dir, "img_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.jpg")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return@withContext null

            if (destFile.exists() && destFile.length() > 0L) {
                compressFileInPlaceIfLarge(destFile)
                destFile.absolutePath
            } else {
                destFile.delete()
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun compressCameraImageIfNeeded(path: String): String = withContext(Dispatchers.IO) {
        val file = File(path)
        if (file.exists() && file.length() > 0L) {
            compressFileInPlaceIfLarge(file)
        }
        path
    }

    private fun compressFileInPlaceIfLarge(file: File) {
        try {
            // Skip tiny files (< 250 KB)
            if (file.length() < 250L * 1024L) return

            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
            val srcW = boundsOpts.outWidth
            val srcH = boundsOpts.outHeight
            if (srcW <= 0 || srcH <= 0) return

            val longestSide = maxOf(srcW, srcH)
            if (longestSide <= MAX_IMAGE_DIMENSION && file.length() < 500L * 1024L) {
                return
            }

            var inSampleSize = 1
            while ((srcW / inSampleSize) > MAX_IMAGE_DIMENSION * 2 || (srcH / inSampleSize) > MAX_IMAGE_DIMENSION * 2) {
                inSampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                this.inPreferredConfig = Bitmap.Config.RGB_565
            }
            var bitmap = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return

            // Apply EXIF rotation if present
            val rotationDegrees = try {
                when (ExifInterface(file.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } catch (_: Exception) {
                0f
            }

            val currentLongest = maxOf(bitmap.width, bitmap.height)
            val scale = if (currentLongest > MAX_IMAGE_DIMENSION) {
                MAX_IMAGE_DIMENSION.toFloat() / currentLongest.toFloat()
            } else {
                1f
            }

            if (rotationDegrees != 0f || scale < 1f) {
                val matrix = Matrix().apply {
                    if (scale < 1f) postScale(scale, scale)
                    if (rotationDegrees != 0f) postRotate(rotationDegrees)
                }
                val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                if (transformed !== bitmap) {
                    bitmap.recycle()
                    bitmap = transformed
                }
            }

            val tempFile = File(file.parentFile, "${file.name}.tmp")
            FileOutputStream(tempFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
            bitmap.recycle()

            if (tempFile.exists() && tempFile.length() > 0L && tempFile.length() < file.length()) {
                tempFile.copyTo(file, overwrite = true)
            }
            tempFile.delete()
        } catch (_: Throwable) {
            // Keep original file if compression fails
        }
    }

    fun deleteAttachmentFileIfUnused(context: Context, path: String) {
        try {
            val attachmentsDir = getAttachmentsDir(context).canonicalPath
            val file = File(path)
            if (file.exists() && file.canonicalPath.startsWith(attachmentsDir)) {
                file.delete()
            }
        } catch (_: Exception) {
        }
    }

    fun toCoilModel(path: String): Any {
        return if (path.startsWith("content://") || path.startsWith("file://")) {
            Uri.parse(path)
        } else {
            File(path)
        }
    }
}
