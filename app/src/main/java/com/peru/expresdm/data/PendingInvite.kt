package com.peru.expresdm.data

import android.content.Context
import androidx.core.content.edit
import com.peru.expresdm.data.net.ApiClient
import com.peru.expresdm.data.net.ApiResult
import org.json.JSONObject

/**
 * El código del amigo que invitó a este teléfono, desde que se abre su enlace hasta
 * que se entra con una cuenta. Entonces se manda al servidor y los dos ganan una
 * semana de Premium. Si el servidor no lo acepta (cuenta vieja, código propio…), se
 * olvida: siempre se puede escribir a mano en la hoja de Premium.
 */
object PendingInvite {

    private const val PREFS = "pending_invite"
    private const val KEY_CODE = "code"

    fun save(context: Context, code: String) {
        prefs(context).edit { putString(KEY_CODE, code) }
    }

    fun has(context: Context): Boolean = prefs(context).getString(KEY_CODE, null) != null

    /**
     * Manda el código guardado con la sesión [token]. `true` si los dos ganaron la
     * semana; `false` si no había código o no valió (se borra igual). `null` si no
     * hubo conexión: el código se queda para la próxima vez.
     */
    suspend fun claim(context: Context, token: String): Boolean? {
        val code = prefs(context).getString(KEY_CODE, null) ?: return false
        val result = ApiClient.post("/api/premium/referral", JSONObject().put("code", code), token)
        if (result is ApiResult.Failure && result.reason == com.peru.expresdm.data.net.ApiFailure.NETWORK) return null
        prefs(context).edit { remove(KEY_CODE) }
        return result is ApiResult.Success
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
