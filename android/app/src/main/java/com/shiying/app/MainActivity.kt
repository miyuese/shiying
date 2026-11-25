package com.shiying.app

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.shiying.app.resolve.LinkExtractor
import com.shiying.app.ui.AppRoot
import com.shiying.app.ui.AppViewModel
import com.shiying.app.ui.theme.ShiYingTheme

class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()

    /** 上一次从剪贴板自动处理的文本，避免每次回前台都重跑同一条链接。 */
    private var lastClipboard: String? = null

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* 拒绝也不影响主流程 */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleShareIntent(intent)
        askNotificationPermission()
        setContent {
            ShiYingTheme {
                AppRoot(vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // 放在 onResume：Android 10 之后只有在获得焦点的前台应用才能读剪贴板
        checkClipboard()
    }

    /**
     * 系统分享入口。
     *
     * 这是 App 化之后比浏览器扩展强的地方：从小红书 / Instagram 里点「分享 → 拾影」，
     * 链接直接进来，不用复制粘贴。App 已开场时走 onNewIntent，冷启动走 onCreate，两条路都要接。
     */
    private fun handleShareIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() } ?: return
        vm.acceptShare(text)
    }

    /**
     * 剪贴板兜底。
     *
     * 小红书的自绘分享面板只列白名单里的应用，第三方 App 选不中（这是平台侧限制，改不了）。
     * 所以补一条替代路径：用户点「复制链接」切回来，这里自动发现。
     * 只在文本里确实有帖子链接时才动手，避免把无关内容送进解析。
     */
    private fun checkClipboard() {
        val manager = getSystemService(ClipboardManager::class.java) ?: return
        if (!manager.hasPrimaryClip()) return
        val text = runCatching {
            manager.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return

        if (text == lastClipboard) return
        if (LinkExtractor.extract(text) == null) return

        lastClipboard = text
        vm.acceptClipboard(text)
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
