// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Peter Adel / AirPilot Contributors
// https://github.com/0PeterAdel/airpilot

package io.airpilot.android

import io.airpilot.android.bridge.RawCommandOutput
import io.airpilot.android.bridge.RootBroker
import io.airpilot.android.bridge.SuCommandRunner
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean

class RootBrokerTest {

    @Test
    fun guardrails_blockDestructivePatternsUnlessConfirmed() {
        val destructiveCommands = listOf(
            "rm -rf /",
            "rm -fr /system",
            "rm -r -f /data",
            "rm --no-preserve-root -rf /",
            "mkfs.ext4 /dev/block/sda1",
            "dd if=/dev/zero of=/dev/block/bootdevice/by-name/boot",
            "reboot",
            "svc power reboot",
            "fastboot flash boot boot.img",
            "flash_image recovery /sdcard/rec.img",
        )
        for (cmd in destructiveCommands) {
            val verdict = RootBroker.evaluateCommandSafety(cmd)
            assertTrue("Expected destructive guardrail hit for: $cmd", verdict.destructive)
            assertNotNull("Expected rule name for: $cmd", verdict.matchedRule)
        }

        val safeCommands = listOf(
            "id",
            "ls -la /sdcard",
            "getprop ro.build.version.release",
            "cat /proc/meminfo",
            "rm /sdcard/tmp/test.txt",
        )
        for (cmd in safeCommands) {
            val verdict = RootBroker.evaluateCommandSafety(cmd)
            assertFalse("Expected benign command allowed: $cmd", verdict.destructive)
        }
    }

    @Test
    fun execShell_enforcesRootToggleGuardrailsAndAuditJsonl() {
        val rootToggle = AtomicBoolean(false)
        val auditFile = Files.createTempFile("airpilot-audit-", ".jsonl").toFile()
        auditFile.deleteOnExit()
        var ranCount = 0
        val fakeRunner = SuCommandRunner { command, timeoutSec, _, _ ->
            ranCount++
            assertTrue(timeoutSec in 1..RootBroker.MAX_TIMEOUT_SEC)
            RawCommandOutput(
                exitCode = 0,
                stdout = "ran:$command".toByteArray(Charsets.UTF_8),
                stderr = ByteArray(0),
                timedOut = false,
                durationMs = 12L,
            )
        }
        val broker = RootBroker(
            isRootEnabled = { rootToggle.get() },
            auditLogFile = auditFile,
            runner = fakeRunner,
        )

        // 1. Root toggle OFF -> HTTP 403 immediately
        val disabled = broker.execShell("id")
        assertFalse(disabled.allowed)
        assertEquals(403, disabled.httpStatus)
        assertEquals(0, ranCount)

        // 2. Root toggle ON, destructive without confirmation -> HTTP 403
        rootToggle.set(true)
        val blocked = broker.execShell("rm -rf /", confirmDestructive = false)
        assertFalse(blocked.allowed)
        assertEquals(403, blocked.httpStatus)
        assertEquals(0, ranCount)

        // 3. Destructive with explicit confirm_destructive=true -> executes
        val confirmed = broker.execShell("reboot", timeoutSec = 999, confirmDestructive = true)
        assertTrue(confirmed.allowed)
        assertEquals(200, confirmed.httpStatus)
        assertTrue(confirmed.confirmedDestructive)
        assertEquals(1, ranCount)

        // 4. Verify JSONL audit records
        val lines = auditFile.readLines().filter { it.isNotBlank() }
        assertEquals(3, lines.size)
        val rec0 = JSONObject(lines[0])
        assertEquals("device.shell_su", rec0.getString("tool"))
        assertEquals(64, rec0.getString("cmd_hash").length)
        assertEquals(-403, rec0.getInt("exit_code"))
        assertFalse(rec0.getBoolean("allowed"))
        assertTrue(rec0.getString("timestamp").isNotBlank())

        val rec2 = JSONObject(lines[2])
        assertEquals(0, rec2.getInt("exit_code"))
        assertTrue(rec2.getBoolean("allowed"))
        assertTrue(rec2.getBoolean("confirmed_destructive"))
    }

    @Test
    fun sha256Helpers_matchKnownTestVectorsAndFiles() {
        val emptySha = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        val abcSha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertEquals(emptySha, RootBroker.sha256Hex(""))
        assertEquals(abcSha, RootBroker.sha256Hex("abc"))

        val tmpFile = File.createTempFile("airpilot-sha-", ".txt")
        tmpFile.deleteOnExit()
        tmpFile.writeText("abc", Charsets.UTF_8)
        assertEquals(abcSha, RootBroker.sha256File(tmpFile))
        assertEquals(abcSha, RootBroker.parseSha256FromOutput("${abcSha.uppercase()}  /data/local/tmp/a.txt"))
        assertNull(RootBroker.parseSha256FromOutput("not-a-hash"))
    }

