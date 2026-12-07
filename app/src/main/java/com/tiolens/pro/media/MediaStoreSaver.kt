package com.tiolens.pro.media

import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class VideoSaveTarget(
    val uri: Uri,
    val fileDescriptor: ParcelFileDescriptor?,
    val legacyFile: File?,
    val displayName: String
)

object MediaStoreSaver {

    private const val PHOTO_ALBUM = "TioLens Pro"
    private const val VIDEO_ALBUM = "TioLens Pro"

    private fun timestampName(): String {
        return SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
    }

    fun saveJpegPhoto(
        context: Context,
        jpegBytes: ByteArray,
        orientationDegrees: Int,
        mirrorHorizontal: Boolean = false
    ): Uri? {
        val fileName = "IMG_${timestampName()}.jpg"

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/$PHOTO_ALBUM"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return null
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(jpegBytes)
                    out.flush()
                }
                applyExifOrientation(context, uri, orientationDegrees, mirrorHorizontal)
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } catch (_: Exception) {
                resolver.delete(uri, null, null)
                null
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                PHOTO_ALBUM
            )
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, fileName)
            FileOutputStream(outFile).use { it.write(jpegBytes) }
            writeExifToFile(outFile, orientationDegrees, mirrorHorizontal)
            MediaScannerConnection.scanFile(
                context,
                arrayOf(outFile.absolutePath),
                arrayOf("image/jpeg"),
                null
            )
            Uri.fromFile(outFile)
        }
    }

    fun saveRawDng(
        context: Context,
        characteristics: CameraCharacteristics,
        captureResult: TotalCaptureResult,
        rawImage: Image,
        exifOrientation: Int
    ): Uri? {
        val fileName = "RAW_${timestampName()}.dng"
        val dngCreator = DngCreator(characteristics, captureResult).apply {
            setOrientation(exifOrientation)
        }

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/x-adobe-dng")
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/$PHOTO_ALBUM"
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return null
                resolver.openOutputStream(uri)?.use { out ->
                    dngCreator.writeImage(out, rawImage)
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } else {
                @Suppress("DEPRECATION")
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    PHOTO_ALBUM
                )
                if (!dir.exists()) dir.mkdirs()
                val outFile = File(dir, fileName)
                FileOutputStream(outFile).use { out ->
                    dngCreator.writeImage(out, rawImage)
                }
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(outFile.absolutePath),
                    arrayOf("image/x-adobe-dng"),
                    null
                )
                Uri.fromFile(outFile)
            }
        } catch (_: Exception) {
            null
        } finally {
            dngCreator.close()
        }
    }

    fun createPendingVideoTarget(
        context: Context,
        prefix: String = "VID"
    ): VideoSaveTarget? {
        val fileName = "${prefix}_${timestampName()}.mp4"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(
                    MediaStore.Video.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MOVIES}/$VIDEO_ALBUM"
                )
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: return null
            val pfd = resolver.openFileDescriptor(uri, "rw")
            if (pfd == null) {
                resolver.delete(uri, null, null)
                return null
            }
            VideoSaveTarget(uri = uri, fileDescriptor = pfd, legacyFile = null, displayName = fileName)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                VIDEO_ALBUM
            )
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, fileName)
            VideoSaveTarget(
                uri = Uri.fromFile(file),
                fileDescriptor = null,
                legacyFile = file,
                displayName = fileName
            )
        }
    }

    fun finalizeVideoTarget(context: Context, target: VideoSaveTarget, deleteIfFailed: Boolean = false) {
        try {
            target.fileDescriptor?.close()
        } catch (_: Exception) {
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            if (deleteIfFailed) {
                resolver.delete(target.uri, null, null)
            } else {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                resolver.update(target.uri, values, null, null)
            }
        } else {
            val file = target.legacyFile ?: return
            if (deleteIfFailed) {
                file.delete()
            } else {
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(file.absolutePath),
                    arrayOf("video/mp4"),
                    null
                )
            }
        }
    }

    fun saveVideoFileToGallery(context: Context, sourceFile: File, prefix: String = "LIVE"): Uri? {
        if (!sourceFile.exists() || sourceFile.length() == 0L) return null
        val target = createPendingVideoTarget(context, prefix) ?: return null
        return try {
            if (target.fileDescriptor != null) {
                FileOutputStream(target.fileDescriptor.fileDescriptor).use { out ->
                    sourceFile.inputStream().use { input ->
                        input.channel.transferTo(0, sourceFile.length(), out.channel)
                    }
                }
            } else if (target.legacyFile != null) {
                sourceFile.copyTo(target.legacyFile, overwrite = true)
            }
            finalizeVideoTarget(context, target, deleteIfFailed = false)
            target.uri
        } catch (_: Exception) {
            finalizeVideoTarget(context, target, deleteIfFailed = true)
            null
        }
    }

    fun embedExifOrientationInBytes(
        jpegBytes: ByteArray,
        orientationDegrees: Int,
        mirrorHorizontal: Boolean = false
    ): ByteArray {
        val out = ByteArrayOutputStream(jpegBytes.size + 1024)
        out.write(jpegBytes)
        return try {
            val exif = ExifInterface(ByteArrayInputStream(jpegBytes))
            exif.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                toExifOrientation(orientationDegrees, mirrorHorizontal).toString()
            )
            // Jika perlu penulisan langsung ke file/uri, gunakan applyExifOrientation
            jpegBytes
        } catch (_: Exception) {
            jpegBytes
        }
    }

    fun toExifOrientation(degrees: Int, mirrorHorizontal: Boolean): Int {
        val normalized = ((degrees % 360) + 360) % 360
        return when (normalized) {
            90 -> if (mirrorHorizontal) ExifInterface.ORIENTATION_TRANSVERSE else ExifInterface.ORIENTATION_ROTATE_90
            180 -> if (mirrorHorizontal) ExifInterface.ORIENTATION_FLIP_VERTICAL else ExifInterface.ORIENTATION_ROTATE_180
            270 -> if (mirrorHorizontal) ExifInterface.ORIENTATION_TRANSPOSE else ExifInterface.ORIENTATION_ROTATE_270
            else -> if (mirrorHorizontal) ExifInterface.ORIENTATION_FLIP_HORIZONTAL else ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun applyExifOrientation(
        context: Context,
        uri: Uri,
        orientationDegrees: Int,
        mirrorHorizontal: Boolean
    ) {
        try {
            context.contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                val exif = ExifInterface(pfd.fileDescriptor)
                exif.setAttribute(
                    ExifInterface.TAG_ORIENTATION,
                    toExifOrientation(orientationDegrees, mirrorHorizontal).toString()
                )
                exif.saveAttributes()
            }
        } catch (_: Exception) {
        }
    }

    private fun writeExifToFile(
        file: File,
        orientationDegrees: Int,
        mirrorHorizontal: Boolean
    ) {
        try {
            val exif = ExifInterface(file.absolutePath)
            exif.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                toExifOrientation(orientationDegrees, mirrorHorizontal).toString()
            )
            exif.saveAttributes()
        } catch (_: Exception) {
        }
    }
}
