package com.example.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.ByteArrayOutputStream
import kotlin.math.max

private const val TAG = "ImageMediaHelper"
private const val MAX_IMAGE_BYTES = 14 * 1024 * 1024 // 14 MB cap for 4GB RAM safety

object ImageMediaHelper {

    /**
     * Reliably decodes any gallery/SAF/PhotoPicker content URI on Android 8 (API 26)
     * through Android 16 (API 36) without opening the InputStream twice and always
     * produces a software ARGB_8888 Bitmap suitable for Firebase AI multimodal prompts.
     */
    fun decodeScaledBitmap(context: Context, uri: Uri, maxEdge: Int = 1024): Bitmap? {
        val rawBytes = readUriBytes(context, uri)
        if (rawBytes != null && rawBytes.isNotEmpty()) {
            return decodeBytesScaled(rawBytes, maxEdge)
        }
        // Secondary fallback via FileDescriptor for older Samsung Gallery content providers
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, bounds)
                val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, opts)?.ensureArgb8888()
            }
        } catch (e: Exception) {
            Log.e(TAG, "FileDescriptor decode failed for $uri", e)
            null
        }
    }

    /**
     * Saves a generated Bitmap to Pictures/PrometheusAI on Android 10+ (API 29+)
     * with zero storage permissions. Returns true on success.
     */
    fun saveToMediaStoreApi29Plus(context: Context, bitmap: Bitmap, title: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "$title.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/PrometheusAI"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val inserted = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return false
            resolver.openOutputStream(inserted)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: return false
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(inserted, values, null, null)
            true
        } catch (e: Exception) {
            Log.e(TAG, "MediaStore save failed", e)
            false
        }
    }

    /**
     * Writes a generated Bitmap to a user-chosen SAF URI (used on Android 8/9 via CreateDocument
     * so saving images requires zero WRITE_EXTERNAL_STORAGE permission).
     */
    fun writeBitmapToUri(context: Context, uri: Uri, bitmap: Bitmap): Boolean {
        return try {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Failed writing bitmap to $uri", e)
            false
        }
    }

    private fun readUriBytes(context: Context, uri: Uri): ByteArray? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_IMAGE_BYTES) {
                        Log.w(TAG, "Selected image exceeded $MAX_IMAGE_BYTES bytes; falling back to FD")
                        return null
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Stream read failed for $uri: ${e.message}")
            null
        }
    }

    private fun decodeBytesScaled(bytes: ByteArray, maxEdge: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.ensureArgb8888()
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "OOM decoding selected image", e)
            null
        } catch (e: Exception) {
            Log.e(TAG, "Failed decoding image bytes", e)
            null
        }
    }

    private fun computeInSampleSize(width: Int, height: Int, maxEdge: Int): Int {
        val longest = max(width, height).coerceAtLeast(1)
        var sample = 1
        while (longest / sample > maxEdge) {
            sample *= 2
        }
        return sample
    }

    private fun Bitmap.ensureArgb8888(): Bitmap {
        if (config == Bitmap.Config.ARGB_8888) return this
        val converted = copy(Bitmap.Config.ARGB_8888, false)
        recycle()
        return converted
    }
}
