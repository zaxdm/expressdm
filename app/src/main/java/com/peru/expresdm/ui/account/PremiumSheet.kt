package com.peru.expresdm.ui.account

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import androidx.navigation.fragment.findNavController
import com.google.android.material.radiobutton.MaterialRadioButton
import com.peru.expresdm.BuildConfig
import com.peru.expresdm.R
import com.peru.expresdm.data.Premium
import com.peru.expresdm.data.PremiumCheckout
import com.peru.expresdm.data.net.AccountRepository
import com.peru.expresdm.data.net.ApiClient
import com.peru.expresdm.data.net.ApiFailure
import com.peru.expresdm.data.net.ApiResult
import com.peru.expresdm.data.net.ImageUploader
import com.peru.expresdm.data.net.Session
import com.peru.expresdm.databinding.ItemPremiumBenefitBinding
import com.peru.expresdm.databinding.SheetPremiumBinding
import com.peru.expresdm.ui.RouteImages
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Date

/**
 * Subo Premium: qué trae de más, si la cuenta ya lo tiene y cómo pagarlo.
 *
 * Premium va con la cuenta, así que primero hay que tener una. Se paga con
 * Mercado Pago, dentro de la app ([PremiumPayDialog]) si el servidor da su
 * clave pública, o si no en su página (al volver a la app se pregunta por la
 * sesión y Premium aparece solo), o por Yape: aquí se enseña el QR y lo que cuesta cada
 * plan, y la persona sube la captura del pago. El administrador la confirma y
 * la app se entera sola la próxima vez que pregunta por la sesión.
 *
 * Si el administrador todavía no puso su QR, queda lo de antes: pedirlo deja un
 * mensaje en el buzón y él lo activa a mano.
 */
class PremiumSheet : BottomSheetDialogFragment() {

    /** Un plan que se ofrece: cuántos días da y cuánto cuesta, en soles. */
    private data class Plan(val days: Int, val price: Double)

    /** A qué QR se paga y cómo va el último comprobante de esta cuenta. */
    private data class Payment(
        val qrUrl: String?,
        val holder: String,
        val plans: List<Plan>,
        /** PENDING, APPROVED o REJECTED; `null` si nunca subió ninguno. */
        val status: String?,
        val note: String?,
        /** YAPE o MERCADOPAGO: cómo se hizo ese último pago. */
        val method: String? = null,
        /** El servidor tiene Mercado Pago listo para cobrar. */
        val mercadoPago: Boolean = false,
        /** Con ella se paga dentro de la app; sin ella, en la página de Mercado Pago. */
        val mpPublicKey: String? = null
    ) {
        /** El administrador ya dejó todo listo para cobrar por Yape. */
        val isOffered: Boolean get() = qrUrl != null && plans.isNotEmpty()

        /** Se puede pagar aquí mismo, de una forma u otra. */
        val canPay: Boolean get() = isOffered || (mercadoPago && plans.isNotEmpty())

        /** Hay una captura de Yape esperando a que la revisen. */
        val yapePending: Boolean get() = status == STATUS_PENDING && method != METHOD_MERCADOPAGO
    }

    /** La semana de prueba y el código para invitar amigos (GET /api/premium/perks). */
    private data class Perks(
        val trialAvailable: Boolean,
        val trialDays: Int,
        val code: String,
        val referralDays: Int,
        val referralMax: Int,
        val invited: Int,
        val rewarded: Int,
        val canEnterCode: Boolean
    )

    private var _binding: SheetPremiumBinding? = null
    private val binding get() = _binding!!

    /** Ya se mandó la solicitud desde esta hoja: no hace falta repetirla. */
    private var requested = false

    private var payment: Payment? = null

    /** `null` sin sesión, o si el servidor no respondió: entonces no se enseña nada de esto. */
    private var perks: Perks? = null

    /** Se está pidiendo la prueba o mandando el código de un amigo. */
    private var perksBusy = false

    /** Se está subiendo y revisando la captura. */
    private var uploading = false

    /** Lo último que salió mal al pagar, para decirlo junto al botón. */
    private var problem: String? = null

    /** Se está pidiendo el enlace de pago de Mercado Pago. */
    private var checkingOut = false

    /** Se fue a pagar a Mercado Pago: al volver se pregunta si ya es Premium. */
    private var wentToCheckout = false

