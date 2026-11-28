package app.mp3video

import kotlin.math.roundToInt

// Všechno, co se týká vzhledu vizualizací, je tady: typy, rozměry, polohy, rozlišení a barvy.
// Rozměry jsou uvedené pro 720p a u jiného rozlišení se přepočítají.

const val GLOW = 6   // síla záře kolem vizualizace

// Počet barev přechodu, který jde v aplikaci nastavit
const val MIN_COLORS = 2
const val MAX_COLORS = 6

// Výchozí barvy přechodu zleva doprava (RGB)
val DEFAULT_COLORS = intArrayOf(0xFF3DDB, 0x9B30FF, 0x3B6CFF, 0x00E5FF)

class Res(val w: Int, val h: Int, val label: String)

val RESOLUTIONS = listOf(Res(848, 480, "480p"), Res(1280, 720, "720p"))

// height = výška vizualizace, margin = odstup od spodního okraje, mask = filtr, který nakreslí
// tvar vizualizace jako černobílou masku (w = šířka videa, vh = výška vizualizace)
enum class Vis(
    val labelRes: Int,
    val height: Int,
    val margin: Int,
    val mask: (w: Int, vh: Int) -> String,
) {
    WAVE(R.string.vis_wave, 200, 30, { w, vh ->
        "[1:a]showwaves=s=${w}x$vh:mode=cline:scale=sqrt:colors=white:rate=25,format=gray[mask]"
    }),
    SPECTRUM(R.string.vis_spectrum, 200, 0, { w, vh ->   // sloupce od spodního okraje
        "[1:a]showfreqs=s=${w}x$vh:mode=bar:fscale=log:ascale=sqrt:colors=white|white:rate=25,format=gray[mask]"
    }),
    MIRROR(R.string.vis_mirror, 220, 0, { w, vh ->
        "[1:a]showcqt=s=${w / 2}x$vh:r=25:axis=0:sono_h=0:bar_g=4:sono_g=4:endfreq=10000:" +
            "bar_v='12*(0.8+f/4000)',format=gray,split[l][r];[l]hflip[l_flip];[r][l_flip]hstack[mask]"
    }),
    NONE(R.string.vis_none, 0, 0, { _, _ -> "" }),
}

val VIS_LIST = listOf(Vis.WAVE, Vis.SPECTRUM, Vis.MIRROR, Vis.NONE)

// Přepočet rozměru z 720p na zvolené rozlišení (vždy sudé číslo)
fun even(base: Int, h: Int): Int = ((base * h / 720.0) / 2).roundToInt() * 2

// Celý filtr: vizualizace je maska, kterou obarví barevný přechod; pak záře a položení na cover
fun graph(vis: Vis, r: Res, colors: IntArray): String {
    val vh = even(vis.height, r.h)
    val margin = even(vis.margin, r.h)
    val mask = vis.mask(r.w, vh)
    val stops = colors.indices.joinToString(":") { String.format("c%d=0x%06X", it, colors[it] and 0xFFFFFF) }
    return "[0:v]${bgFilter(r)}[bg];" +
        "$mask;" +
        "gradients=s=${r.w}x$vh:r=25:$stops:nb_colors=${colors.size}:x0=0:y0=0:x1=${r.w}:y1=0:speed=0,format=rgba[col];" +
        "[col][mask]alphamerge,split[w1][w2];" +
        "[w1]gblur=sigma=$GLOW[glow];" +
        "[glow][w2]overlay[vis];" +
        "[bg][vis]overlay=0:H-h-$margin,format=yuv420p[v]"
}
