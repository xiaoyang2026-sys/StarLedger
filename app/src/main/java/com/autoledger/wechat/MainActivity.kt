package com.autoledger.wechat

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.autoledger.wechat.service.LedgerNotificationHelper
import com.autoledger.wechat.ui.LedgerViewModel
import com.autoledger.wechat.ui.screens.LedgerApp
import com.autoledger.wechat.ui.theme.WeChatAutoLedgerTheme

class MainActivity : ComponentActivity() {

    private val viewModel: LedgerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        LedgerNotificationHelper.ensureChannel(this)
        handleEditIntent(intent)

        setContent {
            WeChatAutoLedgerTheme {
                LedgerApp(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleEditIntent(intent)
    }

    private fun handleEditIntent(intent: Intent?) {
        val txId = intent?.getLongExtra(LedgerNotificationHelper.EXTRA_EDIT_TRANSACTION_ID, -1L) ?: -1L
        if (txId > 0L) {
            viewModel.openEditById(txId)
            intent?.removeExtra(LedgerNotificationHelper.EXTRA_EDIT_TRANSACTION_ID)
        }
    }
}
