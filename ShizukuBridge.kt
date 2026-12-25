package com.mike.shizuguard

import android.content.Context
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

object ShizukuBridge {

    const val SHIZUKU_PERMISSION_REQUEST_CODE = 9042

    /**
     * Solicita explícitamente el binder a Shizuku / Shizuku Next si aún no ha llegado.
     */
    fun requestBinder(context: Context) {
        try {
            if (!Shizuku.pingBinder()) {
                ShizukuProvider.requestBinderForNonProviderProcess(context.applicationContext)
            }
        } catch (_: Throwable) {
        }
    }

    fun getStatus(): ShizukuMode {
        return try {
            if (!Shizuku.pingBinder()) {
                ShizukuMode.NOT_RUNNING
            } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                ShizukuMode.CONNECTED
            } else {
                ShizukuMode.NO_PERMISSION
            }
        } catch (_: Throwable) {
            ShizukuMode.NOT_RUNNING
        }
    }

    fun isReady(): Boolean = getStatus() == ShizukuMode.CONNECTED

    fun requestPermission() {
        try {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
            }
        } catch (_: Throwable) {
        }
    }

    fun getDiagnosticInfo(): String {
        return try {
            val ping = Shizuku.pingBinder()
            if (!ping) {
                "pingBinder=false (Shizuku no envió el binder aún)"
            } else {
                val perm = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                val uid = try { Shizuku.getUid() } catch (_: Throwable) { -1 }
                val ver = try { Shizuku.getVersion() } catch (_: Throwable) { -1 }
                "pingBinder=true, permiso=$perm, uid=$uid, ver=$ver"
            }
        } catch (t: Throwable) {
            "Error: ${t.message}"
        }
    }

    /**
     * Ejecuta comandos reales en el shell privilegiado de Shizuku / Shizuku Next.
     */
    fun execShell(command: String, timeoutSeconds: Long = 15L): Pair<Boolean, String> {
        if (!isReady()) return false to ""
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val process = method.invoke(
                null,
                arrayOf("sh", "-c", command),
                null,
                null
            ) as Process

            val output = StringBuilder()
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                output.append(line).append("\n")
            }
            reader.close()

            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroy()
                return false to output.toString()
            }
            (process.exitValue() == 0) to output.toString()
        } catch (t: Throwable) {
            false to (t.message ?: "Error Shizuku")
        }
    }

    /**
     * Aplica las 3 capas de autoblindaje a nivel sistema para que Android jamás hiberne a ShizuGuard.
     */
    fun applySelfShield(context: Context): Boolean {
        if (!isReady()) return false
        val pkg = context.packageName
        val cmd = listOf(
            "dumpsys deviceidle whitelist +$pkg",
            "appops set $pkg RUN_ANY_IN_BACKGROUND allow",
            "cmd app_hibernation set-state $pkg false"
        ).joinToString(" ; ")
        val (ok, _) = execShell(cmd, timeoutSeconds = 10L)
        return ok
    }
}
