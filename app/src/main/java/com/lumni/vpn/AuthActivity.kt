package com.lumni.vpn

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection

class AuthActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContent { AuthScreen(onBack = { finish() }) }
    }
}

private enum class AuthMode { LOGIN, REGISTER }

@Composable
private fun AuthScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { SecurePrefs.get(context) }
    val scope = rememberCoroutineScope()

    var loggedInEmail by remember { mutableStateOf(prefs.getString("auth_email", "").orEmpty()) }
    var loggedInName by remember { mutableStateOf(prefs.getString("auth_name", "").orEmpty()) }
    var mode by remember { mutableStateOf(AuthMode.LOGIN) }

    var fullName by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordConfirm by remember { mutableStateOf("") }

    var codeSent by remember { mutableStateOf(false) }
    var verificationCode by remember { mutableStateOf("") }
    var resendSeconds by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    LaunchedEffect(resendSeconds) {
        if (resendSeconds > 0) {
            delay(1000)
            resendSeconds -= 1
        }
    }

    fun resetCodeFlow() {
        codeSent = false
        verificationCode = ""
        feedbackMessage = null
        isError = false
    }

    fun sendVerificationCode() {
        val cleanEmail = email.trim()
        if (!cleanEmail.contains("@") || !cleanEmail.contains(".")) {
            isError = true
            feedbackMessage = "Lütfen geçerli bir e-posta adresi girin."
            return
        }
        if (password.length < 8) {
            isError = true
            feedbackMessage = "Şifre en az 8 karakter olmalıdır."
            return
        }
        if (mode == AuthMode.REGISTER) {
            if (fullName.trim().length < 2) {
                isError = true
                feedbackMessage = "Lütfen adınızı veya kullanıcı adınızı girin."
                return
            }
            if (password != passwordConfirm) {
                isError = true
                feedbackMessage = "Şifreler birbiriyle eşleşmiyor."
                return
            }
        }

        scope.launch {
            isLoading = true
            isError = false
            feedbackMessage = null
            val backendBase = backendBase(prefs)
            val result = requestEmailCode(
                baseUrl = backendBase,
                email = cleanEmail,
                action = if (mode == AuthMode.LOGIN) "login" else "register"
            )
            isLoading = false
            result.onSuccess { msg ->
                codeSent = true
                resendSeconds = 60
                isError = false
                feedbackMessage = msg
            }.onFailure { err ->
                codeSent = false
                isError = true
                feedbackMessage = err.localizedMessage ?: "Doğrulama sunucusuna ulaşılamadı."
            }
        }
    }

    fun verifyCodeAndComplete() {
        val cleanCode = verificationCode.trim()
        if (cleanCode.length != 6 || cleanCode.any { !it.isDigit() }) {
            isError = true
            feedbackMessage = "Lütfen e-postanıza gelen 6 haneli doğrulama kodunu girin."
            return
        }
        scope.launch {
            isLoading = true
            isError = false
            val cleanEmail = email.trim()
            val verifyRes = verifyEmailCode(
                baseUrl = backendBase(prefs),
                email = cleanEmail,
                code = cleanCode,
                password = password,
                name = fullName.trim(),
                isRegister = mode == AuthMode.REGISTER
            )
            isLoading = false
            verifyRes.onSuccess { token ->
                val displayName = if (mode == AuthMode.REGISTER) fullName.trim() else cleanEmail.substringBefore("@")
                prefs.edit()
                    .putString("auth_email", cleanEmail)
                    .putString("auth_name", displayName)
                    .putString("auth_token", token)
                    .apply()
                loggedInEmail = cleanEmail
                loggedInName = displayName
                password = ""
                passwordConfirm = ""
                resetCodeFlow()
            }.onFailure { err ->
                isError = true
                feedbackMessage = err.localizedMessage ?: "Doğrulama kodu geçersiz."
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
                text = "\u2190",
                color = Color.White,
                fontSize = 24.sp,
                modifier = Modifier.clickable { onBack() }.padding(4.dp)
            )
            Text(
                text = if (loggedInEmail.isNotBlank()) "Hesap Bilgileri"
                else if (mode == AuthMode.LOGIN) "Giriş Yap" else "Kaydol",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(Modifier.height(24.dp))

        if (loggedInEmail.isNotBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1A1A22), RoundedCornerShape(18.dp))
                    .border(1.dp, Color(0xFF2B2B36), RoundedCornerShape(18.dp))
                    .padding(20.dp)
            ) {
                Text("Oturum Açık", color = Color(0xFF22D3EE), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    loggedInName.ifBlank { "Lumni Kullanıcısı" },
                    color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold
                )
                Text(loggedInEmail, color = Color(0xFFA1A1AA), fontSize = 14.sp)
                Spacer(Modifier.height(18.dp))

                var showDeleteConfirm by remember { mutableStateOf(false) }
                var isDeleting by remember { mutableStateOf(false) }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            prefs.edit().remove("auth_email").remove("auth_name").remove("auth_token").apply()
                            loggedInEmail = ""
                            loggedInName = ""
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2E2E38), contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text("Çıkış Yap", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                    OutlinedButton(
                        onClick = { showDeleteConfirm = true },
                        enabled = !isDeleting,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text(
                            if (isDeleting) "Siliniyor..." else "Hesabımı Sil",
                            color = Color(0xFFF43F5E), fontWeight = FontWeight.Bold, fontSize = 13.sp
                        )
                    }
                }

                if (showDeleteConfirm) {
                    AlertDialog(
                        onDismissRequest = { showDeleteConfirm = false },
                        containerColor = Color(0xFF1F1F26),
                        title = { Text("Hesabı Kalıcı Olarak Sil", color = Color.White, fontWeight = FontWeight.Bold) },
                        text = {
                            Text(
                                "Bu işlem hesabınızı, aktif aboneliğinizi ve cihazdaki tüm yerel VPN anahtarlarını kalıcı olarak siler. Onaylıyor musunuz?",
                                color = Color(0xFFE4E4E7), fontSize = 12.sp
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                showDeleteConfirm = false
                                val delEmail = loggedInEmail
                                val delToken = prefs.getString("auth_token", "").orEmpty()
                                scope.launch {
                                    isDeleting = true
                                    val result = requestAccountDeletion(backendBase(prefs), delEmail, delToken)
                                    isDeleting = false
                                    result.onSuccess {
                                        // Sunucu silme talebini onayladi -> yerel veriyi de temizle
                                        prefs.edit().clear().apply()
                                        loggedInEmail = ""
                                        loggedInName = ""
                                        codeSent = false
                                        isError = false
                                        feedbackMessage = "Hesabınız ve tüm yerel verileriniz kalıcı olarak silindi."
                                    }.onFailure { err ->
                                        // Sunucu silmediyse yerel veriyi SILME ve kullaniciyi bilgilendir
                                        isError = true
                                        feedbackMessage = err.localizedMessage
                                            ?: "Hesap silme talebi sunucuya iletilemedi. Lütfen tekrar deneyin."
                                    }
                                }
                            }) {
                                Text("Kalıcı Olarak Sil", color = Color(0xFFF43F5E), fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showDeleteConfirm = false }) {
                                Text("Vazgeç", color = Color(0xFFA1A1AA))
                            }
                        }
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1B1B22), RoundedCornerShape(14.dp))
                    .border(1.dp, Color(0xFF2B2B35), RoundedCornerShape(14.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(AuthMode.LOGIN to "Giriş Yap", AuthMode.REGISTER to "Kaydol").forEach { (itemMode, label) ->
                    val selected = mode == itemMode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(
                                color = if (selected) Color(0xFF22D3EE) else Color.Transparent,
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clickable { mode = itemMode; resetCodeFlow() }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (selected) Color(0xFF041014) else Color(0xFFA1A1AA),
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            if (mode == AuthMode.REGISTER) {
                OutlinedTextField(
                    value = fullName,
                    onValueChange = { fullName = it },
                    label = { Text("Ad Soyad / Kullanıcı Adı") },
                    singleLine = true,
                    enabled = !codeSent,
                    modifier = Modifier.fillMaxWidth(),
                    colors = lumniFieldColors()
                )
                Spacer(Modifier.height(12.dp))
            }

            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("E-posta Adresi") },
                placeholder = { Text("ornek@eposta.com") },
                singleLine = true,
                enabled = !codeSent,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth(),
                colors = lumniFieldColors()
            )

            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Şifre (en az 8 karakter)") },
                singleLine = true,
                enabled = !codeSent,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                colors = lumniFieldColors()
            )

            if (mode == AuthMode.REGISTER) {
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = passwordConfirm,
                    onValueChange = { passwordConfirm = it },
                    label = { Text("Şifre Tekrar") },
                    singleLine = true,
                    enabled = !codeSent,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    colors = lumniFieldColors()
                )
            }

            feedbackMessage?.let { msg ->
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            color = if (isError) Color(0xFF2D161C) else Color(0xFF132C33),
                            shape = RoundedCornerShape(12.dp)
                        )
                        .border(
                            1.dp,
                            if (isError) Color(0xFFF43F5E) else Color(0xFF22D3EE),
                            RoundedCornerShape(12.dp)
                        )
                        .padding(12.dp)
                ) {
                    Text(
                        text = msg,
                        color = if (isError) Color(0xFFFDA4AF) else Color(0xFFA5F3FC),
                        fontSize = 13.sp
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            if (!codeSent) {
                Button(
                    onClick = { sendVerificationCode() },
                    enabled = !isLoading,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF22D3EE), contentColor = Color(0xFF041014)
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) {
                    Text(
                        text = if (isLoading) "Kod Gönderiliyor..." else "E-postaya Doğrulama Kodu Gönder",
                        fontWeight = FontWeight.Bold, fontSize = 15.sp
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF1A1A22), RoundedCornerShape(16.dp))
                        .border(1.dp, Color(0xFF22D3EE).copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                        .padding(16.dp)
                ) {
                    Text("E-posta Doğrulama Kodu", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${email.trim()} adresine gönderilen 6 haneli kodu aşağıya girin.",
                        color = Color(0xFFA1A1AA), fontSize = 12.sp
                    )
                    Spacer(Modifier.height(12.dp))

                    OutlinedTextField(
                        value = verificationCode,
                        onValueChange = { input ->
                            verificationCode = input.filter { it.isDigit() }.take(6)
                        },
                        placeholder = {
                            Text(
                                "000000",
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                                color = Color(0xFF52525B)
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = TextStyle(
                            color = Color.White,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 8.sp,
                            textAlign = TextAlign.Center
                        ),
                        modifier = Modifier.fillMaxWidth(),
                        colors = lumniFieldColors()
                    )

                    Spacer(Modifier.height(14.dp))

                    Button(
                        onClick = { verifyCodeAndComplete() },
                        enabled = !isLoading,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF22D3EE), contentColor = Color(0xFF041014)
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(50.dp)
                    ) {
                        Text(
                            text = if (isLoading) "Doğrulanıyor..."
                            else if (mode == AuthMode.LOGIN) "Kodu Doğrula ve Giriş Yap"
                            else "Kodu Doğrula ve Kaydı Tamamla",
                            fontWeight = FontWeight.Bold, fontSize = 14.sp
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    OutlinedButton(
                        onClick = { sendVerificationCode() },
                        enabled = resendSeconds == 0 && !isLoading,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        Text(
                            text = if (resendSeconds > 0) "Kodu Tekrar Gönder (${resendSeconds}s)" else "Kodu Tekrar Gönder",
                            color = if (resendSeconds > 0) Color(0xFF71717A) else Color(0xFF22D3EE),
                            fontWeight = FontWeight.SemiBold, fontSize = 13.sp
                        )
                    }

                    Spacer(Modifier.height(6.dp))

                    TextButton(
                        onClick = { resetCodeFlow() },
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text("E-postayı Değiştir", color = Color(0xFFA1A1AA), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun backendBase(prefs: android.content.SharedPreferences): String =
    prefs.getString("backend_url", BuildConfig.BACKEND_URL) ?: BuildConfig.BACKEND_URL

@Composable
private fun lumniFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    disabledTextColor = Color(0xFFA1A1AA),
    focusedBorderColor = Color(0xFF22D3EE),
    unfocusedBorderColor = Color(0xFF383844),
    disabledBorderColor = Color(0xFF2A2A34),
    focusedLabelColor = Color(0xFF22D3EE),
    unfocusedLabelColor = Color(0xFFA1A1AA)
)

private fun requireHttpsBase(baseUrl: String): String {
    val clean = baseUrl.trim().trimEnd('/')
    require(clean.startsWith("https://")) { "Güvenlik ihlali: Yalnızca HTTPS bağlantısına izin verilir." }
    return clean
}

private suspend fun requestEmailCode(baseUrl: String, email: String, action: String): Result<String> =
    withContext(Dispatchers.IO) {
        runCatching {
            val cleanBase = requireHttpsBase(baseUrl)
            val conn = (URL("$cleanBase/api/auth/send-code").openConnection() as HttpsURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 8000
                readTimeout = 8000
                useCaches = false
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            val payload = JSONObject().put("email", email).put("action", action).toString()
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            val errBody = runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
            conn.disconnect()
            if (status !in 200..299) {
                val msg = errBody?.let { runCatching { JSONObject(it).optString("error") }.getOrNull() }
                throw IllegalStateException(
                    msg?.takeIf { it.isNotBlank() } ?: "Doğrulama kodu gönderilemedi (HTTP $status)."
                )
            }
            "$email adresine 6 haneli doğrulama kodu gönderildi."
        }
    }

private suspend fun verifyEmailCode(
    baseUrl: String, email: String, code: String, password: String, name: String, isRegister: Boolean
): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
        val cleanBase = requireHttpsBase(baseUrl)
        val endpoint = if (isRegister) "/api/auth/verify-register" else "/api/auth/verify-login"
        val conn = (URL("$cleanBase$endpoint").openConnection() as HttpsURLConnection).apply {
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
            .put("code", code)
            .put("password", password)
            .apply { if (isRegister) put("name", name) }
            .toString()
        conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        val status = conn.responseCode
        val body = runCatching {
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            stream?.bufferedReader()?.use { it.readText() }
        }.getOrNull()
        conn.disconnect()
        if (status in 200..299 && body != null) {
            val token = JSONObject(body).optString("token", "")
            require(token.isNotBlank()) { "Sunucudan geçerli oturum anahtarı alınamadı." }
            token
        } else {
            val msg = body?.let { runCatching { JSONObject(it).optString("error") }.getOrNull() }
            throw IllegalStateException(
                msg?.takeIf { it.isNotBlank() } ?: "Doğrulama kodu hatalı veya süresi dolmuş (HTTP $status)."
            )
        }
    }
}

/**
 * Hesap silme talebi. Basari YALNIZCA sunucu 2xx dondurdugunde bildirilir.
 * Kimlik dogrulama icin auth_token gonderilir.
 */
private suspend fun requestAccountDeletion(baseUrl: String, email: String, token: String): Result<Unit> =
    withContext(Dispatchers.IO) {
        runCatching {
            val cleanBase = requireHttpsBase(baseUrl)
            val conn = (URL("$cleanBase/api/account/delete-request").openConnection() as HttpsURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 8000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
            }
            try {
                val body = JSONObject().put("email", email).toString()
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val status = conn.responseCode
                val errBody = runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
                if (status !in 200..299) {
                    val msg = errBody?.let { runCatching { JSONObject(it).optString("error") }.getOrNull() }
                    throw IllegalStateException(
                        msg?.takeIf { it.isNotBlank() } ?: "Hesap silme talebi reddedildi (HTTP $status)."
                    )
                }
                Unit
            } finally {
                conn.disconnect()
            }
        }
    }
