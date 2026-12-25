package com.mike.shizuguard

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object HybridEngine {

    // Registro en memoria de apps cerradas en modo respaldo para no volver a listarlas hasta que se reabran
    private val fallbackKilledAt = ConcurrentHashMap<String, Long>()

    fun hasUsageStatsPermission(context: Context): Boolean {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    fun hasAllFilesPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    /**
     * Obtiene una fotografía 100% real de la RAM del sistema y de las apps activas.
     */
    fun getRamSnapshot(context: Context, userWhitelist: Set<String>): RamSnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val totalMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(1L)
        val availMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(0L)
        val usedMb = (totalMb - availMb).coerceAtLeast(0L)
        val usedPct = ((usedMb * 100L) / totalMb).toInt().coerceIn(0, 100)

        val pm = context.packageManager
        val shizukuActive = ShizukuBridge.isReady()

        val apps = if (shizukuActive) {
            readProcessesViaShizuku(context, pm, userWhitelist)
        } else {
            readProcessesFallback(context, am, pm, userWhitelist)
        }

        return RamSnapshot(
            totalRamMb = totalMb,
            usedRamMb = usedMb,
            usedPercent = usedPct,
            apps = apps,
            usingShizuku = shizukuActive
        )
    }

    private fun readProcessesViaShizuku(
        context: Context,
        pm: PackageManager,
        userWhitelist: Set<String>
    ): List<RunningAppInfo> {
        val (ok, output) = ShizukuBridge.execShell("dumpsys meminfo", timeoutSeconds = 12L)
        if (!ok || output.isBlank()) {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            return readProcessesFallback(context, am, pm, userWhitelist)
        }

        val pssByPackageKb = mutableMapOf<String, Long>()
        var inSection = false
        val regex = Regex("""^\s*([\d,]+)K:\s+([a-zA-Z0-9._]+)(?::[^\s]+)?\s+\(pid\s+\d+""")

        for (line in output.lineSequence()) {
            if (line.contains("Total PSS by process:")) {
                inSection = true
                continue
            }
            if (inSection) {
                if (line.isBlank() || line.contains("Total PSS by OOM adjustment:")) {
                    break
                }
                val match = regex.find(line) ?: continue
                val kbStr = match.groupValues[1].replace(",", "")
                val pkg = match.groupValues[2]
                val kb = kbStr.toLongOrNull() ?: continue
                pssByPackageKb[pkg] = (pssByPackageKb[pkg] ?: 0L) + kb
            }
        }

        val result = mutableListOf<RunningAppInfo>()
        for ((pkg, kb) in pssByPackageKb) {
            val mb = (kb / 1024L).toInt()
            if (mb <= 0) continue
            val appInfo = try {
                pm.getApplicationInfo(pkg, 0)
            } catch (_: Exception) {
                continue
            }
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val label = try {
                pm.getApplicationLabel(appInfo).toString()
            } catch (_: Exception) {
                pkg
            }
            val (protected, reason) = ProtectionRules.isProtected(context, pkg, userWhitelist)
            result.add(
                RunningAppInfo(
                    packageName = pkg,
                    appName = label,
                    ramMb = mb,
                    isSystem = isSystem,
                    isProtected = protected,
                    protectionReason = reason
                )
            )
        }
        return result.sortedByDescending { it.ramMb }
    }

    private fun readProcessesFallback(
        context: Context,
        am: ActivityManager,
        pm: PackageManager,
        userWhitelist: Set<String>
    ): List<RunningAppInfo> {
        val activePkgs = linkedSetOf<String>()

        am.runningAppProcesses?.forEach { proc ->
            proc.pkgList?.forEach { pkg ->
                val killedTs = fallbackKilledAt[pkg] ?: 0L
                if (System.currentTimeMillis() - killedTs > 15_000L || pkg == context.packageName) {
                    activePkgs.add(pkg)
                }
            }
        }

        if (hasUsageStatsPermission(context)) {
            try {
                val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
                val now = System.currentTimeMillis()
                val stats = usm.queryUsageStats(
                    UsageStatsManager.INTERVAL_DAILY,
                    now - 45L * 60L * 1000L,
                    now
                )
                stats?.filter { stat ->
                    val killedTs = fallbackKilledAt[stat.packageName] ?: 0L
                    stat.lastTimeUsed >= now - 45L * 60L * 1000L && stat.lastTimeUsed > killedTs
                }
                    ?.sortedByDescending { it.lastTimeUsed }
                    ?.forEach { activePkgs.add(it.packageName) }
            } catch (_: Exception) {
            }
        }

        val result = mutableListOf<RunningAppInfo>()
        for (pkg in activePkgs) {
            val appInfo = try {
                pm.getApplicationInfo(pkg, 0)
            } catch (_: Exception) {
                continue
            }
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val label = try {
                pm.getApplicationLabel(appInfo).toString()
            } catch (_: Exception) {
                pkg
            }
            val (protected, reason) = ProtectionRules.isProtected(context, pkg, userWhitelist)
            result.add(
                RunningAppInfo(
                    packageName = pkg,
                    appName = label,
                    ramMb = 0,
                    isSystem = isSystem,
                    isProtected = protected,
                    protectionReason = reason
                )
            )
        }
        return result
    }

    /**
     * Cierre suave en tiempo real con progreso app por app.
     */
    fun performSoftCloseLive(
        context: Context,
        userWhitelist: Set<String>,
        targets: List<RunningAppInfo>,
        onAppClosed: (app: RunningAppInfo, index: Int, total: Int) -> Unit
    ): SoftCloseResult {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val beforeMem = ActivityManager.MemoryInfo()
        am.getMemoryInfo(beforeMem)

        val shizukuActive = ShizukuBridge.isReady()
        val closable = targets.filter { !it.isProtected }
        var closedCount = 0

        closable.forEachIndexed { idx, app ->
            if (shizukuActive) {
                ShizukuBridge.execShell("am kill ${app.packageName}", 5L)
                closedCount++
            } else {
                try {
                    am.killBackgroundProcesses(app.packageName)
                    fallbackKilledAt[app.packageName] = System.currentTimeMillis()
                    closedCount++
                } catch (_: Exception) {
                }
            }
            onAppClosed(app, idx + 1, closable.size)
            try {
                Thread.sleep(90)
            } catch (_: InterruptedException) {
            }
        }

        val afterMem = ActivityManager.MemoryInfo()
        am.getMemoryInfo(afterMem)
        val freedMb = ((afterMem.availMem - beforeMem.availMem) / (1024L * 1024L))
            .toInt()
            .coerceAtLeast(0)

        return SoftCloseResult(
            closedCount = closedCount,
            ramFreedMb = freedMb,
            usedShizuku = shizukuActive
        )
    }

    /**
     * Cierre suave real (`am kill` con Shizuku o `killBackgroundProcesses` en respaldo).
     */
    fun performSoftClose(
        context: Context,
        userWhitelist: Set<String>,
        specificPackage: String? = null
    ): SoftCloseResult {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val beforeMem = ActivityManager.MemoryInfo()
        am.getMemoryInfo(beforeMem)

        val shizukuActive = ShizukuBridge.isReady()
        var closedCount = 0

        if (specificPackage != null) {
            val (protected, _) = ProtectionRules.isProtected(context, specificPackage, userWhitelist)
            if (!protected) {
                if (shizukuActive) {
                    val (ok, _) = ShizukuBridge.execShell("am kill $specificPackage", 6L)
                    if (ok) closedCount = 1
                } else {
                    am.killBackgroundProcesses(specificPackage)
                    fallbackKilledAt[specificPackage] = System.currentTimeMillis()
                    closedCount = 1
                }
            }
        } else {
            val snapshot = getRamSnapshot(context, userWhitelist)
            val targets = snapshot.apps.filter { !it.isProtected }.map { it.packageName }.distinct()

            if (shizukuActive && targets.isNotEmpty()) {
                val batchCmd = targets.joinToString(" ; ") { "am kill $it" }
                ShizukuBridge.execShell(batchCmd, timeoutSeconds = 20L)
                closedCount = targets.size
            } else {
                val now = System.currentTimeMillis()
                targets.forEach { pkg ->
                    try {
                        am.killBackgroundProcesses(pkg)
                        fallbackKilledAt[pkg] = now
                        closedCount++
                    } catch (_: Exception) {
                    }
                }
            }
        }

        try {
            Thread.sleep(250)
        } catch (_: InterruptedException) {
        }

        val afterMem = ActivityManager.MemoryInfo()
        am.getMemoryInfo(afterMem)
        val freedMb = ((afterMem.availMem - beforeMem.availMem) / (1024L * 1024L))
            .toInt()
            .coerceAtLeast(0)

        return SoftCloseResult(
            closedCount = closedCount,
            ramFreedMb = freedMb,
            usedShizuku = shizukuActive
        )
    }

    fun analyzeJunk(context: Context): JunkAnalysis {
        val shizukuActive = ShizukuBridge.isReady()
        val hasStorage = hasAllFilesPermission()
        val installedPkgs = getInstalledPackageSet(context)

        var corpsesCount = 0
        var corpsesBytes = 0L
        var tempCount = 0
        var tempBytes = 0L
        var emptyDirs = 0

        if (shizukuActive) {
            val (_, dataList) = ShizukuBridge.execShell(
                "ls -1 /sdcard/Android/data /sdcard/Android/obb 2>/dev/null",
                timeoutSeconds = 10L
            )
            val orphanFolders = dataList.lineSequence()
                .map { it.trim() }
                .filter { it.contains(".") && !it.startsWith("/") && it !in installedPkgs }
                .distinct()
                .toList()

            corpsesCount = orphanFolders.size
            if (orphanFolders.isNotEmpty()) {
                val duCmd = orphanFolders.take(40).joinToString(" ") {
                    "\"/sdcard/Android/data/$it\" \"/sdcard/Android/obb/$it\""
                }
                val (_, duOut) = ShizukuBridge.execShell("du -sk $duCmd 2>/dev/null", 12L)
                for (line in duOut.lineSequence()) {
                    val kb = line.trim().substringBefore("\t").substringBefore(" ").toLongOrNull() ?: 0L
                    corpsesBytes += kb * 1024L
                }
            }
        }

        if (hasStorage) {
            val root = Environment.getExternalStorageDirectory()
            if (root != null && root.exists()) {
                scanDirectoryForJunk(root, 0) { kind, bytes ->
                    when (kind) {
                        JunkKind.TEMP -> {
                            tempCount++
                            tempBytes += bytes
                        }
                        JunkKind.EMPTY_DIR -> emptyDirs++
                    }
                }
            }
        }

        return JunkAnalysis(
            corpsesCount = corpsesCount,
            corpsesBytes = corpsesBytes,
            tempFilesCount = tempCount,
            tempFilesBytes = tempBytes,
            emptyDirsCount = emptyDirs,
            canCleanGlobalCache = shizukuActive,
            hasStoragePermission = hasStorage
        )
    }

    fun performDeepClean(context: Context, triggerLabel: String): CleanRecord {
        val shizukuActive = ShizukuBridge.isReady()
        val hasStorage = hasAllFilesPermission()
        val installedPkgs = getInstalledPackageSet(context)

        var cacheFreedBytes = 0L
        var junkFreedBytes = 0L
        var filesRemoved = 0

        if (shizukuActive) {
            val beforeFree = getDataFreeBytes()
            ShizukuBridge.execShell("pm trim-caches 100G", timeoutSeconds = 20L)
            try {
                Thread.sleep(350)
            } catch (_: InterruptedException) {
            }
            val afterFree = getDataFreeBytes()
            cacheFreedBytes = (afterFree - beforeFree).coerceAtLeast(0L)

            val (_, dataOut) = ShizukuBridge.execShell("ls -1 /sdcard/Android/data 2>/dev/null", 8L)
            val orphanData = dataOut.lineSequence()
                .map { it.trim() }
                .filter { it.contains(".") && it !in installedPkgs }
                .toList()

            for (pkg in orphanData) {
                val path = "/sdcard/Android/data/$pkg"
                val (_, duOut) = ShizukuBridge.execShell("du -sk \"$path\" 2>/dev/null", 5L)
                val kb = duOut.trim().substringBefore("\t").substringBefore(" ").toLongOrNull() ?: 0L
                val (rmOk, _) = ShizukuBridge.execShell("rm -rf \"$path\"", 8L)
                if (rmOk) {
                    junkFreedBytes += kb * 1024L
                    filesRemoved++
                }
            }

            val (_, obbOut) = ShizukuBridge.execShell("ls -1 /sdcard/Android/obb 2>/dev/null", 8L)
            val orphanObb = obbOut.lineSequence()
                .map { it.trim() }
                .filter { it.contains(".") && it !in installedPkgs }
                .toList()

            for (pkg in orphanObb) {
                val path = "/sdcard/Android/obb/$pkg"
                val (_, duOut) = ShizukuBridge.execShell("du -sk \"$path\" 2>/dev/null", 5L)
                val kb = duOut.trim().substringBefore("\t").substringBefore(" ").toLongOrNull() ?: 0L
                val (rmOk, _) = ShizukuBridge.execShell("rm -rf \"$path\"", 8L)
                if (rmOk) {
                    junkFreedBytes += kb * 1024L
                    filesRemoved++
                }
            }
        }

        if (hasStorage) {
            val root = Environment.getExternalStorageDirectory()
            if (root != null && root.exists()) {
                val (bytes, count) = deleteJunkInDirectory(root, 0)
                junkFreedBytes += bytes
                filesRemoved += count
            }
        }

        val record = CleanRecord(
            timestampMs = System.currentTimeMillis(),
            cacheFreedMb = cacheFreedBytes / (1024f * 1024f),
            junkFreedMb = junkFreedBytes / (1024f * 1024f),
            filesRemoved = filesRemoved,
            modeLabel = if (shizukuActive) "Shizuku" else "Respaldo",
            triggerLabel = triggerLabel
        )
        PrefsManager(context).addCleanRecord(record)
        return record
    }

    fun getInstalledApps(context: Context, userWhitelist: Set<String>): List<InstalledAppItem> {
        val pm = context.packageManager
        val list = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        return list.mapNotNull { info ->
            val pkg = info.packageName
            val label = try {
                pm.getApplicationLabel(info).toString()
            } catch (_: Exception) {
                pkg
            }
            val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val defaultReason = ProtectionRules.getDefaultProtectionReason(context, pkg)
            InstalledAppItem(
                packageName = pkg,
                appName = label,
                isSystem = isSystem,
                isDefaultProtected = defaultReason != null,
                defaultReason = defaultReason ?: "",
                isUserWhitelisted = pkg in userWhitelist
            )
        }.sortedWith(compareBy<InstalledAppItem> { it.isSystem }.thenBy { it.appName.lowercase() })
    }

    private fun getInstalledPackageSet(context: Context): Set<String> {
        return try {
            context.packageManager.getInstalledApplications(0).map { it.packageName }.toSet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    private fun getDataFreeBytes(): Long {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            stat.availableBytes
        } catch (_: Exception) {
            0L
        }
    }

    private enum class JunkKind { TEMP, EMPTY_DIR }

    private fun isJunkFile(file: File): Boolean {
        val name = file.name.lowercase()
        val parentName = file.parentFile?.name?.lowercase() ?: ""
        if (parentName == ".thumbnails") return true
        return name.endsWith(".tmp") ||
            name.endsWith(".temp") ||
            name.endsWith(".log") ||
            name.endsWith(".bak") ||
            name.endsWith(".cache") ||
            name.startsWith(".thumbdata")
    }

    private fun scanDirectoryForJunk(
        dir: File,
        depth: Int,
        onFound: (JunkKind, Long) -> Unit
    ) {
        if (depth > 5) return
        val name = dir.name
        if (depth == 1 && name.equals("Android", ignoreCase = true)) return

        val children = dir.listFiles() ?: return
        if (children.isEmpty() && depth > 0) {
            onFound(JunkKind.EMPTY_DIR, 0L)
            return
        }
        for (child in children) {
            if (child.isDirectory) {
                scanDirectoryForJunk(child, depth + 1, onFound)
            } else if (child.isFile && isJunkFile(child)) {
                onFound(JunkKind.TEMP, child.length())
            }
        }
    }

    private fun deleteJunkInDirectory(dir: File, depth: Int): Pair<Long, Int> {
        if (depth > 5) return 0L to 0
        if (depth == 1 && dir.name.equals("Android", ignoreCase = true)) return 0L to 0

        var freed = 0L
        var removed = 0
        val children = dir.listFiles() ?: return 0L to 0

        for (child in children) {
            if (child.isDirectory) {
                val (subBytes, subCount) = deleteJunkInDirectory(child, depth + 1)
                freed += subBytes
                removed += subCount
                val remaining = child.listFiles()
                if (remaining != null && remaining.isEmpty() && depth >= 0) {
                    if (child.delete()) removed++
                }
            } else if (child.isFile && isJunkFile(child)) {
                val size = child.length()
                if (child.delete()) {
                    freed += size
                    removed++
                }
            }
        }
        return freed to removed
    }
}
