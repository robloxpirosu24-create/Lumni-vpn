package com.lumni.vpn

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import javax.net.ssl.HttpsURLConnection
import java.net.URL

class PlansActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            PlansAndCheckoutScreen(onBack = { finish() })
        }
    }
}

private data class PlanOption(
    val id: String,
    val name: String,
    val price: String,
    val subtitle: String,
    val isPaid: Boolean
)

private enum class PayMethod(val label: String) {
    GOOGLE_PLAY_BILLING("Google Play Abonelik"),
    GOOGLE_PLAY("Google Play Kodu"),
    GIFT_CARD("Hediye Kartı"),
    CREDIT_CARD("Kredi Kartı (Web/Kurumsal)"),
    DEBIT_CARD("Banka Kartı (Web/Kurumsal)")
}

private val LUMNI_PLANS = listOf(
    PlanOption("free", "Ücretsiz", "₺0", "Bağlantı öncesi 30 sn reklam", false),
    PlanOption("starter", "Başlangıç", "₺199/ay", "2 Cihaz • Reklamsız • Standart Hız", true),
    PlanOption("pro", "Pro", "₺349/ay", "5 Cihaz • Reklamsız • 4K/Oyun", true),
    PlanOption("family", "Aile & Ekip", "₺399/ay", "20 Cihaz • Özel IP • Double VPN (En Avantajlı)", true)
)

