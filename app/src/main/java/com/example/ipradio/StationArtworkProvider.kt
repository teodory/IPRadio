package com.example.ipradio

import android.content.ContentProvider
import android.content.ContentValues
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.net.Uri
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
        val name = uri.lastPathSegment?.takeIf { uri.pathSegments.size == 1 && it.startsWith(LOGO_PREFIX) }
            ?: throw FileNotFoundException(uri.toString())
        @Suppress("DiscouragedApi")
        val id = context.resources.getIdentifier(name, "drawable", context.packageName)
        if (id == 0) throw FileNotFoundException(uri.toString())
        // Image resources are stored uncompressed in the APK, so they open as file descriptors.
        return context.resources.openRawResourceFd(id) ?: throw FileNotFoundException(uri.toString())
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

        fun uri(packageName: String, resourceName: String): Uri? =
            if (resourceName.startsWith(LOGO_PREFIX)) {
                Uri.Builder().scheme("content").authority("$packageName.artwork")
                    .appendPath(resourceName).build()
            } else null
    }
}