    /** Solo imágenes: el selector de Android no deja elegir otra cosa. */
    private val pickProof = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && _binding != null) sendProof(uri)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = SheetPremiumBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requested = savedInstanceState?.getBoolean(STATE_REQUESTED) ?: false

        compareRows().forEach { (feature, free, premium) ->
            val row = ItemPremiumBenefitBinding.inflate(layoutInflater, binding.benefits, false)
            row.benefitFeature.text = feature
            row.benefitFree.text = free
            row.benefitPremium.text = premium
            binding.benefits.addView(row.root)
        }

        wentToCheckout = savedInstanceState?.getBoolean(STATE_CHECKOUT) ?: false
        binding.btnPremiumAction.setOnClickListener { onAction() }
        binding.btnMercadoPago.setOnClickListener { checkout() }
        binding.btnYapeCode.setOnClickListener { checkout(PremiumCheckout.METHOD_YAPE) }
        binding.btnPremiumBack.setOnClickListener { dismiss() }
        binding.btnTrial.setOnClickListener { startTrial() }
        binding.btnInviteShare.setOnClickListener { shareInvite() }
        binding.btnInviteCopy.setOnClickListener { copyInvite() }
        binding.btnFriendCode.setOnClickListener { enterFriendCode() }
        binding.friendCode.setOnEditorActionListener { _, _, _ -> enterFriendCode(); true }
        // La voz y el aviso de llegada se ajustan en Ajustes, desde el perfil.
        binding.btnPremiumSettings.setOnClickListener {
            val nav = runCatching { findNavController() }.getOrNull()
            dismiss()
            if (nav == null) return@setOnClickListener
            when (nav.currentDestination?.id) {
                R.id.profileFragment -> nav.navigate(R.id.action_profile_to_settings)
                // Abierta desde Ajustes: ya está ahí.
                R.id.settingsFragment -> Unit
                else -> nav.navigate(R.id.settingsFragment)
            }
        }

        // Vuelta del pago dentro de la app.
        childFragmentManager.setFragmentResultListener(PremiumPayDialog.REQUEST_KEY, viewLifecycleOwner) { _, result ->
            onPaid(PremiumPayDialog.outcomeOf(result))
        }

        viewLifecycleOwner.lifecycleScope.launch {
            // Puede que lo acaben de activar: se pregunta al abrir.
            launch { AccountRepository.refresh() }
            launch { loadPayment() }
            launch { loadPerks() }
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                AccountRepository.session.collect { render(it) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // De vuelta de la página de Mercado Pago: la web ya confirmó el pago.
        if (!wentToCheckout) return
        wentToCheckout = false
        viewLifecycleOwner.lifecycleScope.launch {
            AccountRepository.refresh()
            loadPayment()
        }
    }

    override fun onStart() {
        super.onStart()
        // La hoja se abre entera: la cabecera y la tabla se ven de una vez.
        val sheet = dialog?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet) ?: return
        sheet.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        BottomSheetBehavior.from(sheet).apply {
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    /**
     * Las filas de la tabla: qué es, cuánto trae la cuenta gratuita y cuánto
     * Premium. Solo lo que ya funciona: no se promete lo que aún no existe.
     */
    private fun compareRows(): List<Triple<String, String, String>> {
        val no = getString(R.string.perfil_premium_no)
        val yes = getString(R.string.perfil_premium_yes)
        return listOf(
            Triple(
                getString(R.string.perfil_premium_row_offline),
                Premium.FREE_SAVED_ROUTES.toString(),
                getString(R.string.perfil_premium_up_to, Premium.PREMIUM_SAVED_ROUTES)
            ),
            Triple(
                getString(R.string.perfil_premium_row_places),
                Premium.FREE_FAVORITE_PLACES.toString(),
                getString(R.string.perfil_premium_unlimited)
            ),
            Triple(
                getString(R.string.perfil_premium_row_assistant),
                getString(R.string.perfil_premium_assistant_free),
                getString(R.string.perfil_premium_no_cap)
            ),
            Triple(getString(R.string.perfil_premium_row_arrival), yes, getString(R.string.perfil_premium_early)),
            Triple(getString(R.string.perfil_premium_row_tone), no, yes),
            Triple(getString(R.string.perfil_premium_row_route_alerts), no, yes),
            Triple(getString(R.string.perfil_premium_row_live), no, yes),
            Triple(getString(R.string.perfil_premium_row_sms), no, yes),
            Triple(getString(R.string.perfil_premium_row_voice), no, yes)
        )
    }

    private suspend fun loadPayment() {
        val result = ApiClient.get("/api/premium/payment", AccountRepository.token)
        if (result is ApiResult.Success) {
            payment = parsePayment(result.data)
            renderPlans()
            render(AccountRepository.session.value)
        }
    }

    private suspend fun loadPerks() {
        val token = AccountRepository.token ?: return
        val result = ApiClient.get("/api/premium/perks", token)
        perks = (result as? ApiResult.Success)?.data?.let { data ->
            Perks(
                trialAvailable = data.optBoolean("trialAvailable"),
                trialDays = data.optInt("trialDays", 7),
                code = data.optString("referralCode").trim(),
                referralDays = data.optInt("referralDays", 7),
                referralMax = data.optInt("referralMax", 10),
                invited = data.optInt("invited"),
                rewarded = data.optInt("rewarded"),
                canEnterCode = data.optBoolean("canEnterCode")
            )
        }
        render(AccountRepository.session.value)
    }

    /** El enlace de la web que guarda el código: quien se registra por él gana una semana, y quien invita también. */
    private fun inviteLink(code: String): String = "${BuildConfig.WEB_URL.trimEnd('/')}/?invita=${Uri.encode(code)}"

    private fun startTrial() = perksAction("/api/premium/trial", JSONObject(), R.string.premium_trial_done)

    private fun enterFriendCode() {
        val code = binding.friendCode.text?.toString()?.trim().orEmpty()
        if (code.length < 4) return
        perksAction("/api/premium/referral", JSONObject().put("code", code), R.string.premium_friend_done) {
            binding.friendCode.setText("")
        }
    }

    /** Pide la prueba o manda el código; si sale bien, la sesión trae ya el Premium nuevo. */
    private fun perksAction(path: String, body: JSONObject, done: Int, onDone: () -> Unit = {}) {
        if (perksBusy) return
        perksBusy = true
        render(AccountRepository.session.value)
        viewLifecycleOwner.lifecycleScope.launch {
            val result = ApiClient.post(path, body, AccountRepository.token)
            perksBusy = false
            if (_binding == null) return@launch
            val context = requireContext().applicationContext
            when (result) {
                is ApiResult.Success -> {
                    onDone()
                    Toast.makeText(context, done, Toast.LENGTH_LONG).show()
                    AccountRepository.refresh()
                    loadPerks()
                }
                is ApiResult.Failure -> {
                    // El servidor da el motivo listo para enseñar («Ese código no existe…»).
                    val message = result.message?.takeIf { result.reason != ApiFailure.NETWORK }
                        ?: getString(R.string.premium_perks_failed)
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    render(AccountRepository.session.value)
                }
            }
        }
    }

    /** Abre el menú de compartir de Android (WhatsApp y las demás) con el enlace y el código. */
    private fun shareInvite() {
        val code = perks?.code?.takeIf { it.isNotBlank() } ?: return
        val text = getString(R.string.premium_invite_message, code, inviteLink(code))
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        runCatching { startActivity(Intent.createChooser(send, getString(R.string.premium_invite_share))) }
    }

    private fun copyInvite() {
        val code = perks?.code?.takeIf { it.isNotBlank() } ?: return
        val clipboard = requireContext().getSystemService(android.content.ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Subo", inviteLink(code)))
        // Android 13 y siguientes ya avisan solos al copiar.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(requireContext(), R.string.premium_invite_copied, Toast.LENGTH_SHORT).show()
        }
    }

    private fun renderPerks(session: Session?, active: Boolean) {
        val binding = _binding ?: return
        val perks = perks.takeIf { session != null }
        binding.trialCard.isVisible = perks?.trialAvailable == true && !active
        binding.trialTitle.text = getString(R.string.premium_trial_title, perks?.trialDays ?: 7)
        binding.btnTrial.isEnabled = !perksBusy
        binding.inviteCard.isVisible = perks != null && perks.code.isNotBlank()
        if (perks == null) return
        binding.inviteTitle.text = getString(R.string.premium_invite_title, perks.referralDays)
        binding.inviteBody.text = getString(R.string.premium_invite_body, perks.referralDays, perks.referralMax)
        binding.inviteCode.text = perks.code
        binding.inviteCount.isVisible = perks.invited > 0
        binding.inviteCount.text = resources.getQuantityString(
            R.plurals.premium_invite_count,
            perks.invited,
            perks.invited,
            perks.rewarded * perks.referralDays
        )
        binding.friendSection.isVisible = perks.canEnterCode
        binding.btnFriendCode.isEnabled = !perksBusy
    }

    private fun parsePayment(data: JSONObject): Payment {
        val plans = data.optJSONArray("plans")
        val mine = data.optJSONObject("mine")
        return Payment(
            qrUrl = if (data.isNull("qrUrl")) null else data.optString("qrUrl").takeIf { it.startsWith("https://") },
            holder = data.optString("holder").trim(),
            plans = List(plans?.length() ?: 0) { index ->
                val plan = plans!!.getJSONObject(index)
                Plan(plan.optInt("days"), plan.optDouble("price"))
            }.filter { it.days > 0 && it.price > 0 },
            status = mine?.optString("status")?.takeIf { it.isNotBlank() },
            note = mine?.takeUnless { it.isNull("note") }?.optString("note")?.takeIf { it.isNotBlank() },
            method = mine?.optString("method")?.takeIf { it.isNotBlank() },
            mercadoPago = data.optBoolean("mercadoPago"),
            mpPublicKey = if (data.isNull("mpPublicKey")) null else data.optString("mpPublicKey").takeIf { it.isNotBlank() }
        )
    }

    /** Un botón por plan, con lo que dura y lo que cuesta. Sale marcado el primero. */
    private fun renderPlans() {
        val binding = _binding ?: return
        val plans = payment?.plans.orEmpty()
        binding.planGroup.removeAllViews()
        plans.forEachIndexed { index, plan ->
            val radio = layoutInflater
                .inflate(R.layout.item_setting_choice, binding.planGroup, false) as MaterialRadioButton
            radio.id = View.generateViewId()
            radio.tag = plan
            radio.text = getString(R.string.premium_plan_label, planName(plan.days), priceText(plan.price))
            radio.isSaveEnabled = false
            binding.planGroup.addView(radio)
            if (index == 0) binding.planGroup.check(radio.id)
        }
    }

    private fun planName(days: Int): String = when {
        days == 30 -> getString(R.string.premium_plan_month)
        days == 365 || days == 366 -> getString(R.string.premium_plan_year)
        days % 30 == 0 -> getString(R.string.premium_plan_months, days / 30)
        else -> getString(R.string.premium_plan_days, days)
    }

    /** "5" o "5.50": sin decimales de adorno. */
    private fun priceText(price: Double): String =
        if (price == Math.floor(price)) price.toInt().toString() else String.format(java.util.Locale.US, "%.2f", price)

    private fun selectedPlan(): Plan? =
        binding.planGroup.findViewById<View>(binding.planGroup.checkedRadioButtonId)?.tag as? Plan

    private fun render(session: Session?) {
        val binding = _binding ?: return
        val active = Premium.isActive(session)
        val payment = payment
        val pending = payment?.yapePending == true
        // Se paga aquí si hay sesión, no es ya Premium y hay QR o Mercado Pago.
        val paying = !active && session != null && payment?.canPay == true
        val mercadoPago = paying && payment?.mercadoPago == true
        // Con Mercado Pago, un solo botón: dentro se elige tarjeta o Yape (con su
        // código de aprobación). El QR de Yape con captura queda solo si no hay Mercado Pago.
        val inline = mercadoPago && payment?.mpPublicKey != null
        val yape = paying && payment?.isOffered == true && !mercadoPago

        binding.premiumActiveDot.isVisible = active
        renderPerks(session, active)
        // Con Premium activo, lo que queda es ajustarlo; sin él, el botón principal invita a tenerlo.
        binding.btnPremiumSettings.isVisible = active
        binding.premiumStatus.text = when {
            active -> getString(
                R.string.premium_status_active,
                DateFormat.getMediumDateFormat(requireContext()).format(Date(session!!.premiumUntil!!))
            )
            session == null -> getString(R.string.premium_status_signed_out)
            pending -> getString(R.string.premium_status_pending)
            else -> getString(R.string.premium_status_free)
        }

        // Con la captura en revisión ya no hace falta el QR: solo esperar.
        binding.paymentSection.isVisible = paying && !pending
        binding.mercadoPagoSection.isVisible = mercadoPago
        binding.btnMercadoPago.isEnabled = !checkingOut && !uploading
        binding.btnMercadoPago.setText(if (checkingOut) R.string.premium_mp_opening else R.string.premium_mp_action)
        binding.btnYapeCode.isVisible = false
        binding.btnYapeCode.isEnabled = !checkingOut && !uploading
        // Con el formulario integrado se paga con tarjeta o Yape sin salir de la app.
        binding.mercadoPagoNote.setText(if (inline) R.string.premium_mp_note_yape else R.string.premium_mp_note)
        // Con Mercado Pago arriba, Yape queda como la otra forma de pagar.
        binding.paymentTitle.setText(if (mercadoPago) R.string.premium_pay_choose_title else R.string.premium_pay_title)
        binding.yapeTitle.isVisible = mercadoPago
        binding.yapeSection.isVisible = yape
        if (yape && !pending) {
            RouteImages.show(binding.qrImage, payment?.qrUrl, getString(R.string.premium_pay_qr))
            binding.yapeHolder.isVisible = payment?.holder?.isNotBlank() == true
            binding.yapeHolder.text = getString(R.string.premium_pay_holder, payment?.holder.orEmpty())
        }

        // Solo Mercado Pago: su botón ya es el principal.
        binding.btnPremiumAction.isVisible = !active && !(paying && !yape)
        binding.btnPremiumAction.isEnabled = when {
            paying -> !pending && !uploading && !checkingOut
            else -> !requested
        }
        binding.btnPremiumAction.setText(
            when {
                session == null -> R.string.premium_action_sign_in
                paying && pending -> R.string.premium_pay_pending_action
                paying && uploading -> R.string.premium_pay_uploading
                paying -> R.string.premium_pay_action
                requested -> R.string.premium_action_requested
                else -> R.string.premium_action_request
            }
        )

        val how = when {
            session == null -> getString(R.string.premium_how_sign_in)
            problem != null -> problem
            paying && pending -> getString(R.string.premium_pay_pending)
            paying && payment?.status == STATUS_REJECTED ->
                getString(R.string.premium_pay_rejected, payment.note ?: getString(R.string.premium_pay_rejected_plain))
            yape -> getString(R.string.premium_pay_only_images)
            paying -> null
            requested -> getString(R.string.premium_how_requested)
            else -> getString(R.string.premium_how_request)
        }
        binding.premiumHow.isVisible = !active && how != null
        binding.premiumHow.text = how
    }

    /**
     * Paga el plan elegido. Con la clave pública de Mercado Pago, dentro de la
     * app. Si no, pide al servidor el enlace de pago y lo abre en el navegador:
     * al terminar, la persona llega a la web, que confirma el pago.
     */
    private fun checkout(method: String? = null) {
        val plan = selectedPlan() ?: payment?.plans?.firstOrNull() ?: return
        if (checkingOut) return
        if (payment?.mpPublicKey != null && AccountRepository.token != null) {
            problem = null
            render(AccountRepository.session.value)
            PremiumPayDialog.show(childFragmentManager, plan.days, method)
            return
        }
        checkingOut = true
        problem = null
        render(AccountRepository.session.value)
        viewLifecycleOwner.lifecycleScope.launch {
            val body = JSONObject().put("days", plan.days)
            val result = ApiClient.post("/api/premium/checkout", body, AccountRepository.token)
            checkingOut = false
            if (_binding == null) return@launch
            val url = (result as? ApiResult.Success)?.data?.optString("url")?.takeIf { it.startsWith("https://") }
            when {
                url != null -> {
                    val opened = runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }.isSuccess
                    if (opened) wentToCheckout = true else problem = getString(R.string.premium_mp_failed)
                }
                (result as? ApiResult.Failure)?.code == ERROR_NO_MERCADO_PAGO -> {
                    // Lo apagaron mientras tanto: queda Yape, si está puesto.
                    payment = payment?.copy(mercadoPago = false)
                    problem = getString(R.string.premium_mp_unavailable)
                }
                else -> problem = getString(R.string.premium_mp_failed)
            }
            render(AccountRepository.session.value)
        }
    }

    /**
     * Terminó el pago dentro de la app: se pregunta otra vez por la sesión y por
     * el pago (como al volver de la página de Mercado Pago) y se dice cómo fue.
     * Cancelado no dice nada, pero también se pregunta: pudo pagar antes de cerrar.
     */
    private fun onPaid(outcome: PremiumCheckout.Outcome) {
        val message = when (outcome) {
            PremiumCheckout.Outcome.APPROVED -> R.string.premium_pay_done_approved
            PremiumCheckout.Outcome.PENDING -> R.string.premium_pay_done_pending
            PremiumCheckout.Outcome.REJECTED -> R.string.premium_pay_done_rejected
            PremiumCheckout.Outcome.CANCELLED -> null
        }
        message?.let { Toast.makeText(requireContext().applicationContext, it, Toast.LENGTH_LONG).show() }
        viewLifecycleOwner.lifecycleScope.launch {
            AccountRepository.refresh()
            loadPayment()
        }
    }

    private fun onAction() {
        val session = AccountRepository.session.value
        if (session == null) {
            AccountSheet.show(parentFragmentManager)
            dismiss()
            return
        }
        if (payment?.isOffered == true) {
            problem = null
            pickProof.launch("image/*")
        } else {
            requestByMessage(session)
        }
    }

    /**
     * Sube la captura (el servidor comprueba que sea la de un pago, y nada
     * más) y la deja en revisión para el plan elegido.
     */
    private fun sendProof(image: android.net.Uri) {
        val plan = selectedPlan() ?: return
        uploading = true
        problem = null
        render(AccountRepository.session.value)
        viewLifecycleOwner.lifecycleScope.launch {
            val context = requireContext().applicationContext
            val failure: ApiResult.Failure? =
                when (val uploaded = ImageUploader.upload(context, image, ImageUploader.Purpose.PAYMENT)) {
                    is ApiResult.Failure -> uploaded
                    is ApiResult.Success -> {
                        val body = JSONObject().put("days", plan.days).put("imageUrl", uploaded.data)
                        when (val sent = ApiClient.post("/api/premium/payments", body, AccountRepository.token)) {
                            is ApiResult.Failure -> sent
                            is ApiResult.Success -> null
                        }
                    }
                }
            uploading = false
            if (failure == null) {
                payment = payment?.copy(status = STATUS_PENDING, note = null, method = METHOD_YAPE)
            } else {
                // El motivo que da el servidor ("eso no es un pago") ya viene listo para mostrar.
                problem = failure.message?.takeIf { failure.reason == ApiFailure.REJECTED }
                    ?: getString(R.string.premium_pay_failed)
                // Puede que ya hubiera uno en revisión desde otro teléfono.
                loadPayment()
            }
            render(AccountRepository.session.value)
        }
    }

    /** Sin QR configurado: se deja un mensaje y el administrador lo activa a mano. */
    private fun requestByMessage(session: Session) {
        binding.btnPremiumAction.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            val body = JSONObject()
                .put("subject", getString(R.string.premium_request_subject))
                .put("message", getString(R.string.premium_request_message, session.email))
                .put("appVersion", BuildConfig.VERSION_NAME)
                .put("device", "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
            val result = ApiClient.post("/api/feedback", body, session.token)
            if (_binding == null) return@launch
            when (result) {
                is ApiResult.Success -> requested = true
                // El motivo que da el servidor ya viene listo para mostrar.
                is ApiResult.Failure -> problem = when (result.reason) {
                    ApiFailure.NETWORK -> getString(R.string.premium_request_failed)
                    else -> result.message ?: getString(R.string.premium_request_failed)
                }
            }
            render(AccountRepository.session.value)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_REQUESTED, requested)
        outState.putBoolean(STATE_CHECKOUT, wentToCheckout)
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val TAG = "PremiumSheet"
        private const val STATE_REQUESTED = "requested"
        private const val STATUS_PENDING = "PENDING"
        private const val STATUS_REJECTED = "REJECTED"
        private const val METHOD_YAPE = "YAPE"
        private const val METHOD_MERCADOPAGO = "MERCADOPAGO"
        private const val STATE_CHECKOUT = "went_to_checkout"
        private const val ERROR_NO_MERCADO_PAGO = "sin_mercado_pago"

        fun show(manager: FragmentManager) {
            if (manager.findFragmentByTag(TAG) == null) PremiumSheet().show(manager, TAG)
        }
    }
}
