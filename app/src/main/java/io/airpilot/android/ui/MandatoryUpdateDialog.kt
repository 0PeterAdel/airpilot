// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android.ui

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.core.content.FileProvider
import io.airpilot.android.R
import io.airpilot.android.update.AppUpdateManager
import io.airpilot.android.update.UpdateInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

/**
 * Non-dismissible Dark OLED mandatory update modal.
 *
 * - Blocks Back press, system Search key, and outside tap (no Skip / Later / Close action).
 * - Downloads the verified APK from official GitHub Releases with live progress.
 * - Verifies SHA-256 on-device before launching Android's Package Installer via FileProvider.
 * - Handles Android 8+ "Install unknown apps" permission flow and resumes automatically on return.
 */
internal class MandatoryUpdateDialog(
    private val activity: Activity,
    private val updateManager: AppUpdateManager,
    private val scope: CoroutineScope,
    private var info: UpdateInfo,
    private val currentVersion: String,
    private val onRecheck: () -> Unit,
) : ComponentDialog(activity) {
    private var downloadJob: Job? = null
    private var pendingInstallFile: File? = null
    private var isBusy = false

    private val versionMetaView: TextView
    private val notesContainer: ScrollView
    private val notesTextView: TextView
    private val progressBar: ProgressBar
    private val statusView: TextView
    private val primaryBtn: Button
    private val checkAgainBtn: Button

    init {
        setCancelable(false)
        setCanceledOnTouchOutside(false)
        setOnKeyListener { _, keyCode, _ ->
            keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_SEARCH
        }
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    // Mandatory update cannot be dismissed.
                }
            },
        )

        val backdrop = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xe6000000.toInt())
            val padH = UiKit.dp(activity, 20)
            val padV = UiKit.dp(activity, 24)
            setPadding(padH, padV, padH, padV)
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
                )
                v.setPadding(padH + bars.left, padV + bars.top, padH + bars.right, padV + bars.bottom)
                insets
            }
        }

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.roundedBg(activity, UiKit.SURFACE, 22, UiKit.BORDER)
            setPadding(UiKit.dp(activity, 22), UiKit.dp(activity, 22), UiKit.dp(activity, 22), UiKit.dp(activity, 20))
        }

        val badgeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        badgeRow.addView(
            UiKit.badge(activity, activity.getString(R.string.update_required_badge), 0x26f59e0b, UiKit.AMBER),
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
        card.addView(badgeRow)

        val titleView = UiKit.pageTitle(activity, activity.getString(R.string.update_title)).apply {
            textSize = 22f
            setPadding(0, UiKit.dp(activity, 14), 0, UiKit.dp(activity, 6))
        }
        card.addView(titleView)

        versionMetaView = TextView(activity).apply {
            setTextColor(UiKit.CYAN)
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, 0, 0, UiKit.dp(activity, 10))
        }
        card.addView(versionMetaView)

        val bodyView = UiKit.caption(activity, activity.getString(R.string.update_body)).apply {
            textSize = 13.5f
            setPadding(0, 0, 0, UiKit.dp(activity, 14))
        }
        card.addView(bodyView)

        notesTextView = TextView(activity).apply {
            setTextColor(UiKit.TEXT)
            textSize = 13f
            setLineSpacing(UiKit.dp(activity, 2).toFloat(), 1f)
            setPadding(UiKit.dp(activity, 14), UiKit.dp(activity, 12), UiKit.dp(activity, 14), UiKit.dp(activity, 12))
        }
        notesContainer = ScrollView(activity).apply {
            background = UiKit.roundedBg(activity, UiKit.SURFACE_ALT, 12, UiKit.BORDER)
            addView(notesTextView, MATCH_PARENT, WRAP_CONTENT)
        }
        card.addView(
            notesContainer,
            LinearLayout.LayoutParams(MATCH_PARENT, UiKit.dp(activity, 132)).apply {
                bottomMargin = UiKit.dp(activity, 14)
            },
        )

        progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            isIndeterminate = false
            progressTintList = ColorStateList.valueOf(UiKit.CYAN)
            progressBackgroundTintList = ColorStateList.valueOf(UiKit.BORDER)
            visibility = View.GONE
        }
        card.addView(
            progressBar,
            LinearLayout.LayoutParams(MATCH_PARENT, UiKit.dp(activity, 6)).apply {
                bottomMargin = UiKit.dp(activity, 8)
            },
        )

        statusView = TextView(activity).apply {
            setTextColor(UiKit.MUTED)
            textSize = 12.5f
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(0, 0, 0, UiKit.dp(activity, 10))
        }
        card.addView(statusView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        primaryBtn = UiKit.pillButton(
            activity,
            activity.getString(R.string.update_download_now),
            primary = true,
        ).apply {
            setOnClickListener { startDownloadAndInstall() }
        }
        card.addView(
            primaryBtn,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = UiKit.dp(activity, 10)
            },
        )

        val secondaryRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val githubBtn = UiKit.pillButton(
            activity,
            activity.getString(R.string.update_open_github),
            primary = false,
        ).apply {
            textSize = 13f
            setOnClickListener { openReleasePage() }
        }
        checkAgainBtn = UiKit.pillButton(
            activity,
            activity.getString(R.string.update_check_again),
            primary = false,
        ).apply {
            textSize = 13f
            setOnClickListener {
                setStatus(activity.getString(R.string.update_checking), UiKit.MUTED)
                onRecheck()
            }
        }
        secondaryRow.addView(
            githubBtn,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = UiKit.dp(activity, 6) },
        )
        secondaryRow.addView(
            checkAgainBtn,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = UiKit.dp(activity, 6) },
        )
        card.addView(secondaryRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        backdrop.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setContentView(backdrop)

        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(MATCH_PARENT, MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.75f)
        }

        bindInfo(info)
    }

    fun updateInfo(newInfo: UpdateInfo) {
        if (info.tag != newInfo.tag || info.sha256 != newInfo.sha256 || info.notes != newInfo.notes) {
            info = newInfo
            bindInfo(newInfo)
        }
    }

    fun resumePendingInstallIfReady() {
        val file = pendingInstallFile ?: return
        if (!file.exists()) {
            pendingInstallFile = null
            return
        }
        if (canRequestPackageInstalls()) {
            launchPackageInstaller(file)
        }
    }

    fun showCheckingFailedOrClearStatus() {
        if (!isBusy) {
            statusView.visibility = View.GONE
        }
    }

    fun dismissQuietly() {
        downloadJob?.cancel()
        downloadJob = null
        pendingInstallFile = null
        if (isShowing) {
            runCatching { dismiss() }
        }
    }

    private fun bindInfo(current: UpdateInfo) {
        val sizePart = AppUpdateManager.formatBytes(current.apkSizeBytes)
        val fromTag = if (currentVersion.startsWith("v")) currentVersion else "v$currentVersion"
        versionMetaView.text = if (sizePart.isNotEmpty()) {
            "$fromTag  →  ${current.tag}  ·  $sizePart"
        } else {
            "$fromTag  →  ${current.tag}"
        }
        if (current.notes.isNotBlank()) {
            notesTextView.text = "${activity.getString(R.string.update_whats_new)}\n${current.notes}"
            notesContainer.visibility = View.VISIBLE
        } else {
            notesContainer.visibility = View.GONE
        }
    }

    private fun startDownloadAndInstall() {
        if (isBusy) return
        val existingPending = pendingInstallFile
        if (existingPending != null && existingPending.exists() && canRequestPackageInstalls()) {
            launchPackageInstaller(existingPending)
            return
        }

        isBusy = true
        primaryBtn.isEnabled = false
        checkAgainBtn.isEnabled = false
        progressBar.visibility = View.VISIBLE
        progressBar.progress = 0
        setStatus(activity.getString(R.string.update_downloading, 0), UiKit.CYAN)

        downloadJob?.cancel()
        downloadJob = scope.launch {
            val result = updateManager.downloadAndVerifyApk(
                info = info,
                onProgress = { pct, downloaded, total ->
                    activity.runOnUiThread {
                        if (!isShowing) return@runOnUiThread
                        progressBar.progress = pct
                        val msg = if (pct >= 100) {
                            activity.getString(R.string.update_verifying)
                        } else if (total > 0L) {
                            "${activity.getString(R.string.update_downloading, pct)} · ${AppUpdateManager.formatBytes(downloaded)} / ${AppUpdateManager.formatBytes(total)}"
                        } else {
                            activity.getString(R.string.update_downloading, pct)
                        }
                        setStatus(msg, UiKit.CYAN)
                    }
                },
            )
            isBusy = false
            primaryBtn.isEnabled = true
            checkAgainBtn.isEnabled = true
            result.onSuccess { apkFile ->
                pendingInstallFile = apkFile
                progressBar.progress = 100
                launchInstallerOrPermission(apkFile)
            }.onFailure { err ->
                progressBar.visibility = View.GONE
                primaryBtn.text = activity.getString(R.string.update_retry)
                val detail = err.message.orEmpty().ifBlank { "Network error" }
                setStatus(activity.getString(R.string.update_failed_prefix, detail), UiKit.DANGER)
            }
        }
    }

    private fun launchInstallerOrPermission(apkFile: File) {
        if (!canRequestPackageInstalls()) {
            setStatus(activity.getString(R.string.update_allow_unknown_sources), UiKit.AMBER)
            runCatching {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}"),
                )
                activity.startActivity(intent)
            }.onFailure {
                openReleasePage()
            }
            return
        }
        launchPackageInstaller(apkFile)
    }

    private fun launchPackageInstaller(apkFile: File) {
        setStatus(activity.getString(R.string.update_ready_install), UiKit.GREEN)
        runCatching {
            val uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                apkFile,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        }.onFailure { err ->
            val detail = err.message.orEmpty().ifBlank { "Installer unavailable" }
            setStatus(activity.getString(R.string.update_failed_prefix, detail), UiKit.DANGER)
            openReleasePage()
        }
    }

    private fun canRequestPackageInstalls(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            activity.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    private fun openReleasePage() {
        runCatching {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.releaseUrl)))
        }
    }

    private fun setStatus(text: String, color: Int) {
        statusView.text = text
        statusView.setTextColor(color)
        statusView.visibility = View.VISIBLE
    }
}
