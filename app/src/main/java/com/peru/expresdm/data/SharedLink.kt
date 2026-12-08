package com.peru.expresdm.data

import android.net.Uri
import com.peru.expresdm.BuildConfig

/**
 * Los enlaces que se comparten: `https://<web de Subo>/ruta/<id>`.
 *
 * Quien tiene la app instalada abre la ficha de ese micro; quien no, cae en la
 * web, que le enseña la misma línea.
 */
object SharedLink {

    private const val ROUTE_SEGMENT = "ruta"
    private const val TRIP_SEGMENT = "viaje"
    private const val INVITE_SEGMENT = "invita"

    /** Lo que puede tener un código de invitación (el servidor los da de 6, sin letras que se confundan). */
    private val INVITE_CODE = Regex("^[A-Za-z0-9]{4,16}$")

    /** El enlace a una ruta, o `null` si la app se compiló sin dirección de la web. */
    fun forRoute(routeId: String, webUrl: String = BuildConfig.WEB_URL): String? =
        webUrl.takeIf { it.isNotBlank() }?.let { "$it/$ROUTE_SEGMENT/${Uri.encode(routeId)}" }

    /**
     * El enlace a un viaje en vivo. Lo abre la web, no la app: quien lo recibe
     * no tiene por qué tener Subo.
     */
    fun forTrip(tripId: String, webUrl: String = BuildConfig.WEB_URL): String? =
        webUrl.takeIf { it.isNotBlank() }?.let { "$it/$TRIP_SEGMENT/${Uri.encode(tripId)}" }

    /**
     * El enlace para invitar a un amigo. Con la app instalada la abre (y se apunta
     * el código al entrar con la cuenta); sin ella, lo atiende la web.
     */
    fun forInvite(code: String, webUrl: String = BuildConfig.WEB_URL): String =
        "${webUrl.trimEnd('/')}/$INVITE_SEGMENT/${Uri.encode(code)}"

    /** El código de un enlace de invitación (`/invita/<código>`), en mayúsculas; `null` si es otra cosa. */
    fun inviteCodeOf(link: Uri?): String? {
        val segments = link?.pathSegments ?: return null
        if (segments.size != 2 || segments[0] != INVITE_SEGMENT) return null
        return segments[1].trim().takeIf { INVITE_CODE.matches(it) }?.uppercase()
    }

    /** El id de la ruta a la que apunta un enlace, o `null` si el enlace es de otra cosa. */
    fun routeIdOf(link: Uri?): String? {
        val segments = link?.pathSegments ?: return null
        if (segments.size != 2 || segments[0] != ROUTE_SEGMENT) return null
        return segments[1].takeIf { it.isNotBlank() }
    }
}
