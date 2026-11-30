package app.mp3video

import android.app.Activity
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan

// Okno „O aplikaci“ s popisem a licencemi použitých součástí
fun showAbout(activity: Activity) {
    val version = try {
        activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: ""
    } catch (t: Throwable) {
        ""
    }

    val text = SpannableStringBuilder()
    fun bold(s: String) {
        val start = text.length
        text.append(s)
        text.setSpan(StyleSpan(Typeface.BOLD), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    bold("MP3Video $version")
    text.append("\n")
    text.append(activity.getString(R.string.about_author)).append("\n\n")
    text.append(activity.getString(R.string.about_description)).append("\n\n")
    bold(activity.getString(R.string.about_licenses_title))
    text.append("\n")
    text.append(activity.getString(R.string.about_ffmpeg)).append("\n")
    text.append(activity.getString(R.string.about_ffmpegkit)).append("\n")
    text.append(activity.getString(R.string.about_other)).append("\n\n")
    text.append(activity.getString(R.string.about_legal))

    AppDialog(activity)
        .title(activity.getString(R.string.about_title))
        .message(text)
        .positive(activity.getString(R.string.close))
        .show()
}
