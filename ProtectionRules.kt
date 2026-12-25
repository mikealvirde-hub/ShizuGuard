package com.mike.shizuguard

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings

object ProtectionRules {

    private val coreSystemExact = setOf(
        "android",
        "com.android.systemui",
        "com.android.phone",
        "com.android.server.telecom",
        "com.android.providers.telephony",
        "com.android.mms",
        "com.android.mms.service",
        "com.google.android.apps.messaging",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.android.bluetooth",
        "com.android.wifi.resources",
        "com.android.networkstack",
        "com.android.networkstack.inprocess",
        "com.google.android.networkstack",
        "com.android.connectivity.resources",
        "com.android.settings",
        "com.android.shell",
        "com.android.se",
        "com.android.nfc",
        "com.android.inputmethod.latin",
        "com.google.android.inputmethod.latin",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.externalstorage",
        "com.android.providers.media",
        "com.android.providers.media.module",
        "com.google.android.providers.media.module",
        "com.android.keychain",
        "com.android.vending",
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.google.android.ext.services",
        // ShizuGuard y Shizuku / Shizuku Next (siempre intocables)
        "com.mike.shizuguard",
        "moe.shizuku.privileged.api",
        "moe.shizuku.manager",
        "io.github.vvb2060.shizuku",
        "com.shizuku.next"
    )

    private val coreSystemKeywords = listOf(
        "telecom",
        "telephony",
        "incallui",
        "systemui",
        "bluetooth",
        "wifi",
        "networkstack",
        "carrier",
        "ims",
        "qti.telephony",
        "mediatek.ims",
        "unisoc",
        "shizuku",
        "launcher",
        "trebuchet",
        "nexuslauncher",
        "inputmethod",
        "keyboard"
    )

    private val whatsappPackages = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b"
    )

    private val bankingKeywords = listOf(
        "bbva",
        "bancomer",
        "banamex",
        "citibanamex",
        "santander",
        "banorte",
        "hsbc",
        "scotiabank",
        "bancoazteca",
        "azteca",
        "banregio",
        "inbursa",
        "afirme",
        "banbajio",
        "banjercito",
        "bancoppel",
        "coppel",
        "nu.production",
        "nubank",
        "mercadopago",
        "paypal",
        "stori",
        "klar",
        "heybanco",
        "spinbyoxxo",
        "fondeadora",
        "uala",
        "didi.pay",
        "wallet",
        "bank",
        "banco",
        "banca"
    )

    fun getDefaultLauncherPackage(context: Context): String? {
        return try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val res = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            res?.activityInfo?.packageName
        } catch (_: Exception) {
            null
        }
    }

    fun getDefaultInputMethodPackage(context: Context): String? {
        return try {
            val id = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            id?.substringBefore("/")
        } catch (_: Exception) {
            null
        }
    }

    fun getDefaultProtectionReason(context: Context, packageName: String): String? {
        val pkg = packageName.lowercase()

        if (pkg == context.packageName.lowercase()) return "Autoblindaje"
        if (pkg.contains("shizuku")) return "Vínculo Shizuku"
        if (pkg in whatsappPackages) return "WhatsApp"

        val launcher = getDefaultLauncherPackage(context)?.lowercase()
        if (launcher != null && pkg == launcher) return "Launcher"

        val ime = getDefaultInputMethodPackage(context)?.lowercase()
        if (ime != null && pkg == ime) return "Teclado"

        if (pkg in coreSystemExact) return "Núcleo Sistema"
        if (coreSystemKeywords.any { pkg.contains(it) }) return "Núcleo Sistema"

        if (bankingKeywords.any { pkg.contains(it) }) return "App Bancaria"

        return null
    }

    fun isProtected(context: Context, packageName: String, userWhitelist: Set<String>): Pair<Boolean, String> {
        val defaultReason = getDefaultProtectionReason(context, packageName)
        if (defaultReason != null) return true to defaultReason
        if (packageName in userWhitelist) return true to "Lista Blanca"
        return false to ""
    }
}
