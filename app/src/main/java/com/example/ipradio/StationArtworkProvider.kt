package com.example.ipradio

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException

/**
 * Serves the built-in station logos as content:// URIs.
 *
 * The redesigned Android Auto (18.3) tints android.resource:// artwork in browse lists, so
 * bitmap logos render as solid squares there. Content URIs are shown as images.
 */
class StationArtworkProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
        if (mode != "r") throw SecurityException("Station artwork is read-only.")
        val context = context ?: throw FileNotFoundException(uri.toString())
        val segments = uri.pathSegments
        if (segments.size == 3 && segments[0] == COVER_PATH) return openCover(context, segments[1], segments[2])
        // Logo URIs are /<version>/<name>; the version changes with every app update.
        val name = uri.lastPathSegment?.takeIf { segments.size in 1..2 && it.startsWith(LOGO_PREFIX) }
            ?: throw FileNotFoundException(uri.toString())
        return openLogo(context, name)
    }

    private fun openLogo(context: Context, name: String): AssetFileDescriptor {
        @Suppress("DiscouragedApi")
        val id = context.resources.getIdentifier(name, "drawable", context.packageName)
        if (id == 0) throw FileNotFoundException(name)
        // Image resources are stored uncompressed in the APK, so they open as file descriptors.
        return context.resources.openRawResourceFd(id) ?: throw FileNotFoundException(name)
    }

    /** Song artwork with the station logo drawn in a corner; falls back to the plain logo. */
    private fun openCover(context: Context, key: String, logo: String): AssetFileDescriptor {
        if (!logo.startsWith(LOGO_PREFIX) || !key.all { it in '0'..'9' || it in 'a'..'f' }) {
            throw FileNotFoundException(key)
        }
        val file = CoverBadge.file(context, key) ?: return openLogo(context, logo)
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        return AssetFileDescriptor(descriptor, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
    }

    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?,
        selectionArgs: Array<out String>?) = 0

    companion object {
        private const val LOGO_PREFIX = "station_"
        private const val COVER_PATH = "cover"

        fun coverUri(packageName: String, key: String, logo: String): Uri =
            Uri.Builder().scheme("content").authority("$packageName.artwork")
                .appendPath(COVER_PATH).appendPath(key).appendPath(logo).build()

        @Volatile
        private var version: Long? = null

        /**
         * Changes whenever the app is installed or updated. Android Auto caches artwork by URI,
         * so the version keeps it from showing a replaced logo.
         */
        fun version(context: Context): Long = version
            ?: context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
                .also { version = it }

        fun uri(context: Context, resourceName: String): Uri? =
            if (resourceName.startsWith(LOGO_PREFIX)) {
                Uri.Builder().scheme("content").authority("${context.packageName}.artwork")
                    .appendPath(version(context).toString()).appendPath(resourceName).build()
            } else null
    }
}
