package de.faserf.ecosystem.config

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Shared AES256-GCM EncryptedSharedPreferences factory with safe fallback.
 */
object EncryptedPrefsFactory {
    fun create(context: Context, name: String): SharedPreferences {
        val app = context.applicationContext
        return runCatching {
            val masterKey = MasterKey.Builder(app)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                app,
                name,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.getOrElse {
            app.getSharedPreferences("${name}_fallback", Context.MODE_PRIVATE)
        }
    }
}
