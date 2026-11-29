package app.mp3video

import java.io.File

// Sestavení ffmpeg příkazu pro výsledné video

fun bgFilter(r: Res) =
    "scale=${r.w}:${r.h}:force_original_aspect_ratio=decrease," +
        "pad=${r.w}:${r.h}:(ow-iw)/2:(oh-ih)/2:black,format=yuv420p"

// mp3 se kopíruje beze změny, ostatní formáty se překódují
fun audioArgs(a: File) =
    if (a.extension.equals("mp3", ignoreCase = true)) "-c:a copy" else "-c:a aac -b:a 192k"

fun renderCommand(a: File, c: File, out: File, vis: Vis, r: Res, grad: File): String =
    if (vis == Vis.NONE) {
        "-y -loop 1 -framerate 10 -i ${c.path} -i ${a.path} -vf \"${bgFilter(r)}\" " +
            "-map 0:v:0 -map 1:a:0 -c:v h264_mediacodec -b:v 1M -g 20 -r 10 " +
            "${audioArgs(a)} -shortest -movflags +faststart ${out.path}"
    } else {
        "-y -loop 1 -framerate 25 -i ${c.path} -i ${a.path} -loop 1 -framerate 25 -i ${grad.path} " +
            "-filter_complex \"${graph(vis, r)}\" -map \"[v]\" -map 1:a:0 " +
            "-c:v h264_mediacodec -b:v 4M -g 50 -r 25 " +
            "${audioArgs(a)} -shortest -movflags +faststart -f mp4 ${out.path}"
    }
