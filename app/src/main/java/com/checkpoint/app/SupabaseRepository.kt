package com.checkpoint.app

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Minimal Supabase Auth + REST client. Uses only the public publishable key. */
object SupabaseRepository {
    private const val PROJECT_URL = "https://lieqswvhjyoyzcmgeyft.supabase.co"
    private const val PUBLISHABLE_KEY = "sb_publishable_oOr-yNF1bCY9iN4Let5yhg_ibBkm7GA"
    private const val PREFS = "so_cloud_session"
    private const val ACCESS = "access_token"
    private const val REFRESH = "refresh_token"
    private const val USER_ID = "user_id"
    private const val EMAIL = "email"

    data class Account(val userId: String, val email: String)

    fun currentAccount(context: Context): Account? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val id = p.getString(USER_ID, null) ?: return null
        return Account(id, p.getString(EMAIL, "") ?: "")
    }

    fun signUp(context: Context, email: String, password: String, displayName: String): String {
        val body = JSONObject().put("email", email).put("password", password)
            .put("data", JSONObject().put("display_name", displayName))
        val result = request("/auth/v1/signup", "POST", body, authenticated = false)
        val session = result.optJSONObject("session")
        val user = result.optJSONObject("user") ?: result
        val id = user.optString("id")
        if (session != null && id.isNotBlank()) saveSession(context, session, id, email)
        return if (session == null) "Проверь почту и подтверди регистрацию, затем войди в аккаунт." else "Аккаунт создан."
    }

    fun signIn(context: Context, email: String, password: String): String {
        val result = request("/auth/v1/token?grant_type=password", "POST",
            JSONObject().put("email", email).put("password", password), authenticated = false)
        val user = result.optJSONObject("user") ?: throw IllegalStateException("Сервер не вернул данные пользователя")
        val id = user.optString("id")
        if (id.isBlank()) throw IllegalStateException("Не удалось получить ID пользователя")
        saveSession(context, result, id, email)
        return "Вход выполнен."
    }

    fun signOut(context: Context) {
        val token = accessToken(context)
        if (!token.isNullOrBlank()) {
            try { request("/auth/v1/logout", "POST", JSONObject(), authenticated = true, context = context) }
            catch (_: Exception) { }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun importGuestSummary(context: Context, stats: JSONObject) {
        val account = currentAccount(context) ?: return
        val payload = JSONObject().put("legacy_stats", stats)
        request("/rest/v1/profiles?id=eq.${account.userId}", "PATCH", payload, context = context,
            extraHeaders = mapOf("Prefer" to "return=minimal"))
    }

    fun uploadRun(context: Context, runId: String, durationMs: Long, penaltyMs: Long,
                  checkpoints: Int, total: Int, status: String, runData: JSONObject,
                  startedAt: Long, completedAt: Long) {
        val account = currentAccount(context) ?: return
        val body = JSONObject().put("user_id", account.userId).put("client_run_id", runId)
            .put("duration_ms", durationMs).put("penalty_ms", penaltyMs)
            .put("checkpoints_completed", checkpoints).put("total_checkpoints", total)
            .put("status", status).put("run_data", runData)
            .put("started_at", if (startedAt > 0) java.time.Instant.ofEpochMilli(startedAt).toString() else JSONObject.NULL)
            .put("completed_at", if (completedAt > 0) java.time.Instant.ofEpochMilli(completedAt).toString() else JSONObject.NULL)
        request("/rest/v1/runs?on_conflict=user_id,client_run_id", "POST", body, context = context,
            extraHeaders = mapOf("Prefer" to "resolution=ignore-duplicates,return=minimal"))
    }

    fun uploadAchievements(context: Context, keys: Set<String>) {
        val account = currentAccount(context) ?: return
        keys.forEach { key ->
            val body = JSONObject().put("user_id", account.userId).put("achievement_id", key)
            request("/rest/v1/user_achievements?on_conflict=user_id,achievement_id", "POST", body,
                context = context, extraHeaders = mapOf("Prefer" to "resolution=ignore-duplicates,return=minimal"))
        }
    }

    fun uploadSettings(context: Context, settings: JSONObject) {
        val account = currentAccount(context) ?: return
        val body = JSONObject().put("user_id", account.userId).put("settings", settings)
        request("/rest/v1/user_settings?on_conflict=user_id", "POST", body, context = context,
            extraHeaders = mapOf("Prefer" to "resolution=merge-duplicates,return=minimal"))
    }

    private fun saveSession(context: Context, response: JSONObject, userId: String, email: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(ACCESS, response.optString("access_token"))
            .putString(REFRESH, response.optString("refresh_token"))
            .putString(USER_ID, userId).putString(EMAIL, email).apply()
    }

    private fun accessToken(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(ACCESS, null)

    private fun request(path: String, method: String, body: JSONObject?, authenticated: Boolean = true,
                        context: Context? = null, extraHeaders: Map<String, String> = emptyMap()): JSONObject {
        val connection = (URL(PROJECT_URL + path).openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.setRequestProperty("apikey", PUBLISHABLE_KEY)
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Content-Type", "application/json")
            if (authenticated) {
                val token = context?.let(::accessToken)
                    ?: throw IllegalStateException("Сначала войдите в аккаунт")
                if (token.isBlank()) throw IllegalStateException("Сессия истекла. Войдите снова.")
                connection.setRequestProperty("Authorization", "Bearer $token")
            } else {
                connection.setRequestProperty("Authorization", "Bearer $PUBLISHABLE_KEY")
            }
            extraHeaders.forEach { (k, v) -> connection.setRequestProperty(k, v) }
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val message = try { JSONObject(text).optString("msg").ifBlank { JSONObject(text).optString("message") } } catch (_: Exception) { text }
                throw IllegalStateException(message.ifBlank { "Ошибка сервера ($code)" })
            }
            return if (text.isBlank()) JSONObject() else try { JSONObject(text) } catch (_: Exception) { JSONObject() }
        } finally { connection.disconnect() }
    }
}
