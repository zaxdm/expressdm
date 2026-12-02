package com.peru.expresdm.voice

import android.app.Activity
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import com.peru.expresdm.R

/**
 * La isla de la voz: una pastilla negra pequeña que flota arriba, en el
 * centro, mientras se habla con Subo. Lleva la esfera en miniatura, una línea
 * con lo que se oye o se dice y una X para cortar.
 *
 * Como la de los iPhone, se pone en la franja de la barra de estado, encima de
 * la cámara: mientras se ve, los iconos del sistema se esconden (vuelven
 * deslizando hacia abajo) y al irse reaparecen.
 *
 * Vive sobre toda la ventana (no dentro de una pantalla), así que el mapa y el
 * asistente comparten la misma. Quien la enseña es su dueño: solo él la quita,
 * para que el mapa no apague la del asistente al terminar lo suyo.
 */
class VoiceIsland private constructor(activity: Activity) {

    private val window = activity.window
    private val host = activity.window.decorView as ViewGroup
    private val density = activity.resources.displayMetrics.density

    private val root: View = LayoutInflater.from(activity).inflate(R.layout.view_voice_island, host, false)
    private val orb: VoiceOrbView = root.findViewById(R.id.voiceIslandOrb)
    private val label: TextView = root.findViewById(R.id.voiceIslandText)
    private val close: ImageButton = root.findViewById(R.id.voiceIslandClose)

    private var owner: Any? = null
    private var onClose: (() -> Unit)? = null

    init {
        orb.compact = true
        root.isVisible = false
        // Las medidas salen del XML (44 dp de alto); aquí solo dónde va.
        val params = root.layoutParams as FrameLayout.LayoutParams
        params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        host.addView(root, params)
        close.setOnClickListener { onClose?.invoke() }
    }

    /** Sale (o cambia) la isla con [text]. [onClose] es lo que hace la X. */
    fun show(owner: Any, mode: VoiceOrbView.Mode, text: CharSequence, onClose: () -> Unit) {
        this.owner = owner
        this.onClose = onClose
        orb.mode = mode
        setText(text, mode)
        placeInStatusBar()
        hideStatusBar(true)
        root.animate().cancel()
        if (!root.isVisible || root.alpha < 1f) {
            // Nace pequeña desde arriba y se abre con un rebote, como la de los iPhone.
            if (!root.isVisible) root.alpha = 0f
            root.isVisible = true
            root.scaleX = 0.55f
            root.scaleY = 0.7f
            root.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(320).setInterpolator(OvershootInterpolator(1.6f)).start()
        }
    }

    /** Lo que se va oyendo o diciendo. Al escuchar se ve el final de la frase, que es lo nuevo. */
    fun setText(text: CharSequence, mode: VoiceOrbView.Mode = orb.mode) {
        label.ellipsize = if (mode == VoiceOrbView.Mode.LISTENING) TextUtils.TruncateAt.START else TextUtils.TruncateAt.END
        label.text = text
    }

    fun setLevel(level: Float) = orb.setLevel(level)

    fun pulse() = orb.pulse()

    /** La quita, si sigue siendo de [owner]. */
    fun hide(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        onClose = null
        if (!root.isVisible) return
        root.animate().alpha(0f).scaleX(0.6f).scaleY(0.7f).setDuration(180)
            .setInterpolator(null)
            .withEndAction {
                if (this.owner == null) {
                    root.isVisible = false
                    hideStatusBar(false)
                }
            }
            .start()
    }

    /**
     * En medio de la barra de estado, sobre la cámara. Si la barra es más baja
     * que la isla, la isla asoma un poco por debajo, nunca por encima del borde.
     */
    private fun placeInStatusBar() {
        val status = ViewCompat.getRootWindowInsets(host)
            ?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars())?.top ?: 0
        val height = root.layoutParams.height.takeIf { it > 0 } ?: (44 * density).toInt()
        val gap = (3 * density).toInt()
        val wanted = maxOf(gap, (status - height) / 2)
        val params = root.layoutParams as FrameLayout.LayoutParams
        if (params.topMargin != wanted) {
            params.topMargin = wanted
            root.layoutParams = params
        }
    }

    /** Esconde los iconos del sistema mientras está la isla, para que no se pinten encima. */
    private fun hideStatusBar(hide: Boolean) {
        val controller = WindowCompat.getInsetsController(window, host)
        if (hide) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
    }

    companion object {
        /**
         * La isla de esta ventana; se crea la primera vez.
         *
         * Al cambiar el tema (o el idioma) Android recrea la actividad pero
         * reutiliza la misma DecorView, a la que le quita todas sus hijas: la
         * isla guardada en la etiqueta seguiría ahí con la pastilla suelta, y
         * solo se escondería la barra de estado. Por eso, si la guardada ya no
         * está montada en esta ventana, se hace una nueva.
         */
        fun of(activity: Activity): VoiceIsland {
            val decor = activity.window.decorView
            val saved = decor.getTag(R.id.voiceIsland) as? VoiceIsland
            if (saved != null && saved.root.parent === decor && saved.window === activity.window) return saved
            return VoiceIsland(activity).also { decor.setTag(R.id.voiceIsland, it) }
        }
    }
}
