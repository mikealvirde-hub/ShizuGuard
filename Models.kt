package com.mike.shizuguard

enum class ShizukuMode {
    CONNECTED,
    NO_PERMISSION,
    NOT_RUNNING
}

data class RunningAppInfo(
    val packageName: String,
    val appName: String,
    val ramMb: Int,
    val isSystem: Boolean,
    val isProtected: Boolean,
    val protectionReason: String = ""
)

data class RamSnapshot(
    val totalRamMb: Long,
    val usedRamMb: Long,
    val usedPercent: Int,
    val apps: List<RunningAppInfo>,
    val usingShizuku: Boolean,
    val timestampMs: Long = System.currentTimeMillis()
)

data class JunkAnalysis(
    val corpsesCount: Int,
    val corpsesBytes: Long,
    val tempFilesCount: Int,
    val tempFilesBytes: Long,
    val emptyDirsCount: Int,
    val canCleanGlobalCache: Boolean,
    val hasStoragePermission: Boolean
) {
    val totalFileBytes: Long get() = corpsesBytes + tempFilesBytes
    val totalItems: Int get() = corpsesCount + tempFilesCount + emptyDirsCount
}

data class CleanRecord(
    val timestampMs: Long,
    val cacheFreedMb: Float,
    val junkFreedMb: Float,
    val filesRemoved: Int,
    val modeLabel: String,
    val triggerLabel: String
)

data class SoftCloseResult(
    val closedCount: Int,
    val ramFreedMb: Int,
    val usedShizuku: Boolean,
    val timestampMs: Long = System.currentTimeMillis()
)

data class InstalledAppItem(
    val packageName: String,
    val appName: String,
    val isSystem: Boolean,
    val isDefaultProtected: Boolean,
    val defaultReason: String,
    val isUserWhitelisted: Boolean
)
