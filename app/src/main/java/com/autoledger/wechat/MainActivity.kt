package com.autoledger.wechat

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import com.autoledger.wechat.data.AppPrefs
import com.autoledger.wechat.data.LedgerBookEntity
import com.autoledger.wechat.service.LedgerNotificationHelper
import com.autoledger.wechat.ui.LedgerFile
import com.autoledger.wechat.ui.LedgerViewModel
import com.autoledger.wechat.ui.screens.LedgerApp
import com.autoledger.wechat.ui.theme.WeChatAutoLedgerTheme
import com.autoledger.wechat.widget.LedgerWidgetProvider
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class MainActivity : FragmentActivity() {
    private val model: LedgerViewModel by viewModels()
    private var unlocked by mutableStateOf(false)
    private var promptOnResume = true
    private var authenticating = false
    private var changeLock: Boolean? = null
    private lateinit var prompt: BiometricPrompt

    private val authenticators = if (Build.VERSION.SDK_INT >= 30) {
        BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    } else {
        BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        LedgerNotificationHelper.ensureChannel(this)
        if (AppPrefs.isBiometricLockEnabled(this)) protectWindow(true)
        prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    authenticating = false
                    unlocked = true
                    changeLock?.let { enabled ->
                        protectWindow(enabled)
                        model.setLock(enabled)
                    }
                    changeLock = null
                    handleAction(intent)
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    authenticating = false
                    changeLock = null
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_CANCELED) {
                        Toast.makeText(this@MainActivity, errString, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
        if (!model.privacyLock) handleAction(intent)
        setContent {
            WeChatAutoLedgerTheme(themeMode = model.themeMode) {
                val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
                SideEffect {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = light
                        isAppearanceLightNavigationBars = light
                    }
                }
                // Register launchers outside the lock screen so results survive a round trip to Files.
                val files = filePicker(model)
                if (model.privacyLock && !unlocked) {
                    LockScreen { authenticate(null) }
                } else {
                    LedgerApp(model, files) { enabled -> authenticate(enabled) }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (unlocked || !model.privacyLock) handleAction(intent)
    }

    override fun onResume() {
        super.onResume()
        model.refreshDate()
        if (promptOnResume && model.privacyLock && !unlocked && !authenticating) {
            promptOnResume = false
            authenticate(null)
        }
    }

    override fun onStop() {
        if (model.privacyLock && !authenticating) {
            unlocked = false
            promptOnResume = true
        }
        super.onStop()
    }

    private fun protectWindow(enabled: Boolean) {
        if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun handleAction(intent: Intent?) {
        if (intent == null) return
        if (intent.action == LedgerWidgetProvider.QUICK_ADD) {
            intent.action = null
            model.create(LocalDate.now())
        }
        val id = intent.getLongExtra(LedgerNotificationHelper.EXTRA_EDIT_TRANSACTION_ID, -1)
        if (id > 0) {
            intent.removeExtra(LedgerNotificationHelper.EXTRA_EDIT_TRANSACTION_ID)
            model.openEditById(id)
        }
    }

    private fun authenticate(setting: Boolean?) {
        if (authenticating) return
        if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            Toast.makeText(this, "请先在系统设置中启用锁屏密码或生物识别，再重试", Toast.LENGTH_LONG).show()
            return
        }
        val title = when (setting) {
            true -> "开启隐私锁"
            false -> "关闭隐私锁"
            null -> "解锁微记账"
        }
        changeLock = setting
        authenticating = true
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder().setTitle(title).setSubtitle("验证身份后继续")
                .setAllowedAuthenticators(authenticators).build()
        )
    }
}

@Composable
private fun filePicker(model: LedgerViewModel): (LedgerFile, LedgerBookEntity) -> Unit {
    var bookId by rememberSaveable { mutableLongStateOf(1L) }
    var bookName by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf(LedgerFile.BACKUP) }
    val result: (android.net.Uri?) -> Unit = { uri ->
        if (uri != null) model.handleFile(uri, kind, LedgerBookEntity(bookId, bookName))
    }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv"), result)
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json"), result)
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), result)
    return { operation, book ->
        kind = operation
        bookId = book.id
        bookName = book.name
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        try {
            when (operation) {
                LedgerFile.CSV -> csv.launch("微记账_明细_$stamp.csv")
                LedgerFile.BACKUP -> backup.launch("微记账_备份_$stamp.json")
                LedgerFile.PHOTO -> open.launch(arrayOf("image/*"))
                LedgerFile.RESTORE, LedgerFile.STATEMENT -> open.launch(arrayOf("*/*"))
            }
        } catch (_: android.content.ActivityNotFoundException) {
            model.show("没有可用的系统文件选择器")
        }
    }
}

@Composable
private fun LockScreen(unlock: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Image(painterResource(R.drawable.ledger_planet), null, Modifier.width(150.dp))
        Text("微记账已锁定", color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Button(onClick = unlock) {
            Icon(Icons.Rounded.Fingerprint, null)
            Spacer(Modifier.width(8.dp))
            Text("验证身份")
        }
    }
}