    @Test
    fun checkRootAvailability_detectsUid0() {
        val rooted = RootBroker(
            isRootEnabled = { true },
            runner = { _, _, _, _ ->
                RawCommandOutput(0, "uid=0(root) gid=0(root)".toByteArray(), ByteArray(0), false, 7L)
            },
        )
        val ok = rooted.checkRootAvailability()
        assertTrue(ok.available)
        assertTrue(ok.uidOutput.contains("uid=0"))

        val unrooted = RootBroker(
            isRootEnabled = { true },
            runner = { _, _, _, _ ->
                RawCommandOutput(1, "uid=2000(shell)".toByteArray(), "Permission denied".toByteArray(), false, 5L)
            },
        )
        assertFalse(unrooted.checkRootAvailability().available)
    }

    @Test
    fun writeFileVerified_computesBeforeAndAfterHashesAndGuardsSensitivePaths() {
        val payload = "hello airpilot".toByteArray(Charsets.UTF_8)
        val beforeHash = RootBroker.sha256Hex("old content")
        val afterHash = RootBroker.sha256Hex(payload)

        var step = 0
        val broker = RootBroker(
            isRootEnabled = { true },
            runner = { _, _, _, _ ->
                when (step++) {
                    0 -> RawCommandOutput(0, "$beforeHash  /sdcard/note.txt\n".toByteArray(), ByteArray(0), false, 4L)
                    1 -> RawCommandOutput(0, ByteArray(0), ByteArray(0), false, 6L)
                    else -> RawCommandOutput(0, "$afterHash  /sdcard/note.txt\n".toByteArray(), ByteArray(0), false, 4L)
                }
            },
        )

        val blocked = broker.writeFileVerified("/system/build.prop", payload, confirmDestructive = false)
        assertFalse(blocked.allowed)
        assertEquals(403, blocked.httpStatus)

        val ok = broker.writeFileVerified("/sdcard/note.txt", payload, confirmDestructive = false)
        assertTrue(ok.allowed)
        assertEquals(200, ok.httpStatus)
        assertEquals(beforeHash, ok.sha256Before)
        assertEquals(afterHash, ok.sha256After)
        assertTrue(ok.verified)
        assertEquals(payload.size, ok.bytesWritten)
    }

    @Test
    fun dispatchInput_validatesParametersAndFormatsSafeCommands() {
        val captured = mutableListOf<String>()
        val broker = RootBroker(
            isRootEnabled = { true },
            runner = { cmd, _, _, _ ->
                captured += cmd
                RawCommandOutput(0, ByteArray(0), ByteArray(0), false, 3L)
            },
        )

        assertEquals(200, broker.dispatchInput("tap", x = 120, y = 450).httpStatus)
        assertEquals("input tap 120 450", captured.last())

        assertEquals(200, broker.dispatchInput("swipe", x = 10, y = 20, x2 = 30, y2 = 40, durationMs = 250).httpStatus)
        assertEquals("input swipe 10 20 30 40 250", captured.last())

        assertEquals(200, broker.dispatchInput("key", keycode = "KEYCODE_HOME").httpStatus)
        assertEquals("input keyevent KEYCODE_HOME", captured.last())

        assertEquals(400, broker.dispatchInput("key", keycode = "3; reboot").httpStatus)
        assertEquals(400, broker.dispatchInput("tap", x = -1, y = 10).httpStatus)
        assertEquals(400, broker.dispatchInput("unknown").httpStatus)
    }

    @Test
    fun classifyRootFailure_distinguishesPermissionDeniedFromNotRooted() {
        assertEquals(
            io.airpilot.android.bridge.RootStatusKind.PERMISSION_DENIED,
            RootBroker.classifyRootFailure(-1, false, "Cannot run program \"su\": error=13, Permission denied"),
        )
        assertEquals(
            io.airpilot.android.bridge.RootStatusKind.NOT_ROOTED,
            RootBroker.classifyRootFailure(-1, false, "Cannot run program \"su\": error=2, No such file or directory"),
        )
        assertEquals(
            io.airpilot.android.bridge.RootStatusKind.TIMEOUT,
            RootBroker.classifyRootFailure(-124, true, ""),
        )
    }
}
