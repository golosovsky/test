package dev.crops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where an artifact came from (in its own metadata), and how a snapshot follows that back to the original. */
class OriginTest {

    private fun probe(frames: Int, origin: Origin? = null, step: Long = 33_333) =
        Export.Probe(LongArray(frames) { it * step }, 1080, "hevc_mediacodec", true, origin = origin)

    @Test fun roundTripsThroughTheCommentTag() {
        val o = Origin(Origin.EXPORT, "content://media/external/video/media/42", "/storage/emulated/0/DCIM/Camera/a b \"c\".mp4", 142, 4_733_333, listOf(80..95, 27..42))
        assertEquals(o, Origin.decode(o.encode()))
        assertNull(Origin.decode(null)); assertNull(Origin.decode("")); assertNull(Origin.decode("Shot on a phone"))
        assertNull(Origin.decode("""{"crops":2,"kind":"export"}""")); assertNull(Origin.decode("{broken"))
        assertNull("no clips", Origin.decode("""{"crops":1,"kind":"export","source":"x","frames":1,"lastUs":0,"clips":[]}"""))
        assertNull("backwards clip", Origin.decode("""{"crops":1,"kind":"export","source":"x","frames":9,"lastUs":0,"clips":[[5,2]]}"""))
    }

    @Test fun exportFramesMapToSourceFramesInPickOrder() {
        // clip #2 (f80..f95) then clip #1 (f27..f42): 32 frames
        val o = Origin(Origin.EXPORT, "s", null, 142, 0, listOf(80..95, 27..42))
        assertEquals(32, o.total)
        assertEquals(80, o.sourceFrame(0)); assertEquals(95, o.sourceFrame(15))
        assertEquals(27, o.sourceFrame(16)); assertEquals(42, o.sourceFrame(31))
        assertNull(o.sourceFrame(32)); assertNull(o.sourceFrame(-1))
    }

    @Test fun compressedIsOneToOne() {
        val o = Origin(Origin.COMPRESS, "s", null, 142, 0, listOf(0..141))
        for (j in 0..141) assertEquals(j, o.sourceFrame(j))
    }

    @Test fun snapshotGoesBackToTheOriginal() {
        val original = probe(142)
        val export = probe(32, Origin.of(Origin.EXPORT, "orig", "/DCIM/a.mp4", original, listOf(80..95, 27..42)))
        val pick = Snapshot.resolve("export", export, 20, { it }, { if (it == "orig") original else null })
        assertEquals("orig", pick.uri); assertEquals(31, pick.frame); assertEquals(original, pick.probe)
    }

    @Test fun followsAChainOfArtifacts() {
        // original -> compressed -> export of the compressed video
        val original = probe(142)
        val compressed = probe(142, Origin.of(Origin.COMPRESS, "orig", null, original, listOf(0..141)))
        val export = probe(10, Origin.of(Origin.EXPORT, "comp", null, compressed, listOf(50..59)))
        val all = mapOf("orig" to original, "comp" to compressed)
        val pick = Snapshot.resolve("export", export, 3, { it }, { all[it] })
        assertEquals("orig", pick.uri); assertEquals(53, pick.frame); assertEquals(2, pick.steps.count { "→" in it })
    }

    @Test fun fallsBackToTheArtifactWhenAnythingIsOff() {
        val original = probe(142)
        val export = probe(16, Origin.of(Origin.EXPORT, "orig", null, original, listOf(80..95)))
        fun pick(p: Export.Probe, sources: Map<String, Export.Probe>) = Snapshot.resolve("export", p, 5, { it }, { sources[it] })
        // the original is gone (deleted, or not readable any more)
        pick(export, emptyMap()).let { assertEquals("export", it.uri); assertEquals(5, it.frame) }
        // a different video now has the original's name: other frame count
        pick(export, mapOf("orig" to probe(141))).let { assertEquals("export", it.uri) }
        // same count, other timing
        pick(export, mapOf("orig" to probe(142, step = 33_334))).let { assertEquals("export", it.uri) }
        // the artifact itself was changed (re-cut elsewhere): its frame count no longer matches
        pick(probe(15, export.origin), mapOf("orig" to original)).let { assertEquals("export", it.uri) }
        // not an artifact at all
        Snapshot.resolve("x", original, 7, { it }, { error("must not look") }).let { assertEquals("x", it.uri); assertEquals(7, it.frame) }
    }

    @Test fun stopsOnALoop() {
        val a = probe(5, Origin(Origin.COMPRESS, "a", null, 5, 4 * 33_333, listOf(0..4)))
        val pick = Snapshot.resolve("a", a, 2, { it }, { a }, maxDepth = 4)
        assertEquals(2, pick.frame); assertEquals(4, pick.steps.size)
    }
}
