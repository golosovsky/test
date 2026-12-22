package dev.crops

/** Android-free editing state for one video: IN/OUT marks, clips, and ordered selection. */
class Session {

    /** Inclusive frame range a..b. */
    data class Clip(val id: Int, val a: Int, val b: Int) {
        val frames get() = a..b
    }

    val clips = mutableListOf<Clip>()
    /** Selected clip ids, in the order they were picked. */
    val selection = mutableListOf<Int>()
    var multi = false
        private set
    var pendingIn: Int? = null
        private set
    /** The next clip's number, and so its colour. */
    var nextId = 1
        private set

    /** Back to a saved state. */
    fun restore(s: SavedSession) {
        clips.clear(); clips += s.clips
        selection.clear(); selection += s.picks
        multi = s.multi && s.picks.isNotEmpty(); pendingIn = s.pendingIn; nextId = s.nextId
    }

    /** First press sets IN at [frame]; the second sets OUT and creates the clip (either order works). */
    fun mark(frame: Int): Clip? {
        val start = pendingIn ?: run { pendingIn = frame; return null }
        pendingIn = null
        return Clip(nextId++, minOf(start, frame), maxOf(start, frame)).also { clips += it }
    }

    /** Tap: in multi-select it adds/removes; otherwise it selects that clip alone (tap again to clear). Returns the clip if now solely selected. */
    fun tap(id: Int): Clip? {
        if (multi) { toggle(id); return null }
        if (selection == listOf(id)) { selection.clear(); return null }
        selection.clear(); selection += id
        return clips.first { it.id == id }
    }

    /** Long press starts multi-select with this clip as ① (or toggles it if already multi-selecting). */
    fun longPress(id: Int) {
        if (!multi) { multi = true; selection.clear() }
        toggle(id)
    }

    fun remove(id: Int) {
        clips.removeAll { it.id == id }
        selection.remove(id)
        if (selection.isEmpty()) multi = false
    }

    /** 1-based pick number shown on the chip while multi-selecting, else null. */
    fun pickNumber(id: Int) = if (multi) selection.indexOf(id).takeIf { it >= 0 }?.plus(1) else null

    fun selectedClips() = selection.mapNotNull { id -> clips.find { it.id == id } }

    private fun toggle(id: Int) {
        if (!selection.remove(id)) selection += id
        if (selection.isEmpty()) multi = false
    }
}
