package com.bydcompanion.app

import android.content.Context

/** 极简凭据存储（仅保存扫码令牌，不保存账号密码）。 */
object CredentialManager {
    const val BLE_WATCH_VIN = "ble_watch_vin"
    const val BYD_VIN = "byd_vin"

    private lateinit var sp: android.content.SharedPreferences

    fun init(context: Context) {
        if (!::sp.isInitialized) {
            sp = context.applicationContext.getSharedPreferences("charge_probe", Context.MODE_PRIVATE)
        }
    }

    fun put(key: String, value: String) {
        if (::sp.isInitialized) sp.edit().putString(key, value).apply()
    }

    fun get(key: String, default: String = ""): String =
        if (::sp.isInitialized) sp.getString(key, default) ?: default else default

    fun remove(key: String) {
        if (::sp.isInitialized) sp.edit().remove(key).apply()
    }

    fun normMac(s: String): String = s.trim().uppercase().replace("-", ":")
}
