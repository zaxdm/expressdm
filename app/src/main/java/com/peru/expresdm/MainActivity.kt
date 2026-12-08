package com.peru.expresdm

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.NavigationUI
import androidx.navigation.ui.setupWithNavController
import com.peru.expresdm.data.AppUpdates
import com.peru.expresdm.data.Premium
import com.peru.expresdm.data.RouteRepository
import com.peru.expresdm.data.SavedRoutes
import com.peru.expresdm.data.SharedLink
import com.peru.expresdm.data.PendingInvite
import com.peru.expresdm.data.net.AccountRepository
import com.peru.expresdm.databinding.ActivityMainBinding
import com.peru.expresdm.tracking.ArrivalAlarmService
import com.peru.expresdm.tracking.BackgroundAccess
import com.peru.expresdm.tracking.PremiumNotifier
import com.peru.expresdm.tracking.PushRegistration
import com.peru.expresdm.tracking.UpdateWatchWorker
import com.peru.expresdm.ui.UpdatePrompt
import com.peru.expresdm.ui.account.PremiumSheet
import com.peru.expresdm.ui.assistant.AssistantSheet
import com.peru.expresdm.ui.routes.REQUEST_OPEN_ASSISTANT
import com.peru.expresdm.ui.routes.REQUEST_FROM_WIDGET
import com.peru.expresdm.ui.routes.RouteDetailFragment
import com.peru.expresdm.widget.Widgets
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Única Activity de la app: aloja el grafo de navegación y la barra inferior.
 *
 * Con NavigationUI, cada pestaña reutiliza su destino en lugar de apilar
 * pantallas nuevas, así que el botón atrás se comporta como se espera.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var navController: NavController
    private lateinit var navHost: NavHostFragment

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // adb shell am start -n <paquete>/com.peru.expresdm.MainActivity --ez debug_premium true
        if (BuildConfig.DEBUG) {
            Premium.debugForced = intent.getBooleanExtra(EXTRA_DEBUG_PREMIUM, Premium.debugForced)
            // … --ez debug_update true: ofrece la versión de la web como si esta fuera vieja.
            AppUpdates.debugPretendOld = intent.getBooleanExtra(EXTRA_DEBUG_UPDATE, AppUpdates.debugPretendOld)
            // … --es debug_pin_widget search|voice|trip|alerts: pide al lanzador poner ese widget.
            intent.getStringExtra(EXTRA_DEBUG_PIN_WIDGET)?.let { Widgets.requestPin(this, it) }
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        navHost = supportFragmentManager
            .findFragmentById(R.id.navHost) as NavHostFragment
        navController = navHost.navController

        binding.bottomNav.setupWithNavController(navController)
        setUpAssistantTab()

        // Las pantallas secundarias (ajustes, soporte, ficha del micro, nueva ruta) ocupan todo el alto.
        navController.addOnDestinationChangedListener { _, destination, _ ->
            val visibility = if (destination.id in TOP_LEVEL_DESTINATIONS) View.VISIBLE else View.GONE
            binding.bottomNav.visibility = visibility
            binding.navDivider.visibility = visibility
        }

        applyWindowInsets()

        // Al girar la pantalla el enlace ya se atendió: la ficha sigue abierta.
        if (savedInstanceState == null) openSharedRoute(intent)
        if (savedInstanceState == null) openInvite(intent)
        if (savedInstanceState == null) openPremium(intent)
        if (savedInstanceState == null) openFromWidget(intent)

        // Premium y el permiso de administrador se activan en el servidor: al
        // abrir la app se pregunta cómo está la cuenta.
        if (savedInstanceState == null) lifecycleScope.launch { AccountRepository.refresh() }

        if (savedInstanceState == null) offerUpdate(asked = intent.getBooleanExtra(UpdateWatchWorker.EXTRA_OFFER_UPDATE, false))

        // Al activar un aviso de bajada se pide, una vez, que el teléfono no
        // cierre la app por ahorrar batería: sin eso el aviso no llega.
        lifecycleScope.launch {
            ArrivalAlarmService.state.map { it.target != null }.distinctUntilChanged()
                .collect { watching -> if (watching) BackgroundAccess.askOnce(this@MainActivity) }
        }

        // Al entrar o salir de la cuenta, el servidor sabe de quién es este
        // teléfono: así no le avisa a alguien de su propia alerta.
        lifecycleScope.launch {
            AccountRepository.session.map { it?.token }.distinctUntilChanged().drop(1)
                .collect { PushRegistration.sync(this@MainActivity) }
        }

        // Si el servidor dejó de aceptar la sesión (se cambió la contraseña en
        // otro teléfono), ya se cerró: se dice por qué y que vuelva a entrar.
        lifecycleScope.launch {
            AccountRepository.sessionExpired.collect {
                Toast.makeText(this@MainActivity, R.string.profile_name_session_expired, Toast.LENGTH_LONG).show()
            }
        }

        // Con una invitación guardada, al haber sesión se apunta el código del amigo.
        lifecycleScope.launch {
            AccountRepository.session.map { it?.token }.distinctUntilChanged()
                .collect { claimInvite() }
        }

        // Y sabe qué rutas tiene guardadas, para avisarle si cambian.
        lifecycleScope.launch {
            SavedRoutes.get(this@MainActivity).ids.drop(1)
                .collect { PushRegistration.sync(this@MainActivity) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openSharedRoute(intent)
        openInvite(intent)
        openPremium(intent)
        openFromWidget(intent)
        if (intent.getBooleanExtra(UpdateWatchWorker.EXTRA_OFFER_UPDATE, false)) offerUpdate(asked = true)
    }

    /**
     * Si en la web hay una versión más nueva, la ofrece. Al abrir la app, una
     * vez al día; con [asked] (se tocó el aviso), siempre.
     */
    private fun offerUpdate(asked: Boolean) {
        lifecycleScope.launch {
            val update = AppUpdates.check() ?: return@launch
            if (asked || AppUpdates.shouldOffer(this@MainActivity, update)) UpdatePrompt.offer(this@MainActivity, update)
        }
    }

    /** Se tocó un aviso de Premium: el perfil, con la hoja de Premium encima. */
    private fun openPremium(intent: Intent?) {
        if (intent?.getBooleanExtra(PremiumNotifier.EXTRA_OPEN_PREMIUM, false) != true) return
        intent.removeExtra(PremiumNotifier.EXTRA_OPEN_PREMIUM)
        if (navController.currentDestination?.id != R.id.profileFragment) {
            binding.bottomNav.selectedItemId = R.id.profileFragment
        }
        // Se pregunta por la sesión: el pago pudo confirmarse mientras tanto.
        lifecycleScope.launch { AccountRepository.refresh() }
        PremiumSheet.show(supportFragmentManager)
    }

    /**
     * Se tocó un widget de la pantalla de inicio. Los avisos abren su pestaña;
     * lo demás (buscar, hablar, ir a un lugar guardado, ver el viaje) lo
     * atiende el mapa.
     */
    private fun openFromWidget(intent: Intent?) {
        val action = intent?.getStringExtra(Widgets.EXTRA_ACTION) ?: return
        val request = Widgets.mapRequest(intent)
        intent.removeExtra(Widgets.EXTRA_ACTION)
        if (action == Widgets.ACTION_ALERTS) {
            closeAssistant()
            if (navController.currentDestination?.id != R.id.reportsFragment) {
                binding.bottomNav.selectedItemId = R.id.reportsFragment
            }
            return
        }
        if (request == null) return
        // Con el chat abierto, el buscador o el lugar quedarían debajo: se cierra,
        // salvo que lo que se pide es justo hablar con Subo.
        if (action != Widgets.ACTION_VOICE) closeAssistant()
        showMap()
        navHost.childFragmentManager.setFragmentResult(REQUEST_FROM_WIDGET, request)
    }

    /**
     * La app se abrió desde el enlace de invitación de un amigo (`/invita/<código>`):
     * se guarda el código. Con sesión se apunta ya; sin ella, se ofrece entrar o
     * crear la cuenta, y se apunta al hacerlo.
     */
    /** Ya se está mandando el código: abrir el enlace y entrar a la vez no lo mandan dos veces. */
    private var claimingInvite = false

    private fun openInvite(intent: Intent?) {
        val code = SharedLink.inviteCodeOf(intent?.data) ?: return
        PendingInvite.save(this, code)
        if (AccountRepository.session.value == null) {
            Toast.makeText(this, R.string.invite_sign_in, Toast.LENGTH_LONG).show()
            com.peru.expresdm.ui.account.AccountSheet.show(supportFragmentManager)
        } else {
            lifecycleScope.launch { claimInvite() }
        }
    }

    /** Manda el código del amigo guardado, si hay sesión y código. Los administradores no participan. */
    private suspend fun claimInvite() {
        val session = AccountRepository.session.value ?: return
        if (session.isAdmin || claimingInvite || !PendingInvite.has(this)) return
        claimingInvite = true
        val claimed = try {
            PendingInvite.claim(this, session.token)
        } finally {
            claimingInvite = false
        }
        val message = when (claimed) {
            true -> {
                AccountRepository.refresh()
                R.string.premium_friend_done
            }
            false -> R.string.invite_not_valid
            null -> return
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    /** Si la app se abrió desde un enlace compartido, enseña la ficha de ese micro. */
    private fun openSharedRoute(intent: Intent?) {
        val routeId = SharedLink.routeIdOf(intent?.data) ?: return
        if (showRoute(routeId)) return

        // Puede ser una ruta más nueva que el catálogo guardado: se pide y se reintenta.
        lifecycleScope.launch {
            RouteRepository.refresh()
            if (!showRoute(routeId)) {
                Toast.makeText(this@MainActivity, R.string.shared_route_missing, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showRoute(routeId: String): Boolean {
        if (RouteRepository.byId(routeId) == null) return false
        navController.navigate(R.id.routeDetailFragment, RouteDetailFragment.args(routeId))
        return true
    }

    /**
     * La pestaña Asistente abre el chat como una pantalla encima del mapa del
     * inicio (que es quien atiende sus órdenes de voz). Mientras está abierto,
     * la pestaña se ve marcada; al cerrarlo vuelve la de antes.
     */
    private fun setUpAssistantTab() {
        binding.bottomNav.setOnItemSelectedListener { item ->
            if (item.itemId == R.id.assistantTab) {
                openAssistant()
                true
            } else {
                // Otra pestaña: el chat se cierra y se ve esa pantalla.
                closeAssistant()
                NavigationUI.onNavDestinationSelected(item, navController)
            }
        }
        binding.bottomNav.setOnItemReselectedListener { item ->
            if (item.itemId == R.id.assistantTab) openAssistant()
        }
        supportFragmentManager.registerFragmentLifecycleCallbacks(object : FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentViewCreated(fm: FragmentManager, f: Fragment, v: View, savedInstanceState: Bundle?) {
                if (f is AssistantSheet) binding.bottomNav.menu.findItem(R.id.assistantTab)?.isChecked = true
            }

            override fun onFragmentViewDestroyed(fm: FragmentManager, f: Fragment) {
                if (f !is AssistantSheet) return
                val current = navController.currentDestination?.id ?: return
                binding.bottomNav.menu.findItem(current)?.isChecked = true
            }
        }, true)
    }

    /** Cierra el chat del asistente si está abierto sobre el mapa. */
    private fun closeAssistant() {
        val map = navHost.childFragmentManager.primaryNavigationFragment ?: return
        (map.childFragmentManager.findFragmentByTag(AssistantSheet.TAG) as? AssistantSheet)?.dismiss()
    }

    /** Vuelve al mapa si hace falta y le pide que abra el asistente. */
    private fun openAssistant() {
        showMap()
        // Si el mapa todavía no está listo, el aviso espera a que lo esté.
        navHost.childFragmentManager.setFragmentResult(REQUEST_OPEN_ASSISTANT, Bundle.EMPTY)
    }

    /** Vuelve al mapa del inicio, si no se está ya en él. */
    private fun showMap() {
        if (navController.currentDestination?.id != R.id.routesFragment) {
            binding.bottomNav.menu.findItem(R.id.routesFragment)
                ?.let { NavigationUI.onNavDestinationSelected(it, navController) }
        }
    }

    /** Deja libres la barra de estado y la de gestos. */
    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            // Aunque la isla de la voz esconda la barra de estado, su hueco se
            // respeta: así la pantalla no salta cuando aparece o se va.
            val bars = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(top = bars.top, left = bars.left, right = bars.right)
            binding.bottomNav.updatePadding(bottom = bars.bottom)
            insets
        }
    }

    private companion object {
        const val EXTRA_DEBUG_PREMIUM = "debug_premium"
        const val EXTRA_DEBUG_UPDATE = "debug_update"
        const val EXTRA_DEBUG_PIN_WIDGET = "debug_pin_widget"

        val TOP_LEVEL_DESTINATIONS = setOf(
            R.id.routesFragment,
            R.id.reportsFragment,
            R.id.profileFragment
        )
    }
}
