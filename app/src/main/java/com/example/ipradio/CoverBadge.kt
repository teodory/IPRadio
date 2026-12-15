package com.example.ipradio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.math.min

/**
 * Draws the station logo in the top-right corner of song artwork, so the station stays visible
 * in Android Auto. Android Auto draws its own app badge in the bottom-right corner.
 */
internal object CoverBadge {
    private const val OUTPUT_SIZE = 600
    private const val BADGE_SIZE = 0.26f
    private const val BADGE_MARGIN = 0.045f
    private const val BADGE_CORNER_RADIUS = 0.22f
    private const val MAX_DOWNLOAD_BYTES = 8 * 1024 * 1024
    private const val MAX_SOURCES = 64
    private const val CACHE_DIRECTORY = "cover"
    private const val MAX_CACHED_COVERS = 40

    private class Source(val url: String?, val data: ByteArray?, val logo: String) {
        /** Set when composing failed, so waiting requests do not download the cover again. */
        @Volatile
        var failed = false
    }

    // The provider is exported, so it composes only artwork the service registered.
    private val sources = object : LinkedHashMap<String, Source>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Source>) = size > MAX_SOURCES
    }

    fun register(url: String?, data: ByteArray?, logo: String, logoVersion: Long): String {
        val digest = MessageDigest.getInstance("SHA-256")
        url?.let { digest.update(it.toByteArray()) }
        data?.let(digest::update)
        digest.update("|$logo|$logoVersion".toByteArray())
        val key = digest.digest().take(16).joinToString("") { "%02x".format(it) }
        // The same song is registered on every metadata update; keep one source per key, it is the key's lock.
        // A failed source is replaced, so a later metadata update tries again.
        synchronized(sources) {
            if (sources[key]?.failed != false) sources[key] = Source(url, data, logo)
        }
        return key
    }

    /**
     * Returns the composed cover for [key] from the cache, composing it first if needed, or null when
     * the key or the artwork is unavailable. Android Auto requests the same artwork several times at once;
     * the cover is downloaded and composed only once.
     */
    fun file(context: Context, key: String): File? {
        val directory = File(context.cacheDir, CACHE_DIRECTORY)
        val file = File(directory, "$key.jpg")
        if (file.exists()) return file
        val source = synchronized(sources) { sources[key] } ?: return null
        synchronized(source) {
            if (file.exists()) return file
            if (source.failed) return null
            val bytes = compose(context, source)
            if (bytes == null) {
                source.failed = true
                return null
            }
            directory.mkdirs()
            val temporary = File(directory, "$key.tmp")
            temporary.writeBytes(bytes)
            temporary.renameTo(file)
            directory.listFiles()?.sortedByDescending(File::lastModified)?.drop(MAX_CACHED_COVERS)
                ?.forEach(File::delete)
            return file
        }
    }

    private fun compose(context: Context, source: Source): ByteArray? {
        val coverBytes = source.data ?: source.url?.let(::download) ?: return null
        val cover = decode(coverBytes) ?: return null
        @Suppress("DiscouragedApi")
        val logoId = context.resources.getIdentifier(source.logo, "drawable", context.packageName)
        val logo = BitmapFactory.decodeResource(context.resources, logoId) ?: return null
        val output = draw(cover, logo)
        return ByteArrayOutputStream().use { stream ->
            output.compress(Bitmap.CompressFormat.JPEG, 90, stream)
            stream.toByteArray()
        }
    }

    private fun draw(cover: Bitmap, logo: Bitmap): Bitmap {
        val n = OUTPUT_SIZE
        val output = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val filter = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

        val side = min(cover.width, cover.height)
        val left = (cover.width - side) / 2
        val top = (cover.height - side) / 2
        canvas.drawBitmap(cover, Rect(left, top, left + side, top + side), Rect(0, 0, n, n), filter)

        val badge = n * BADGE_SIZE
        val margin = n * BADGE_MARGIN
        val rect = RectF(n - margin - badge, margin, n - margin, margin + badge)
        val radius = badge * BADGE_CORNER_RADIUS
        val outline = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }

        val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            setShadowLayer(n * 0.018f, 0f, n * 0.005f, Color.argb(110, 0, 0, 0))
        }
        canvas.drawPath(outline, plate)

        // Logos with transparency sit inside the plate; opaque logos fill the shape.
        val inset = if (logo.hasAlpha()) badge * 0.1f else 0f
        canvas.save()
        canvas.clipPath(outline)
        canvas.drawBitmap(logo, null, RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset), filter)
        canvas.restore()
        return output
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (min(bounds.outWidth, bounds.outHeight) / (sample * 2) >= OUTPUT_SIZE) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun download(url: String): ByteArray? {
        var target = URL(url)
        repeat(4) {
            if (target.protocol != "http" && target.protocol != "https") return null
            val connection = target.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 5_000
                connection.readTimeout = 10_000
                connection.instanceFollowRedirects = false
                val code = connection.responseCode
                if (code in 300..399) {
                    target = URL(target, connection.getHeaderField("Location") ?: return null)
                    return@repeat
                }
                if (code != HttpURLConnection.HTTP_OK) return null
                return connection.inputStream.use { input ->
                    val buffer = ByteArrayOutputStream()
                    val chunk = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(chunk)
                        if (read < 0) break
                        buffer.write(chunk, 0, read)
                        if (buffer.size() > MAX_DOWNLOAD_BYTES) return null
                    }
                    buffer.toByteArray()
                }
            } catch (_: IOException) {
                return null
            } finally {
                connection.disconnect()
            }
        }
        return null
    }
}
