package org.flowseal.tgwsproxy.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.flowseal.tgwsproxy.R
import org.flowseal.tgwsproxy.databinding.ActivityMainBinding
import org.flowseal.tgwsproxy.databinding.BottomSheetSettingsBinding
import org.flowseal.tgwsproxy.service.TgWsProxyService
import org.flowseal.tgwsproxy.util.DcPingResult
import org.flowseal.tgwsproxy.util.NetworkDiagnostics
import org.flowseal.tgwsproxy.util.SettingsManager

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val logBuffer = StringBuilder()
    private val dcResultsById = mutableMapOf<Int, DcPingResult>()
    private var logsFlushScheduled = false
    private val flushLogsRunnable = Runnable {
        logsFlushScheduled = false
        binding.tvLogs.text = logBuffer.toString()
        binding.scrollLogs.post {
            binding.scrollLogs.fullScroll(android.view.View.FOCUS_DOWN)
        }
    }

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (!isGranted) {
            Toast.makeText(this, "Уведомления необходимы для стабильной работы службы", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBarInsets()

        checkPermissions()
        requestBatteryOptimizationExemption()
        setupListeners()
        observeState()
        updateSettingsSummary()
    }

    private fun applySystemBarInsets() {
        val baseLeft = binding.rootLayout.paddingLeft
        val baseTop = binding.rootLayout.paddingTop
        val baseRight = binding.rootLayout.paddingRight
        val baseBottom = binding.rootLayout.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(
                baseLeft + bars.left,
                baseTop + bars.top,
                baseRight + bars.right,
                baseBottom + bars.bottom
            )
            insets
        }
    }

    private fun requestBatteryOptimizationExemption() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                try {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                } catch (e: ActivityNotFoundException) {
                    android.util.Log.w("MainActivity", "Battery optimization intent not supported on this device", e)
                } catch (e: SecurityException) {
                    android.util.Log.w("MainActivity", "Battery optimization permission denied", e)
                }
            }
        }
    }

    private fun openBackgroundOptimizationSettings() {
        val intents = mutableListOf<Intent>()

        // 1. Unrestricted Background Data usage (Android 7.0+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            intents.add(
                Intent(Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                }
            )
        }

        // 2. Battery optimization ignore request
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            intents.add(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
            )
        }

        // 3. Fallback to App Details Settings
        intents.add(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            }
        )

        var launched = false
        for (intent in intents) {
            try {
                startActivity(intent)
                launched = true
                break
            } catch (_: ActivityNotFoundException) {
                // Try next candidate intent
            } catch (e: SecurityException) {
                android.util.Log.w("MainActivity", "Settings activity security exception", e)
            }
        }

        if (launched) {
            Toast.makeText(
                this,
                "Для Infinix/Tecno/Xiaomi: разрешите «Работу в фоне» и «Неограниченный трафик»",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun checkPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun setupListeners() {
        binding.btnToggleProxy.setOnClickListener {
            if (TgWsProxyService.isRunning.value) {
                stopProxyService()
            } else {
                startProxyService()
            }
        }

        binding.btnConnectTelegram.setOnClickListener {
            connectToTelegram()
        }

        binding.btnQuickSettings.setOnClickListener {
            showSmartSettingsDialog()
        }

        binding.btnOpenSmartSettings.setOnClickListener {
            showSmartSettingsDialog()
        }

        binding.cardSettings.setOnClickListener {
            showSmartSettingsDialog()
        }

        binding.btnCopyLogs.setOnClickListener {
            try {
                val fullText = if (logBuffer.isNotEmpty()) logBuffer.toString() else binding.tvLogs.text.toString()
                val safeText = if (fullText.length > 40000) fullText.takeLast(40000) else fullText
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("TG Proxy Logs", safeText))
                Toast.makeText(this, "Логи скопированы в буфер", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Ошибка копирования логов: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnClearLogs.setOnClickListener {
            logBuffer.clear()
            binding.tvLogs.removeCallbacks(flushLogsRunnable)
            logsFlushScheduled = false
            val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
            binding.tvLogs.text = "[$time] [Инфо] Журнал очищен.\n"
        }

        binding.btnCheckPing.setOnClickListener {
            runGatewayDiagnostics()
        }

        binding.rowDc2.setOnClickListener { showDiagnosticDetail(2) }
        binding.rowDc4.setOnClickListener { showDiagnosticDetail(4) }
        binding.rowDc1.setOnClickListener { showDiagnosticDetail(1) }
        binding.rowDc5.setOnClickListener { showDiagnosticDetail(5) }
        binding.rowCf.setOnClickListener { showDiagnosticDetail(0) }
    }

    private fun showDiagnosticDetail(dcId: Int) {
        val result = dcResultsById[dcId] ?: run {
            Toast.makeText(this, "Нажмите «Проверить», чтобы получить детали по шлюзу", Toast.LENGTH_SHORT).show()
            return
        }
        val status = if (result.rttMs != null) {
            "${result.rttMs} мс"
        } else {
            result.error ?: "Недоступен"
        }
        Snackbar.make(binding.root, "${result.title}: ${result.host} — $status", Snackbar.LENGTH_LONG).show()
    }

    private fun runGatewayDiagnostics() {
        updateUiRunningState(TgWsProxyService.isRunning.value)
        binding.btnCheckPing.isEnabled = false
        dcResultsById.clear()
        binding.tvDc2Ping.text = "..."
        binding.tvDc4Ping.text = "..."
        binding.tvDc1Ping.text = "..."
        binding.tvDc5Ping.text = "..."
        binding.tvCfPing.text = "..."

        val inactiveColor = ContextCompat.getColor(this, R.color.text_subtle)
        binding.tvDc2Ping.setTextColor(inactiveColor)
        binding.tvDc4Ping.setTextColor(inactiveColor)
        binding.tvDc1Ping.setTextColor(inactiveColor)
        binding.tvDc5Ping.setTextColor(inactiveColor)
        binding.tvCfPing.setTextColor(inactiveColor)
        val idleTint = ColorStateList.valueOf(inactiveColor)
        binding.dotDc2.backgroundTintList = idleTint
        binding.dotDc4.backgroundTintList = idleTint
        binding.dotDc1.backgroundTintList = idleTint
        binding.dotDc5.backgroundTintList = idleTint
        binding.dotCf.backgroundTintList = idleTint

        lifecycleScope.launch {
            val results = NetworkDiagnostics.runDiagnostics(this@MainActivity)
            val colorOk = ContextCompat.getColor(this@MainActivity, R.color.status_active)
            val colorWarn = ContextCompat.getColor(this@MainActivity, R.color.status_warn)
            val colorBad = ContextCompat.getColor(this@MainActivity, R.color.status_inactive)
            var okCount = 0
            results.forEach { res ->
                dcResultsById[res.dcId] = res
                if (res.rttMs != null) okCount++
                val text = if (res.rttMs != null) "${res.rttMs} мс" else "Ошибка"
                val color = when {
                    res.rttMs == null -> colorBad
                    res.rttMs < 200 -> colorOk
                    else -> colorWarn
                }
                val tint = ColorStateList.valueOf(color)
                when (res.dcId) {
                    2 -> {
                        binding.tvDc2Ping.text = text
                        binding.tvDc2Ping.setTextColor(color)
                        binding.dotDc2.backgroundTintList = tint
                    }
                    4 -> {
                        binding.tvDc4Ping.text = text
                        binding.tvDc4Ping.setTextColor(color)
                        binding.dotDc4.backgroundTintList = tint
                    }
                    1 -> {
                        binding.tvDc1Ping.text = text
                        binding.tvDc1Ping.setTextColor(color)
                        binding.dotDc1.backgroundTintList = tint
                    }
                    5 -> {
                        binding.tvDc5Ping.text = text
                        binding.tvDc5Ping.setTextColor(color)
                        binding.dotDc5.backgroundTintList = tint
                    }
                    0 -> {
                        binding.tvCfPing.text = text
                        binding.tvCfPing.setTextColor(color)
                        binding.dotCf.backgroundTintList = tint
                    }
                }
            }
            binding.tvDiagnosticHint.text = "Доступно шлюзов: $okCount/${results.size}. Нажмите на строку для деталей."
            binding.btnCheckPing.isEnabled = true
        }
    }

    private fun startProxyService() {
        val port = SettingsManager.getPort(this)
        val secret = SettingsManager.getSecret(this)
        val domain = SettingsManager.getDomain(this)

        val intent = Intent(this, TgWsProxyService::class.java).apply {
            action = TgWsProxyService.ACTION_START
            putExtra(TgWsProxyService.EXTRA_PORT, port)
            putExtra(TgWsProxyService.EXTRA_SECRET, secret)
            putExtra(TgWsProxyService.EXTRA_DOMAIN, domain)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun stopProxyService() {
        val intent = Intent(this, TgWsProxyService::class.java).apply {
            action = TgWsProxyService.ACTION_STOP
        }
        startService(intent)
    }

    private fun restartProxyService() {
        val port = SettingsManager.getPort(this)
        val secret = SettingsManager.getSecret(this)
        val domain = SettingsManager.getDomain(this)

        val intent = Intent(this, TgWsProxyService::class.java).apply {
            action = TgWsProxyService.ACTION_RESTART
            putExtra(TgWsProxyService.EXTRA_PORT, port)
            putExtra(TgWsProxyService.EXTRA_SECRET, secret)
            putExtra(TgWsProxyService.EXTRA_DOMAIN, domain)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun connectToTelegram() {
        val port = SettingsManager.getPort(this)
        val secret = SettingsManager.getSecret(this)

        if (!TgWsProxyService.isRunning.value) {
            startProxyService()
        }

        val uri = Uri.parse(SettingsManager.buildTelegramProxyUri(port, secret))
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }

        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Telegram не найден на этом устройстве", Toast.LENGTH_LONG).show()
        } catch (e: SecurityException) {
            Toast.makeText(this, "Не удалось открыть Telegram: доступ ограничен", Toast.LENGTH_LONG).show()
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            TgWsProxyService.isRunning.collectLatest { running ->
                updateUiRunningState(running)
            }
        }

        lifecycleScope.launch {
            TgWsProxyService.statsFlow.collectLatest { stats ->
                binding.tvMetricActive.text = stats.active.toString()
                binding.tvMetricDown.text = String.format(java.util.Locale.US, "%.2f MB", stats.downMb)
                binding.tvMetricUp.text = String.format(java.util.Locale.US, "%.2f MB", stats.upMb)
            }
        }

        lifecycleScope.launch {
            TgWsProxyService.logFlow.collect { logLine ->
                logBuffer.append(logLine).append("\n")
                if (logBuffer.length > 40000) {
                    logBuffer.delete(0, 10000)
                }
                if (!logsFlushScheduled) {
                    logsFlushScheduled = true
                    binding.tvLogs.postDelayed(flushLogsRunnable, 120L)
                }
            }
        }

        lifecycleScope.launch {
            TgWsProxyService.secretMismatchFlow.collectLatest {
                Snackbar.make(
                    binding.root,
                    "Ключ в Telegram устарел! Обновите прокси в Telegram.",
                    Snackbar.LENGTH_INDEFINITE
                ).setAction("Обновить") {
                    connectToTelegram()
                }.show()
            }
        }
    }

    private fun updateUiRunningState(running: Boolean) {
        val port = SettingsManager.getPort(this)

        if (running) {
            val activeColor = ContextCompat.getColor(this, R.color.status_active)
            val stopTextColor = ContextCompat.getColor(this, R.color.status_inactive)
            binding.cardStatusInner.setBackgroundResource(R.drawable.bg_stage_running)
            binding.viewStatusDot.backgroundTintList = ColorStateList.valueOf(activeColor)
            binding.tvStatusTitle.text = getString(R.string.status_running, port.toString())

            binding.btnToggleProxy.text = getString(R.string.btn_stop)
            binding.btnToggleProxy.setIconResource(R.drawable.ic_stop)
            binding.btnToggleProxy.backgroundTintList = ContextCompat.getColorStateList(this, R.color.stop_surface)
            binding.btnToggleProxy.setTextColor(stopTextColor)
            binding.btnToggleProxy.iconTint = ColorStateList.valueOf(stopTextColor)
            binding.btnToggleProxy.strokeColor = ContextCompat.getColorStateList(this, R.color.stop_stroke)
            binding.btnToggleProxy.strokeWidth = resources.displayMetrics.density.toInt().coerceAtLeast(1)
        } else {
            val stoppedColor = ContextCompat.getColor(this, R.color.text_subtle)
            val onPrimary = ContextCompat.getColor(this, R.color.accent_on_primary)
            binding.cardStatusInner.setBackgroundResource(R.drawable.bg_stage_stopped)
            binding.viewStatusDot.backgroundTintList = ColorStateList.valueOf(stoppedColor)
            binding.tvStatusTitle.text = getString(R.string.status_stopped)

            binding.btnToggleProxy.text = getString(R.string.btn_start)
            binding.btnToggleProxy.setIconResource(R.drawable.ic_play)
            binding.btnToggleProxy.backgroundTintList = ContextCompat.getColorStateList(this, R.color.primary)
            binding.btnToggleProxy.setTextColor(onPrimary)
            binding.btnToggleProxy.iconTint = ColorStateList.valueOf(onPrimary)
            binding.btnToggleProxy.strokeWidth = 0
        }
    }

    private fun updateSettingsSummary() {
        val currentDomain = SettingsManager.getDomain(this)
        val preset = SettingsManager.PRESET_DOMAINS.find { it.first == currentDomain }
        val presetName = preset?.second ?: "Свой"
        val port = SettingsManager.getPort(this)
        val cfStatus = if (SettingsManager.isCloudflareFallback(this)) "включён" else "выключен"

        binding.tvSettingsSummaryDomain.text = "Маскировка: $currentDomain · $presetName"
        binding.tvSettingsSummaryPort.text = "Порт $port · Резерв Cloudflare $cfStatus"
    }

    private fun showSmartSettingsDialog() {
        val dialog = BottomSheetDialog(this)
        val sheetBinding = BottomSheetSettingsBinding.inflate(layoutInflater)
        dialog.setContentView(sheetBinding.root)

        val actionsBaseBottom = sheetBinding.sheetActions.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(sheetBinding.sheetActions) { view, insets ->
            val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, actionsBaseBottom + nav.bottom)
            insets
        }

        val currentDomain = SettingsManager.getDomain(this)
        sheetBinding.etDomain.setText(currentDomain)
        sheetBinding.etSecret.setText(SettingsManager.getSecret(this))
        sheetBinding.etPort.setText(SettingsManager.getPort(this).toString())
        sheetBinding.switchCloudflare.isChecked = SettingsManager.isCloudflareFallback(this)
        sheetBinding.switchAutoStart.isChecked = SettingsManager.isAutoStartEnabled(this)

        fun updateDomainsLabel() {
            val domains = SettingsManager.getDynamicDomains(this)
            val lastUpdate = SettingsManager.getLastDomainUpdate(this)
            val updateText = if (lastUpdate > 0) {
                java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.getDefault()).format(java.util.Date(lastUpdate))
            } else "по умолчанию"
            sheetBinding.tvDynamicDomainsStatus.text = "Активно зеркал: ${domains.size} • $updateText"
        }
        updateDomainsLabel()

        sheetBinding.btnRefreshDomains.setOnClickListener {
            sheetBinding.btnRefreshDomains.isEnabled = false
            sheetBinding.tvDynamicDomainsStatus.text = "Обновление с GitHub..."
            lifecycleScope.launch {
                val res = SettingsManager.fetchAndRefreshDomains(this@MainActivity)
                sheetBinding.btnRefreshDomains.isEnabled = true
                res.onSuccess { count ->
                    updateDomainsLabel()
                    Toast.makeText(this@MainActivity, "Зеркала обновлены ($count доменов)", Toast.LENGTH_SHORT).show()
                    if (TgWsProxyService.isRunning.value) {
                        restartProxyService()
                    }
                }.onFailure { err ->
                    sheetBinding.tvDynamicDomainsStatus.text = "Ошибка: ${err.message}"
                    Toast.makeText(this@MainActivity, "Не удалось обновить зеркала", Toast.LENGTH_SHORT).show()
                }
            }
        }

        sheetBinding.btnBackgroundSettings.setOnClickListener {
            openBackgroundOptimizationSettings()
        }

        when (currentDomain) {
            "google.com" -> sheetBinding.chipGoogle.isChecked = true
            "icloud.com" -> sheetBinding.chipApple.isChecked = true
            "cloudflare.com" -> sheetBinding.chipCloudflare.isChecked = true
            "microsoft.com" -> sheetBinding.chipMicrosoft.isChecked = true
            "yandex.ru" -> sheetBinding.chipYandex.isChecked = true
        }

        fun applyPreset(domain: String) {
            sheetBinding.etDomain.setText(domain)
            val newSecret = SettingsManager.generateSecretForDomain(domain)
            sheetBinding.etSecret.setText(newSecret)
        }

        sheetBinding.chipGoogle.setOnClickListener { applyPreset("google.com") }
        sheetBinding.chipApple.setOnClickListener { applyPreset("icloud.com") }
        sheetBinding.chipCloudflare.setOnClickListener { applyPreset("cloudflare.com") }
        sheetBinding.chipMicrosoft.setOnClickListener { applyPreset("microsoft.com") }
        sheetBinding.chipYandex.setOnClickListener { applyPreset("yandex.ru") }

        sheetBinding.btnGenerateSecret.setOnClickListener {
            val domain = sheetBinding.etDomain.text.toString().trim().ifBlank { "google.com" }
            val newSecret = SettingsManager.generateRandomSecretForDomain(domain)
            sheetBinding.etSecret.setText(newSecret)
            Toast.makeText(this, "Сгенерирован новый Fake TLS ключ", Toast.LENGTH_SHORT).show()
        }

        sheetBinding.btnCopySecret.setOnClickListener {
            val secret = sheetBinding.etSecret.text.toString()
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("TG Proxy Secret", secret))
            Toast.makeText(this, "Секрет скопирован в буфер", Toast.LENGTH_SHORT).show()
        }

        sheetBinding.btnResetDefaults.setOnClickListener {
            SettingsManager.resetToDefaults(this)
            sheetBinding.tilDomain.error = null
            sheetBinding.tilSecret.error = null
            sheetBinding.tilPort.error = null
            sheetBinding.etDomain.setText(SettingsManager.DEFAULT_DOMAIN)
            sheetBinding.etSecret.setText(SettingsManager.getSecret(this))
            sheetBinding.etPort.setText(SettingsManager.DEFAULT_PORT.toString())
            sheetBinding.switchCloudflare.isChecked = true
            sheetBinding.switchAutoStart.isChecked = false
            sheetBinding.chipGoogle.isChecked = true
            updateDomainsLabel()
            Toast.makeText(this, "Настройки сброшены к рекомендованным", Toast.LENGTH_SHORT).show()
        }

        sheetBinding.btnSaveSettings.setOnClickListener {
            sheetBinding.tilDomain.error = null
            sheetBinding.tilSecret.error = null
            sheetBinding.tilPort.error = null

            val portRaw = sheetBinding.etPort.text.toString()
            val port = SettingsManager.parsePort(portRaw)
            val domain = sheetBinding.etDomain.text.toString().trim().lowercase()
            var secret = sheetBinding.etSecret.text.toString().trim().lowercase()

            var hasError = false
            if (!SettingsManager.isValidDomain(domain)) {
                sheetBinding.tilDomain.error = "Введите корректный домен (например, google.com)"
                hasError = true
            }
            if (secret.isEmpty() && !hasError) {
                secret = SettingsManager.generateSecretForDomain(domain)
            } else if (secret.isNotEmpty() && !SettingsManager.isValidSecret(secret)) {
                sheetBinding.tilSecret.error = "Неверный формат: 32 hex, dd+32 hex или ee+32 hex+домен"
                hasError = true
            }
            if (port == null) {
                sheetBinding.tilPort.error = "Порт должен быть в диапазоне 1–65535"
                hasError = true
            }
            if (hasError || port == null) {
                return@setOnClickListener
            }

            SettingsManager.setPort(this, port)
            SettingsManager.setDomain(this, domain)
            SettingsManager.setSecret(this, secret)
            SettingsManager.setCloudflareFallback(this, sheetBinding.switchCloudflare.isChecked)
            SettingsManager.setAutoStartEnabled(this, sheetBinding.switchAutoStart.isChecked)

            updateSettingsSummary()

            if (TgWsProxyService.isRunning.value) {
                restartProxyService()
            }

            dialog.dismiss()
            Snackbar.make(binding.root, "Настройки сохранены. Обновите ключ в Telegram!", Snackbar.LENGTH_LONG)
                .setAction("Обновить") { connectToTelegram() }
                .show()
        }

        dialog.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        dialog.show()
    }

    override fun onDestroy() {
        binding.tvLogs.removeCallbacks(flushLogsRunnable)
        super.onDestroy()
    }
}
