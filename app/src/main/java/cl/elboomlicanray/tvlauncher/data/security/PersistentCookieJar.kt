package cl.elboomlicanray.tvlauncher.data.security

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * CookieJar persistente en disco para OkHttp, cifrado mediante Android Keystore.
 *
 * - Acepta exclusivamente cookies de `elboom.cl` bajo HTTPS.
 * - Respeta todos los atributos RFC (name, value, domain, path, expiresAt, secure, httpOnly, hostOnly).
 * - Persiste de forma síncrona (`.commit()`) para resistir apagados bruscos del televisor.
 * - Nunca escribe valores de cookies en logs.
 */
@Singleton
class PersistentCookieJar @Inject constructor(
    @ApplicationContext private val context: Context,
    private val securityManager: TvDeviceSecurityManager
) : CookieJar {

    companion object {
        private const val TAG = "PersistentCookieJar"
        private const val PREFS_NAME = "elboom_tv_cookie_jar"
        private const val KEY_ENCRYPTED_COOKIES = "encrypted_cookies_json"
        private const val ALLOWED_DOMAIN = "elboom.cl"
        const val SESSION_COOKIE_NAME = "elboom_tv_device"
        private const val HOTEL_TV_PROBE_URL = "https://elboom.cl/api/hotel-tv"
    }

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val lock = Any()
    private val cookieCache: MutableList<Cookie> = mutableListOf()

    init {
        loadFromDiskAndMigrateIfNeeded()
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!isAllowedOrigin(url) || cookies.isEmpty()) return

        synchronized(lock) {
            val now = System.currentTimeMillis()
            var changed = false

            for (incoming in cookies) {
                if (!isAllowedDomain(incoming.domain)) continue

                // Reemplazar cualquier cookie previa con la misma identidad (name + domain + path)
                val removed = cookieCache.removeAll { existing ->
                    existing.name == incoming.name &&
                        existing.domain.equals(incoming.domain, ignoreCase = true) &&
                        existing.path == incoming.path
                }
                if (removed) changed = true

                // Solo guardar si no está expirada ni vacía
                if (incoming.value.isNotBlank() && incoming.expiresAt > now) {
                    cookieCache.add(incoming)
                    changed = true
                }
            }

            if (changed) {
                persistLocked()
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (!isAllowedOrigin(url)) return emptyList()

        synchronized(lock) {
            val now = System.currentTimeMillis()
            val expiredRemoved = cookieCache.removeAll { it.expiresAt <= now }
            if (expiredRemoved) {
                persistLocked()
            }
            return cookieCache.filter { it.matches(url) }
        }
    }

    /**
     * Verifica si existe una cookie `elboom_tv_device` vigente para `https://elboom.cl/api/hotel-tv`.
     */
    fun hasValidSessionCookie(): Boolean {
        val probeUrl = HOTEL_TV_PROBE_URL.toHttpUrl()
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val expiredRemoved = cookieCache.removeAll { it.expiresAt <= now }
            if (expiredRemoved) {
                persistLocked()
            }
            return cookieCache.any { cookie ->
                cookie.name == SESSION_COOKIE_NAME &&
                    cookie.value.isNotBlank() &&
                    cookie.expiresAt > now &&
                    cookie.matches(probeUrl)
            }
        }
    }

    /**
     * Elimina la cookie de sesión `elboom_tv_device` de memoria y disco.
     * Debe invocarse únicamente cuando el servidor responda HTTP 401 o al desvincular manualmente.
     */
    fun clearHotelTvCookies() {
        synchronized(lock) {
            val removed = cookieCache.removeAll { it.name == SESSION_COOKIE_NAME }
            if (removed) {
                persistLocked()
            }
        }
        securityManager.clearSession()
        Log.i(TAG, "Cookie de sesión elboom_tv_device eliminada de disco.")
    }

    private fun isAllowedOrigin(url: HttpUrl): Boolean {
        return url.isHttps && isAllowedDomain(url.host)
    }

    private fun isAllowedDomain(domain: String): Boolean {
        return domain.equals(ALLOWED_DOMAIN, ignoreCase = true) ||
            domain.endsWith(".$ALLOWED_DOMAIN", ignoreCase = true)
    }

    private fun loadFromDiskAndMigrateIfNeeded() {
        synchronized(lock) {
            cookieCache.clear()
            val now = System.currentTimeMillis()
            val encrypted = prefs.getString(KEY_ENCRYPTED_COOKIES, null)

            if (!encrypted.isNullOrBlank()) {
                val jsonStr = securityManager.decryptString(encrypted)
                if (!jsonStr.isNullOrBlank()) {
                    try {
                        val array = JSONArray(jsonStr)
                        for (i in 0 until array.length()) {
                            val obj = array.optJSONObject(i) ?: continue
                            val cookie = deserializeCookie(obj) ?: continue
                            if (cookie.expiresAt > now) {
                                cookieCache.add(cookie)
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Error deserializando cookies persistidas, limpiando store.", e)
                        cookieCache.clear()
                    }
                }
            }

            // Migración transparente desde versiones anteriores (v1.0.52-v1.0.54)
            val hasSession = cookieCache.any { it.name == SESSION_COOKIE_NAME && it.expiresAt > now }
            if (!hasSession) {
                val legacyValue = securityManager.getSessionCookie()
                if (!legacyValue.isNullOrBlank()) {
                    val migrated = Cookie.Builder()
                        .name(SESSION_COOKIE_NAME)
                        .value(legacyValue)
                        .domain(ALLOWED_DOMAIN)
                        .path("/api/hotel-tv")
                        .expiresAt(now + 365L * 24 * 60 * 60 * 1000)
                        .secure()
                        .httpOnly()
                        .build()
                    cookieCache.add(migrated)
                    persistLocked()
                    Log.i(TAG, "Sesión previa migrada a PersistentCookieJar.")
                }
            }
        }
    }

    private fun persistLocked() {
        try {
            val array = JSONArray()
            for (cookie in cookieCache) {
                array.put(serializeCookie(cookie))
            }
            val encrypted = securityManager.encryptString(array.toString())
            if (encrypted != null) {
                prefs.edit().putString(KEY_ENCRYPTED_COOKIES, encrypted).commit()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error persistiendo cookies en disco", e)
        }
    }

    private fun serializeCookie(cookie: Cookie): JSONObject {
        return JSONObject().apply {
            put("name", cookie.name)
            put("value", cookie.value)
            put("domain", cookie.domain)
            put("path", cookie.path)
            put("expiresAt", cookie.expiresAt)
            put("secure", cookie.secure)
            put("httpOnly", cookie.httpOnly)
            put("hostOnly", cookie.hostOnly)
        }
    }

    private fun deserializeCookie(obj: JSONObject): Cookie? {
        return try {
            val name = obj.optString("name", "")
            val value = obj.optString("value", "")
            val domain = obj.optString("domain", "")
            val path = obj.optString("path", "/")
            val expiresAt = obj.optLong("expiresAt", 0L)
            val secure = obj.optBoolean("secure", true)
            val httpOnly = obj.optBoolean("httpOnly", true)
            val hostOnly = obj.optBoolean("hostOnly", false)

            if (name.isBlank() || value.isBlank() || domain.isBlank()) return null

            val builder = Cookie.Builder()
                .name(name)
                .value(value)
                .path(path)
                .expiresAt(expiresAt)

            if (hostOnly) builder.hostOnlyDomain(domain) else builder.domain(domain)
            if (secure) builder.secure()
            if (httpOnly) builder.httpOnly()

            builder.build()
        } catch (_: Exception) {
            null
        }
    }
}
