package com.bydcompanion.app

import android.content.Context

/** 坚果云 WebDAV 配置（仅存本机 SharedPreferences，密码为坚果云生成的「应用密码」）。 */
object JianguoyunConfig {
    const val DEFAULT_SERVER = "https://dav.jianguoyun.com/dav/"
    /** 充电记录路径沿用旧键名 remote_path，保持老用户配置兼容。 */
    const val DEFAULT_PATH = "BydCompanion/charges.json"
    const val DEFAULT_FUEL_PATH = "BydCompanion/fuel_records.json"
    const val DEFAULT_TRIPS_PATH = "BydCompanion/car_trips.json"

    data class Config(
        val server: String = DEFAULT_SERVER,
        val account: String = "",
        val password: String = "",
        val remotePath: String = DEFAULT_PATH,
        val fuelPath: String = DEFAULT_FUEL_PATH,
        val tripsPath: String = DEFAULT_TRIPS_PATH,
        val lastSyncAt: Long = 0L,
        val lastSyncMsg: String = ""
    ) {
        val isReady: Boolean get() = account.trim().isNotEmpty() && password.isNotEmpty()
    }

    private const val PREF = "jianguoyun_webdav"
    private const val K_SERVER = "server"
    private const val K_ACCOUNT = "account"
    private const val K_PASSWORD = "password"
    private const val K_PATH = "remote_path"
    private const val K_FUEL_PATH = "fuel_remote_path"
    private const val K_TRIPS_PATH = "trips_remote_path"
    private const val K_LAST_AT = "last_sync_at"
    private const val K_LAST_MSG = "last_sync_msg"

    private lateinit var sp: android.content.SharedPreferences

    fun init(ctx: Context) {
        if (!::sp.isInitialized) {
            sp = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        }
    }

    fun get(): Config = Config(
        server = sp.getString(K_SERVER, DEFAULT_SERVER) ?: DEFAULT_SERVER,
        account = sp.getString(K_ACCOUNT, "") ?: "",
        password = sp.getString(K_PASSWORD, "") ?: "",
        remotePath = sp.getString(K_PATH, DEFAULT_PATH)?.trim().takeUnless { it.isNullOrEmpty() } ?: DEFAULT_PATH,
        fuelPath = sp.getString(K_FUEL_PATH, DEFAULT_FUEL_PATH)?.trim().takeUnless { it.isNullOrEmpty() } ?: DEFAULT_FUEL_PATH,
        tripsPath = sp.getString(K_TRIPS_PATH, DEFAULT_TRIPS_PATH)?.trim().takeUnless { it.isNullOrEmpty() } ?: DEFAULT_TRIPS_PATH,
        lastSyncAt = sp.getLong(K_LAST_AT, 0L),
        lastSyncMsg = sp.getString(K_LAST_MSG, "") ?: ""
    )

    fun save(
        server: String, account: String, password: String, remotePath: String,
        fuelPath: String = DEFAULT_FUEL_PATH, tripsPath: String = DEFAULT_TRIPS_PATH
    ) {
        val old = get()
        val charge = remotePath.trim().ifEmpty { DEFAULT_PATH }
        val fuel = fuelPath.trim().ifEmpty { DEFAULT_FUEL_PATH }
        val trips = tripsPath.trim().ifEmpty { DEFAULT_TRIPS_PATH }
        sp.edit()
            .putString(K_SERVER, server.trim().ifEmpty { DEFAULT_SERVER })
            .putString(K_ACCOUNT, account.trim())
            .putString(K_PASSWORD, password.trim())
            .putString(K_PATH, charge)
            .putString(K_FUEL_PATH, fuel)
            .putString(K_TRIPS_PATH, trips)
            .apply()
        // 路径变化时清掉上传指纹，避免新路径因内容未变而被跳过
        if (old.remotePath.trim('/') != charge.trim('/') || old.fuelPath.trim('/') != fuel.trim('/')) {
            runCatching {
                CredentialManager.remove("charge_backup_hash")
                CredentialManager.remove("fuel_backup_hash")
            }
        }
    }

    fun clear() {
        sp.edit().clear().apply()
    }

    fun setLastSync(msg: String, at: Long = System.currentTimeMillis()) {
        sp.edit().putLong(K_LAST_AT, at).putString(K_LAST_MSG, msg).apply()
    }
}
