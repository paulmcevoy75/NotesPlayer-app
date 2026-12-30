package com.clickwheel.app

import com.clickwheel.app.meta.NameParser
import com.clickwheel.app.meta.Text

/** Finds songs that are on the phone more than once. Plain arithmetic on plain data, so it can be tested without a phone. */
object Duplicates {
    /** One song file. [albumSongs] is how many songs its album has. */
    data class Item(
        val id: Long, val fileName: String, val folder: String, val title: String, val artist: String, val album: String,
        val albumKey: String, val ms: Long, val size: Long, val albumSongs: Int = 1, val addedAt: Long = 0,
    )

    /** Copies of one song, the one to keep first. [exact]: the files are identical, byte for byte. */
    data class Group(val exact: Boolean, val items: List<Item>) {
        val keep get() = items.first()
    }

    /** Files worth reading in full: only files of the same size can be identical. */
    fun sameSize(items: List<Item>): List<List<Item>> =
        items.filter { it.size > 0 }.groupBy { it.size }.values.filter { it.size > 1 }

    private val copyMark = Regex("(?i)\\s*(?:\\(\\d{1,2}\\)|[-_ ]+copy(?:\\s*\\d+)?)\\s*$")
    private fun isCopyName(f: String) = copyMark.containsMatchIn(NameParser.stripExtension(f))
    private fun plainName(f: String) = Text.norm(NameParser.stripExtension(f).replace(copyMark, ""))

    /** The copy on the fullest album stays; then the one not called "(1)" or "copy"; then the bigger file; then the older one. */
    private val best = compareByDescending<Item> { it.albumSongs }.thenBy { isCopyName(it.fileName) }
        .thenByDescending { it.size }.thenBy { it.addedAt }.thenBy { it.id }

    /**
     * @param hash a fingerprint of a whole file's contents by id, for the files in [sameSize]; without one a file
     *   never counts as an exact copy.
     */
    fun find(items: List<Item>, hash: Map<Long, String>): List<Group> {
        val exact = sameSize(items).flatMap { g -> g.filter { it.id in hash }.groupBy { hash[it.id] }.values }.filter { it.size > 1 }
            .map { Group(true, it.sortedWith(best)) }
        // of each set of identical files only the one that stays is compared further
        val extra = exact.flatMap { g -> g.items.drop(1).map { it.id } }.toSet()
        val same = ArrayList<Group>()
        items.filter { it.id !in extra && it.ms > 0 && Text.norm(it.title).isNotBlank() && Text.norm(it.artist) !in setOf("", "unknown artist") }
            .groupBy { Text.norm(it.title) + "|" + Text.norm(Library.artistShelf(it.artist)) }.values.filter { it.size > 1 }.forEach { g ->
                val left = g.sortedWith(best).toMutableList()
                while (left.size > 1) {
                    val first = left.removeAt(0)
                    // two takes on one album ("Confessin'" twice on a Django disc) aren't copies, unless the file names say so
                    val copies = ArrayList<Item>()
                    for (o in left) if (kotlin.math.abs(o.ms - first.ms) <= 2000 && (copies + first).all { c ->
                            c.albumKey != o.albumKey || plainName(c.fileName) == plainName(o.fileName) }) copies += o
                    if (copies.isNotEmpty()) { same += Group(false, listOf(first) + copies); left.removeAll(copies) }
                }
            }
        val byName = compareBy<Group>({ Text.norm(it.keep.artist) }, { Text.norm(it.keep.title) })
        return exact.sortedWith(byName) + same.sortedWith(byName)
    }

    /** The files to delete that are safe to: at least one copy in every group always stays. */
    fun safe(groups: List<Group>, picked: Set<Long>): Set<Long> {
        val out = picked.toMutableSet()
        for (g in groups) if (g.items.all { it.id in out }) out -= g.keep.id
        return out
    }

    /** For each deleted copy, the copy that takes over its place in playlists and favorites. */
    fun heirs(groups: List<Group>, gone: Set<Long>): Map<Long, Long> = buildMap {
        // a file can be the kept one of an exact group and a copy in another: follow it to one that's still there
        val direct = HashMap<Long, Long>()
        for (g in groups) { val stays = g.items.firstOrNull { it.id !in gone } ?: continue; g.items.filter { it.id in gone }.forEach { direct[it.id] = stays.id } }
        for (g in groups) if (g.items.all { it.id in gone }) g.items.drop(1).forEach { direct.putIfAbsent(it.id, g.keep.id) }
        for (id in direct.keys) { var to = direct[id]; var n = 0; while (to != null && to in gone && n++ < 5) to = direct[to]; if (to != null && to !in gone) put(id, to) }
    }

    /** What's left to show once some files are gone. */
    fun without(groups: List<Group>, gone: Set<Long>): List<Group> =
        groups.map { g -> g.copy(items = g.items.filter { it.id !in gone }) }.filter { it.items.size > 1 }
}
