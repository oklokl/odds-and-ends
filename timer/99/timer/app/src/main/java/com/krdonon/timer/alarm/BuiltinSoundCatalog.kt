package com.krdonon.timer.alarm

import android.content.Context
import android.content.res.AssetManager
import android.media.MediaPlayer
import java.io.File
import java.io.FileOutputStream
import java.text.Collator
import java.util.Locale

data class BuiltinSoundItem(
    val relativePath: String,
    val displayName: String,
    val categoryPath: String,
) {
    val assetPath: String
        get() = "${BuiltinSoundCatalog.SET_ROOT_DIR}/$relativePath"
}

data class BuiltinSoundCategory(
    val categoryPath: String,
    val displayTitle: String,
    val items: List<BuiltinSoundItem>,
)

object BuiltinSoundCatalog {
    const val DEFAULT_ALARM_ASSET = "alarm_sound.mp3"
    const val SET_ROOT_DIR = "set"
    private val SUPPORTED_EXTENSIONS = setOf("wav", "mp3", "m4a")
    private const val FALLBACK_CACHE_DIR = "builtin_sound_cache"

    fun isSupportedAudioFileName(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.ROOT)
        return ext in SUPPORTED_EXTENSIONS
    }

    fun stripExtension(fileName: String): String {
        val dotIdx = fileName.lastIndexOf('.')
        return if (dotIdx > 0) fileName.substring(0, dotIdx) else fileName
    }

    fun assetExists(context: Context, relativePath: String): Boolean {
        if (relativePath.isBlank()) return false
        val normalized = normalizeRelativePath(relativePath)
        return runCatching {
            context.assets.open("$SET_ROOT_DIR/$normalized").use { true }
        }.getOrDefault(false)
    }

    fun normalizeRelativePath(relativePath: String): String {
        return relativePath.trim()
            .replace('\\', '/')
            .trimStart('/')
            .removePrefix("$SET_ROOT_DIR/")
    }

    fun loadCategories(
        context: Context,
        rootCategoryTitle: String,
        locale: Locale = Locale.getDefault(),
    ): List<BuiltinSoundCategory> {
        val am = context.assets
        val discovered = mutableListOf<BuiltinSoundItem>()
        collectRecursively(am, currentRelDir = "", out = discovered)
        if (discovered.isEmpty()) return emptyList()

        val comparator = naturalComparator(locale)
        val grouped = discovered.groupBy { it.categoryPath }

        val sortedCategories = grouped.keys.sortedWith { a, b ->
            when {
                a == b -> 0
                a.isEmpty() -> -1
                b.isEmpty() -> 1
                else -> compareFolderPaths(a, b, comparator)
            }
        }

        return sortedCategories.mapNotNull { categoryPath ->
            val items = grouped[categoryPath].orEmpty().sortedWith { left, right ->
                val byName = comparator.compare(left.displayName, right.displayName)
                if (byName != 0) byName else comparator.compare(left.relativePath, right.relativePath)
            }
            if (items.isEmpty()) {
                null
            } else {
                val title = if (categoryPath.isEmpty()) {
                    rootCategoryTitle
                } else {
                    categoryPath.replace("/", " / ")
                }
                BuiltinSoundCategory(
                    categoryPath = categoryPath,
                    displayTitle = title,
                    items = items,
                )
            }
        }
    }

    private fun collectRecursively(
        assets: AssetManager,
        currentRelDir: String,
        out: MutableList<BuiltinSoundItem>,
    ) {
        val assetDir = if (currentRelDir.isEmpty()) SET_ROOT_DIR else "$SET_ROOT_DIR/$currentRelDir"
        val entries = runCatching { assets.list(assetDir) }.getOrNull() ?: return

        for (entry in entries) {
            if (entry.isBlank()) continue
            val childRel = if (currentRelDir.isEmpty()) entry else "$currentRelDir/$entry"
            val childAssetPath = "$SET_ROOT_DIR/$childRel"
            val grandChildren = runCatching { assets.list(childAssetPath) }.getOrNull()
            if (!grandChildren.isNullOrEmpty()) {
                collectRecursively(assets, childRel, out)
            } else if (isSupportedAudioFileName(entry)) {
                out += BuiltinSoundItem(
                    relativePath = childRel,
                    displayName = stripExtension(entry),
                    categoryPath = currentRelDir,
                )
            }
        }
    }

    private fun compareFolderPaths(a: String, b: String, comparator: Comparator<String>): Int {
        val partsA = a.split('/')
        val partsB = b.split('/')
        val minSize = minOf(partsA.size, partsB.size)
        for (i in 0 until minSize) {
            val cmp = comparator.compare(partsA[i], partsB[i])
            if (cmp != 0) return cmp
        }
        return partsA.size.compareTo(partsB.size)
    }

    /**
     * Configures [MediaPlayer] data source for an asset path (e.g. "alarm_sound.mp3" or "set/...").
     * Prefers [AssetManager.openFd] for zero-copy playback and falls back to an on-demand
     * single-file cache copy only if the asset is compressed.
     */
    fun setMediaPlayerAssetDataSource(
        context: Context,
        mediaPlayer: MediaPlayer,
        assetPath: String,
    ) {
        val openFdResult = runCatching {
            context.assets.openFd(assetPath).use { afd ->
                mediaPlayer.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
        }
        if (openFdResult.isSuccess) return

        val cacheDir = File(context.cacheDir, FALLBACK_CACHE_DIR).apply { mkdirs() }
        // Keep cache bounded by clearing stale temporary decoded files
        cacheDir.listFiles()?.forEach { oldFile ->
            runCatching { oldFile.delete() }
        }
        val ext = assetPath.substringAfterLast('.', "audio")
        val tempFile = File(cacheDir, "active_sound_${assetPath.hashCode() and 0x7fffffff}.$ext")
        context.assets.open(assetPath).use { input ->
            FileOutputStream(tempFile).use { output ->
                input.copyTo(output)
            }
        }
        mediaPlayer.setDataSource(tempFile.absolutePath)
    }

    fun naturalComparator(locale: Locale = Locale.getDefault()): Comparator<String> {
        val collator = Collator.getInstance(locale).apply {
            strength = Collator.SECONDARY
        }
        return Comparator { s1, s2 -> compareNatural(s1, s2, collator) }
    }

    internal fun compareNatural(
        left: String,
        right: String,
        collator: Collator = Collator.getInstance(Locale.getDefault()).apply {
            strength = Collator.SECONDARY
        },
    ): Int {
        if (left == right) return 0
        var i = 0
        var j = 0
        val len1 = left.length
        val len2 = right.length

        while (i < len1 && j < len2) {
            val c1 = left[i]
            val c2 = right[j]
            val d1 = c1 in '0'..'9'
            val d2 = c2 in '0'..'9'

            if (d1 && d2) {
                val start1 = i
                while (i < len1 && left[i] in '0'..'9') i++
                val start2 = j
                while (j < len2 && right[j] in '0'..'9') j++

                val num1 = left.substring(start1, i)
                val num2 = right.substring(start2, j)
                val cmp = compareUnsignedNumericStrings(num1, num2)
                if (cmp != 0) return cmp
                // Same numeric value (e.g. "02" vs "2"): shorter token first, or raw tie-breaker
                if (num1.length != num2.length) {
                    return num1.length.compareTo(num2.length)
                }
            } else if (d1 != d2) {
                return if (d1) -1 else 1
            } else {
                val start1 = i
                while (i < len1 && left[i] !in '0'..'9') i++
                val start2 = j
                while (j < len2 && right[j] !in '0'..'9') j++

                val chunk1 = left.substring(start1, i)
                val chunk2 = right.substring(start2, j)
                val cmp = collator.compare(chunk1, chunk2)
                if (cmp != 0) return cmp
                val rawCmp = chunk1.compareTo(chunk2, ignoreCase = true)
                if (rawCmp != 0) return rawCmp
            }
        }
        return len1.compareTo(len2)
    }

    private fun compareUnsignedNumericStrings(a: String, b: String): Int {
        val trimA = a.trimStart('0')
        val trimB = b.trimStart('0')
        if (trimA.length != trimB.length) {
            return trimA.length.compareTo(trimB.length)
        }
        return trimA.compareTo(trimB)
    }
}
