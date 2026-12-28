package com.bydcompanion.app

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

/**
 * 向「充电通知模拟器」提供最近一次通知回执的只读查询接口。
 * 模拟器在前台主动 query 读取，避免 ColorOS 冻结进程时拦截跨应用广播导致误报「未收到回执」。
 * 仅暴露通知方向、电量与文案摘要，不含任何车辆凭据。
 */
class AckProvider : ContentProvider() {
    companion object {
        const val AUTHORITY = "com.bydcompanion.app.ack"
        val URI_LATEST: Uri = Uri.parse("content://$AUTHORITY/latest")
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?
    ): Cursor? {
        val c = context ?: return null
        CredentialManager.init(c)
        val at = CredentialManager.get("ack_at", "0").toLongOrNull() ?: 0L
        if (at <= 0L) return null
        return MatrixCursor(arrayOf("reason", "dir", "soc", "pkg", "text", "at")).apply {
            addRow(
                arrayOf(
                    CredentialManager.get("ack_reason"),
                    CredentialManager.get("ack_dir"),
                    CredentialManager.get("ack_soc", "-1.0"),
                    CredentialManager.get("ack_pkg"),
                    CredentialManager.get("ack_text"),
                    at.toString()
                )
            )
        }
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.item/vnd.bydcompanion.ack"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<String>?
    ): Int = 0
}
