package dev.crops

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * A project of one video is made by the very commands of 0.24.0, before there were projects of several: `testdata/commands-0.24.0.txt` was
 * written by that version. A change to them on purpose writes it anew: delete it and run this once.
 */
class SameCommandsTest {
    private val golden = File("../testdata/commands-0.24.0.txt")

    private fun probe(rotation: Int, w: Int, h: Int, fps: Double, codec: String = "hevc", audio: Boolean = true) =
        Export.Probe(LongArray(300) { Math.round(it * 1e6 / fps) + (it % 3) }, minOf(w, h).toLong(), "${codec}_mediacodec", audio, rotation, if (audio) "aac" else "", width = w, height = h,
            color = "range=pc:colorspace=bt709", bitRate = 14_000_000)

    @Test fun oneVideoIsMadeAsBefore() {
        val out = StringBuilder()
        fun say(name: String, s: Studio, p: Export.Probe, presets: List<String?> = listOf(null, "h264q", "hevc26", "hevchw")) {
            out.append("== $name\n")
            s.shots().forEach { out.append("shot ${it.frames} ${it.offset} ${it.from} ${it.to}\n") }
            if (s.soundCount(p.hasAudio) > 0) out.append("mix ${s.mixArgs(p.hasAudio) { "IN" }.joinToString(" ")}\n")
            for (hw in listOf(true, false)) for (id in presets) {
                val j = s.exportJob({ "IN" }, p, hw, "/s", listOf("-metadata", "m=1"), preset = id?.let(Compress::preset))
                j.commands.forEach { out.append("$id $hw ${it.joinToString(" ")}\n") }; j.texts.forEach { (f, t) -> out.append("$f\n$t") }; out.append("${j.result} ${j.startsMs}\n")
            }
        }
        val portrait = probe(-90, 1920, 1080, 30.0); val clips = listOf(Clip(1, 10, 40), Clip(2, 100, 160), Clip(3, 0, 299), Clip(4, 5, 5), Clip(5, 200, 220))
        say("five in a row", Studio(portrait.pts, clips), portrait)
        val cut = portrait.cropped(Crop(0.1, 0.2, 0.5, 0.4)); say("cropped", Studio(cut.pts, clips.take(2)), cut)
        val uhd = probe(0, 3840, 2160, 60.0, "h264"); say("4K at 60", Studio(uhd.pts, clips.take(3)), uhd)
        val mute = probe(180, 1280, 720, 25.0, audio = false); say("no sound", Studio(mute.pts, clips.take(2)), mute)
        say("by hand", Studio(portrait.pts, clips).apply { move(2, -650_010); move(3, 900_000); toRow(4, 0); toggleVideo(5); toggleAudio(2); setVolume(1, 60) }, portrait)
        say("a song", Studio(portrait.pts, clips.take(2)).apply { addMusic("/song.mp3", "Song", 9_000_000); placeMusic(-500_000, 0, 0) }, portrait)
        say("the whole with a song", Studio(portrait.pts).apply { addMusic("/song.mp3", "Song", 9_000_000); toggleAudio(Studio.WHOLE) }, portrait)
        if (!golden.exists()) golden.writeText(out.toString())
        golden.readText().lines().zip(out.lines()).forEachIndexed { i, (was, now) -> assertEquals("line ${i + 1}", was, now) }
        assertEquals(golden.readText().length, out.length)
    }
}
