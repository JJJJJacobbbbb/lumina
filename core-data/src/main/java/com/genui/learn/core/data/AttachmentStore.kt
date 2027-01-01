package com.genui.learn.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

class AttachmentStore(
    private val context: Context,
    private val attachmentDao: AttachmentDao,
) {
    private val dir: File by lazy {
        File(context.filesDir, "attachments").apply { mkdirs() }
    }
    private val ephemeralDir: File by lazy {
        File(context.cacheDir, "ephemeral_attachments").apply { mkdirs() }
    }
    private val ephemeralMap = ConcurrentHashMap<String, AttachmentEntity>()
    private val base64Cache = LruCache<String, Pair<String, String>>(16)

    suspend fun saveBitmap(
        bitmap: Bitmap,
        maxEdgePx: Int = 1600,
        ephemeral: Boolean = false,
    ): AttachmentEntity = withContext(Dispatchers.IO) {
        val scaled = scaleDown(bitmap, maxEdgePx)
        try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 86, out)
            val bytes = out.toByteArray()
            saveBytes(bytes, "image/jpeg", scaled.width, scaled.height, ephemeral = ephemeral)
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) {
                scaled.recycle()
            }
        }
    }

    suspend fun saveFromUri(
        uri: Uri,
        maxEdgePx: Int = 1600,
        ephemeral: Boolean = false,
    ): AttachmentEntity? = withContext(Dispatchers.IO) {
        val bmp = decodeBitmapFromUri(uri, maxEdgePx) ?: return@withContext null
        try {
            saveBitmap(bmp, maxEdgePx, ephemeral = ephemeral)
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    fun getEphemeralAttachments(hashes: List<String>): List<AttachmentEntity> =
        hashes.mapNotNull { ephemeralMap[it] }

    fun clearEphemeralAttachments() {
        val keys = ephemeralMap.keys.toList()
        ephemeralMap.clear()
        synchronized(base64Cache) {
            keys.forEach { base64Cache.remove(it) }
        }
        val target = File(context.cacheDir, "ephemeral_attachments")
        if (target.exists()) {
            target.deleteRecursively()
        }
    }

    private fun decodeBitmapFromUri(uri: Uri, maxEdgePx: Int): Bitmap? {
        // Primary path on Android 9+ (API 28+): ImageDecoder handles HEIF/HEIC, WEBP, 10-bit HDR,
        // EXIF orientation, and Android 14/15 Photo Picker URIs in a single pass.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val rawW = info.size.width
                    val rawH = info.size.height
                    val longest = maxOf(rawW, rawH)
                    if (longest > maxEdgePx && rawW > 0 && rawH > 0) {
                        val ratio = maxEdgePx.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            (rawW * ratio).toInt().coerceAtLeast(1),
                            (rawH * ratio).toInt().coerceAtLeast(1),
                        )
                    }
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }

        // Single-read fallback: read bytes once so Photo Picker / transient streams are never opened twice.
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull() ?: return null
        if (bytes.isEmpty()) return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxEdgePx)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
    }

    private fun calculateInSampleSize(rawW: Int, rawH: Int, maxEdgePx: Int): Int {
        if (rawW <= 0 || rawH <= 0) return 1
        var sample = 1
        var longest = maxOf(rawW, rawH)
        while (longest / 2 >= maxEdgePx) {
            sample *= 2
            longest /= 2
        }
        return sample
    }

    private suspend fun saveBytes(
        bytes: ByteArray,
        mimeType: String,
        width: Int,
        height: Int,
        ephemeral: Boolean,
    ): AttachmentEntity {
        val hash = sha256Hex(bytes)
        if (ephemeral) {
            ephemeralMap[hash]?.let { existing ->
                if (File(existing.localPath).exists()) return existing
            }
            if (!ephemeralDir.exists()) ephemeralDir.mkdirs()
            val file = File(ephemeralDir, "$hash.jpg")
            file.writeBytes(bytes)
            val entity = AttachmentEntity(
                sha256 = hash,
                mimeType = mimeType,
                localPath = file.absolutePath,
                width = width,
                height = height,
                sizeBytes = bytes.size.toLong(),
                createdAt = System.currentTimeMillis(),
            )
            ephemeralMap[hash] = entity
            return entity
        }
        attachmentDao.getByHash(hash)?.let { existing ->
            if (File(existing.localPath).exists()) return existing
        }
        val file = File(dir, "$hash.jpg")
        file.writeBytes(bytes)
        val entity = AttachmentEntity(
            sha256 = hash,
            mimeType = mimeType,
            localPath = file.absolutePath,
            width = width,
            height = height,
            sizeBytes = bytes.size.toLong(),
            createdAt = System.currentTimeMillis(),
        )
        attachmentDao.insert(entity)
        return entity
    }

    suspend fun readBase64(hash: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        synchronized(base64Cache) { base64Cache.get(hash) }?.let { return@withContext it }
        val entity = ephemeralMap[hash] ?: attachmentDao.getByHash(hash) ?: return@withContext null
        val file = File(entity.localPath)
        if (!file.exists()) return@withContext null
        val b64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
        val pair = entity.mimeType to b64
        synchronized(base64Cache) { base64Cache.put(hash, pair) }
        pair
    }

    suspend fun deleteAttachment(hash: String) = withContext(Dispatchers.IO) {
        ephemeralMap.remove(hash)
        synchronized(base64Cache) { base64Cache.remove(hash) }
        val entity = attachmentDao.getByHash(hash) ?: return@withContext
        val root = runCatching { dir.canonicalFile }.getOrNull()
        val target = runCatching { File(entity.localPath).canonicalFile }.getOrNull()
        if (root != null && target != null && target.path.startsWith(root.path + File.separator)) {
            runCatching { target.delete() }
        }
        attachmentDao.deleteByHash(hash)
    }

    private fun scaleDown(src: Bitmap, maxEdge: Int): Bitmap {
        val w = src.width
        val h = src.height
        val longest = maxOf(w, h)
        if (longest <= maxEdge) return src
        val ratio = maxEdge.toFloat() / longest.toFloat()
        return Bitmap.createScaledBitmap(src, (w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1), true)
    }

    companion object {
        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
