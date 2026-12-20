package io.airpilot.android.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity

/**
 * Opt-in transparent Digital Assistant trampoline (`android.intent.action.ASSIST`).
 * Summons AirPilot over whichever app is currently open without returning to Home,
 * only when the user explicitly selects AirPilot as their Android Digital Assistant.
 */
class AssistLaunchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_AUTO_START, true)
                .putExtra(MainActivity.EXTRA_STAY_IN_APP, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
}