@Composable
private fun PlansAndCheckoutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { SecurePrefs.get(context) }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var authEmail by remember { mutableStateOf(prefs.getString("auth_email", "") ?: "") }
    var activePlan by remember { mutableStateOf(prefs.getString("active_plan", "") ?: "") }
    var checkoutPlan by remember { mutableStateOf<PlanOption?>(null) }

    var selectedMethod by remember { mutableStateOf(PayMethod.GOOGLE_PLAY_BILLING) }
    var cardHolder by remember { mutableStateOf("") }
    var cardNumber by remember { mutableStateOf("") }
    var cardExpiry by remember { mutableStateOf("") }
    var cardCvv by remember { mutableStateOf("") }
    var redeemCode by remember { mutableStateOf("") }
    var giftPin by remember { mutableStateOf("") }

    var isProcessing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    val billingManager = remember {
        LumniPlayBillingManager(
            context = context,
            verifyOnServer = { planId, purchaseToken ->
                val backendBase = prefs.getString("backend_url", BuildConfig.BACKEND_URL) ?: BuildConfig.BACKEND_URL
                verifyGooglePlayOnBackend(backendBase, authEmail, planId, purchaseToken)
            },
            onPurchaseVerified = { verifiedPlanId, purchaseToken ->
                scope.launch {
                    val backendBase = prefs.getString("backend_url", BuildConfig.BACKEND_URL) ?: BuildConfig.BACKEND_URL
                    runCatching { verifyGooglePlayOnBackend(backendBase, authEmail, verifiedPlanId, purchaseToken) }
                    prefs.edit()
                        .putString("active_plan", verifiedPlanId)
                        .putBoolean("is_free_tier", false)
                        .putString("payment_method", "Google Play Billing")
                        .apply()
                    activePlan = verifiedPlanId
                    checkoutPlan = null
                    isProcessing = false
                    isError = false
                    feedback = "Google Play aboneliğiniz başarıyla doğrulandı ve aktif edildi!"
                }
            },
            onPurchaseError = { msg ->
                isProcessing = false
                isError = true
                feedback = msg
            }
        )
    }

    DisposableEffect(Unit) {
        onDispose { billingManager.endConnection() }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                authEmail = prefs.getString("auth_email", "") ?: ""
                activePlan = prefs.getString("active_plan", "") ?: ""
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun completePurchase(plan: PlanOption) {
        if (selectedMethod == PayMethod.GOOGLE_PLAY_BILLING) {
            val act = context as? Activity
            if (act == null) {
                isError = true
                feedback = "Google Play satın alma penceresi açılamadı."
                return
            }
            isProcessing = true
            isError = false
            feedback = null
            billingManager.launchSubscriptionPurchase(act, plan.id)
            return
        }
        when (selectedMethod) {
            PayMethod.GOOGLE_PLAY_BILLING -> return
            PayMethod.CREDIT_CARD, PayMethod.DEBIT_CARD -> {
                val digits = cardNumber.filter { it.isDigit() }
                if (cardHolder.trim().length < 3 || !isValidLuhn(digits) || !isValidExpiry(cardExpiry) || cardCvv.length !in 3..4) {
                    isError = true
                    feedback = "Geçersiz kart bilgisi. Kart numarası (Luhn), geçerli SKT (AA/YY) ve CVV'yi kontrol edin."
                    return
                }
            }
            PayMethod.GOOGLE_PLAY -> {
                val clean = redeemCode.trim().replace("-", "").replace(" ", "")
                if (clean.length < 12) {
                    isError = true
                    feedback = "Lütfen geçerli ${selectedMethod.label} girin (en az 12 karakter)."
                    return
                }
            }
            PayMethod.GIFT_CARD -> {
                val clean = redeemCode.trim().replace("-", "").replace(" ", "")
                if (clean.length < 10 || giftPin.trim().length < 4) {
                    isError = true
                    feedback = "Lütfen hediye kartı kodunu ve en az 4 haneli PIN kodunu girin."
                    return
                }
            }
        }

        scope.launch {
            isProcessing = true
            isError = false
            feedback = null
            val backendBase = prefs.getString("backend_url", BuildConfig.BACKEND_URL) ?: BuildConfig.BACKEND_URL
            val res = submitCheckoutToBackend(backendBase, authEmail, plan.id, selectedMethod.name)
            cardHolder = ""
            cardNumber = ""
            cardExpiry = ""
            cardCvv = ""
            redeemCode = ""
            giftPin = ""
            isProcessing = false
            res.onSuccess {
                prefs.edit()
                    .putString("active_plan", plan.id)
                    .putBoolean("is_free_tier", false)
                    .putString("payment_method", selectedMethod.label)
                    .apply()
                activePlan = plan.id
                checkoutPlan = null
                isError = false
                feedback = "${plan.name} aboneliği (${selectedMethod.label}) başarıyla aktif edildi!"
            }.onFailure { err ->
                isError = true
                feedback = err.localizedMessage ?: "Ödeme veya kod doğrulaması sunucu tarafından onaylanmadı."
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF121216))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "←",
                color = Color.White,
                fontSize = 24.sp,
                modifier = Modifier
                    .clickable {
                        if (checkoutPlan != null) {
                            checkoutPlan = null
                            feedback = null
                        } else {
                            onBack()
                        }
                    }
                    .padding(4.dp)
            )
            Text(
                text = if (checkoutPlan != null) "Satın Alma (${checkoutPlan?.name})" else "Abonelik Planları",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(Modifier.height(20.dp))

        if (authEmail.isBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF2B1B22), RoundedCornerShape(16.dp))
                    .border(1.dp, Color(0xFFF43F5E), RoundedCornerShape(16.dp))
                    .padding(16.dp)
            ) {
                Text("Önce Hesap Gerekli", color = Color(0xFFFDA4AF), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Abonelik seçmek veya satın almak için önce hesabınıza giriş yapın ya da kaydolun.",
                    color = Color(0xFFE4E4E7),
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { context.startActivity(Intent(context, AuthActivity::class.java)) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22D3EE), contentColor = Color(0xFF041014)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Giriş Yap / Kaydol", fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        if (feedback != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (isError) Color(0xFF2D161C) else Color(0xFF132C33),
                        RoundedCornerShape(12.dp)
                    )
                    .border(1.dp, if (isError) Color(0xFFF43F5E) else Color(0xFF22D3EE), RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                Text(
                    text = feedback ?: "",
                    color = if (isError) Color(0xFFFDA4AF) else Color(0xFFA5F3FC),
                    fontSize = 13.sp
                )
            }
            Spacer(Modifier.height(14.dp))
        }

        val pendingPlan = checkoutPlan
        if (pendingPlan == null) {
            LUMNI_PLANS.forEach { plan ->
                val isSelected = activePlan == plan.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .background(
                            if (isSelected) Color(0xFF132C33) else Color(0xFF1A1A22),
                            RoundedCornerShape(16.dp)
                        )
                        .border(
                            1.dp,
                            if (isSelected) Color(0xFF22D3EE) else Color(0xFF2B2B36),
                            RoundedCornerShape(16.dp)
                        )
                        .clickable {
                            if (authEmail.isBlank()) {
                                context.startActivity(Intent(context, AuthActivity::class.java))
                            } else if (!plan.isPaid) {
                                prefs.edit()
                                    .putString("active_plan", "free")
                                    .putBoolean("is_free_tier", true)
                                    .apply()
                                activePlan = "free"
                                isError = false
                                feedback = "Ücretsiz (reklam destekli) plan aktif edildi."
                            } else {
                                feedback = null
                                isError = false
                                checkoutPlan = plan
                            }
                        }
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(plan.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(2.dp))
                        Text(plan.subtitle, color = if (plan.isPaid) Color(0xFF22D3EE) else Color(0xFFA1A1AA), fontSize = 12.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(plan.price, color = Color(0xFF22D3EE), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        if (isSelected) {
                            Text("Aktif", color = Color(0xFF22D3EE), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        } else if (plan.isPaid) {
                            Text("Satın Al →", color = Color(0xFFA1A1AA), fontSize = 11.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = {
                    isProcessing = true
                    feedback = null
                    billingManager.restorePurchases()
                },
                enabled = !isProcessing,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(46.dp)
            ) {
                Text("Google Play Satın Alımlarını Geri Yükle", color = Color(0xFF22D3EE), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }
        } else {
            // Satın Alma / Ödeme Yöntemleri Ekranı
            Text(
                text = "Ödeme Yöntemi Seçin (${pendingPlan.price})",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PayMethod.entries.forEach { method ->
                    val sel = selectedMethod == method
                    Box(
                        modifier = Modifier
                            .background(
                                if (sel) Color(0xFF22D3EE) else Color(0xFF1D1D25),
                                RoundedCornerShape(10.dp)
                            )
                            .border(
                                1.dp,
                                if (sel) Color(0xFF22D3EE) else Color(0xFF32323E),
                                RoundedCornerShape(10.dp)
                            )
                            .clickable {
                                selectedMethod = method
                                feedback = null
                            }
                            .padding(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = method.label,
                            color = if (sel) Color(0xFF041014) else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            when (selectedMethod) {
                PayMethod.GOOGLE_PLAY_BILLING -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF132C33), RoundedCornerShape(14.dp))
                            .border(1.dp, Color(0xFF22D3EE), RoundedCornerShape(14.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("Google Play Resmi Faturalandırma", color = Color(0xFF22D3EE), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(
                            "Google Play Store üzerinden Kredi/Banka Kartı, Google Play Bakiyesi veya Play Kodu ile güvenli abonelik başlatılır.",
                            color = Color(0xFFE4E4E7),
                            fontSize = 12.sp
                        )
                    }
                }
                PayMethod.CREDIT_CARD, PayMethod.DEBIT_CARD -> {
                    OutlinedTextField(
                        value = cardHolder,
                        onValueChange = { cardHolder = it },
                        label = { Text("Kart Üzerindeki İsim") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = payFieldColors()
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = cardNumber,
                        onValueChange = { cardNumber = it.filter { c -> c.isDigit() }.take(16) },
                        label = { Text("${selectedMethod.label} Numarası (16 hane)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                        colors = payFieldColors()
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = cardExpiry,
                            onValueChange = { cardExpiry = it.take(5) },
                            label = { Text("SKT (AA/YY)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            colors = payFieldColors()
                        )
                        OutlinedTextField(
                            value = cardCvv,
                            onValueChange = { cardCvv = it.filter { c -> c.isDigit() }.take(4) },
                            label = { Text("CVV") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            colors = payFieldColors()
                        )
                    }
                }
                PayMethod.GOOGLE_PLAY -> {
                    OutlinedTextField(
                        value = redeemCode,
                        onValueChange = { redeemCode = it.uppercase() },
                        label = { Text("${selectedMethod.label} (XXXX-XXXX-XXXX-XXXX)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = payFieldColors()
                    )
                }
                PayMethod.GIFT_CARD -> {
                    OutlinedTextField(
                        value = redeemCode,
                        onValueChange = { redeemCode = it.uppercase() },
                        label = { Text("Hediye Kartı Kodu") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = payFieldColors()
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = giftPin,
                        onValueChange = { giftPin = it.filter { c -> c.isDigit() }.take(8) },
                        label = { Text("Hediye Kartı PIN") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                        colors = payFieldColors()
                    )
                }
            }

            Spacer(Modifier.height(20.dp))

            Text(
                "Abonelikler dönem bitiminden 24 saat önce iptal edilmedikçe Google Play üzerinden otomatik yenilenir; Play Store › Abonelikler'den dilediğiniz zaman iptal edebilirsiniz.",
                color = Color(0xFFA1A1AA),
                fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { completePurchase(pendingPlan) },
                enabled = !isProcessing,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22D3EE), contentColor = Color(0xFF041014)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                Text(
                    text = if (isProcessing) "İşleniyor..."
                    else if (selectedMethod == PayMethod.GOOGLE_PLAY_BILLING)
                        "Google Play ile Abone Ol (${pendingPlan.price})"
                    else if (selectedMethod == PayMethod.CREDIT_CARD || selectedMethod == PayMethod.DEBIT_CARD)
                        "Ödemeyi Tamamla (${pendingPlan.price})"
                    else "Kodu Kullan ve Aktifleştir",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }
        }
    }
}

@Composable
private fun payFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    focusedBorderColor = Color(0xFF22D3EE),
    unfocusedBorderColor = Color(0xFF383844),
    focusedLabelColor = Color(0xFF22D3EE),
    unfocusedLabelColor = Color(0xFFA1A1AA)
)

private fun isValidLuhn(number: String): Boolean {
    if (number.length !in 13..19 || number.any { !it.isDigit() }) return false
    var sum = 0
    var alternate = false
    for (i in number.length - 1 downTo 0) {
        var n = number[i] - '0'
        if (alternate) {
            n *= 2
            if (n > 9) n -= 9
        }
        sum += n
        alternate = !alternate
    }
    return sum % 10 == 0
}

private fun isValidExpiry(exp: String): Boolean {
    val clean = exp.replace("/", "").trim()
    if (clean.length != 4 || clean.any { !it.isDigit() }) return false
    val month = clean.substring(0, 2).toIntOrNull() ?: return false
    val year = clean.substring(2, 4).toIntOrNull() ?: return false
    if (month !in 1..12) return false
    val cal = java.util.Calendar.getInstance()
    val curYear = cal.get(java.util.Calendar.YEAR) % 100
    val curMonth = cal.get(java.util.Calendar.MONTH) + 1
    return year > curYear || (year == curYear && month >= curMonth)
}

private suspend fun verifyGooglePlayOnBackend(
    baseUrl: String,
    email: String,
    planId: String,
    purchaseToken: String
): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val cleanBase = baseUrl.trimEnd('/')
        require(cleanBase.startsWith("https://")) { "Ödeme doğrulaması yalnızca HTTPS üzerinden yapılabilir." }
        val url = URL("$cleanBase/api/billing/google-play/verify")
        val conn = (url.openConnection() as HttpsURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 8000
            readTimeout = 8000
            useCaches = false
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        val payload = JSONObject()
            .put("email", email)
            .put("plan", planId)
            .put("purchaseToken", purchaseToken)
            .toString()
        conn.outputStream.use { it.write(payload.toByteArray()) }
        val status = conn.responseCode
        conn.disconnect()
        status in 200..299
    }.getOrDefault(false)
}

private suspend fun submitCheckoutToBackend(
    baseUrl: String,
    email: String,
    planId: String,
    method: String
): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
        val cleanBase = baseUrl.trimEnd('/')
        require(cleanBase.startsWith("https://")) { "Güvenlik ihlali: Ödeme yalnızca HTTPS üzerinden yapılabilir." }
        val url = URL("$cleanBase/api/billing/checkout")
        val conn = (url.openConnection() as HttpsURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 5000
            readTimeout = 5000
            useCaches = false
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        val payload = JSONObject()
            .put("email", email)
            .put("plan", planId)
            .put("method", method)
            .toString()
        conn.outputStream.use { it.write(payload.toByteArray()) }
        val status = conn.responseCode
        val errBody = runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
        conn.disconnect()
        if (status !in 200..299) {
            val msg = errBody?.let { runCatching { JSONObject(it).optString("error") }.getOrNull() }
            throw IllegalStateException(msg?.takeIf { it.isNotBlank() } ?: "Ödeme veya kod doğrulanamadı (HTTP $status).")
        }
        Unit
    }
}
