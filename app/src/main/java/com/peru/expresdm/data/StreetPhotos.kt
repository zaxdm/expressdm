package com.peru.expresdm.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.peru.expresdm.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/**
 * Pregunta a Google si hay fotos de la calle cerca de un punto, para no abrir
 * la vista de calle en negro. Esa consulta (los "metadatos" de Street View) no
 * se cobra, pero pide una clave: STREET_VIEW_KEY en local.properties, limitada
 * en Google Cloud a esta app (paquete y huella SHA-1).
 *
 * Sin clave, sin conexión o si Google no contesta bien, se da por hecho que hay
 * fotos: la vista de calle se abre como siempre y Google dice lo que haya.
 */
object StreetPhotos {

    private const val TAG = "StreetPhotos"
    private const val RADIUS_METERS = 50
    private const val TIMEOUT_MS = 5_000

    suspend fun available(context: Context, latitude: Double, longitude: Double): Boolean {
        val key = BuildConfig.STREET_VIEW_KEY
        if (key.isBlank()) return true
        return withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                val location = String.format(Locale.US, "%.6f,%.6f", latitude, longitude)
                val url = URL(
                    "https://maps.googleapis.com/maps/api/streetview/metadata" +
                        "?location=$location&radius=$RADIUS_METERS&source=outdoor&key=$key"
                )
                connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = TIMEOUT_MS
                    readTimeout = TIMEOUT_MS
                    // Una clave limitada a una app Android pide saber qué app llama.
                    setRequestProperty("X-Android-Package", context.packageName)
                    signingSha1(context)?.let { setRequestProperty("X-Android-Cert", it) }
                }
                val status = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                    .optString("status")
                if (status != "OK" && status != "ZERO_RESULTS") Log.i(TAG, "Street View respondió $status")
                status != "ZERO_RESULTS"
            } catch (e: Exception) {
                Log.i(TAG, "No se pudo preguntar por las fotos de la calle", e)
                true
            } finally {
                connection?.disconnect()
            }
        }
    }

    /** La huella SHA-1 de la firma de la app, en mayúsculas y sin dos puntos, como la pide Google. */
    @Suppress("DEPRECATION")
    private fun signingSha1(context: Context): String? = runCatching {
        val manager = context.packageManager
        val signature = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners?.firstOrNull()
        } else {
            manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()
        } ?: return null
        MessageDigest.getInstance("SHA-1").digest(signature.toByteArray())
            .joinToString("") { "%02X".format(it) }
    }.getOrNull()
}
