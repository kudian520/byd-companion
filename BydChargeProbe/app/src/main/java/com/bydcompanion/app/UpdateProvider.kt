package com.bydcompanion.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/**
 * 应用内更新安装包的内容提供器（零 androidx 依赖）。
 * 只开放 cacheDir 下的 apk，供系统安装器通过 content:// URI 读取。
 */
class UpdateProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context ?: throw FileNotFoundException("no context")
        val name = uri.lastPathSegment
        if (name == null || !name.endsWith(".apk", ignoreCase = true)) {
            throw FileNotFoundException("invalid update uri: $uri")
        }
        val cacheDir = ctx.cacheDir.canonicalFile
        val file = File(cacheDir, name).canonicalFile
        if (file.parentFile != cacheDir || !file.isFile) {
            throw FileNotFoundException("file not allowed: $name")
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri, projection: Array<String>?, selection: String?,
        selectionArgs: Array<String>?, sortOrder: String?
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0
    override fun update(
        uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?
    ): Int = 0

    companion object {
        fun authority(ctx: Context): String = "${ctx.packageName}.updateprovider"

        fun uriFor(ctx: Context, file: File): Uri =
            Uri.parse("content://${authority(ctx)}/update/${file.name}")
    }
}
