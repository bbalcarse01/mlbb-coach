package com.dean.mlbbcoach.output

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import com.dean.mlbbcoach.MainActivity
import com.dean.mlbbcoach.data.Lane
import com.dean.mlbbcoach.recommend.LaneAdvice
import com.dean.mlbbcoach.recommend.DraftInsights
import java.util.Locale

/**
 * How advice reaches you while MLBB is on screen: a normal Android notification (heads-up when it's
 * your turn) and an optional voice line. No overlay windows - notifications are system UI.
 */
class AdviceOutput(private val context: Context, private val voiceOn: Boolean) {
    private val nm = context.getSystemService(NotificationManager::class.java)
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    init {
        nm.createNotificationChannel(NotificationChannel(CH_STATUS, "Live coach running", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_ADVICE, "Pick advice", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Best pick for your lane during the draft"
        })
        if (voiceOn) tts = TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) tts?.language = Locale.US
        }
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The always-on "coach is watching" notification required for screen capture, with a Stop button. */
    fun statusNotification(text: String, stopIntent: PendingIntent): Notification =
        Notification.Builder(context, CH_STATUS)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("MLBB Coach is watching the draft")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openApp())
            .addAction(Notification.Action.Builder(null, "Stop", stopIntent).build())
            .build()

    fun updateStatus(text: String, stopIntent: PendingIntent) = nm.notify(ID_STATUS, statusNotification(text, stopIntent))

    /**
     * Shows the top picks for your lane plus the best pick for every other lane. [alert] = pop up +
     * sound (when it becomes your turn); otherwise it updates quietly so it doesn't nag on every ban.
     */
    fun showAdvice(advice: List<LaneAdvice>, footer: String, alert: Boolean, ins: DraftInsights? = null, banPhase: Boolean = false) {
        val mine = advice.firstOrNull() ?: return
        val recs = mine.picks
        val top = recs.firstOrNull() ?: return
        val bans = ins?.bans.orEmpty()
        val body = buildString {
            if (banPhase && bans.isNotEmpty()) append("BAN: ${bans.joinToString(", ") { it.hero.name }}\n")
            append("${short(mine.lane)}: ${recs.joinToString(", ") { "${it.hero.name} ${it.score.display}" }}\n")
            append("${top.hero.name}: ${top.reasonLine}\n")
            if (top.vsEnemies != 0.0 || top.withTeam != 0.0)
                append("${pct(top.vsEnemies)} vs their draft · ${pct(top.withTeam)} with your team\n")
            top.build?.let { append("${it.spell} · ${it.emblem.name}\n") }
            ins?.enemy?.lines?.drop(1)?.takeIf { it.isNotEmpty() }?.let { append("Enemy: ${it.joinToString(" · ")}\n") }
            advice.drop(1).forEach { a ->
                if (a.picks.isNotEmpty()) append("${if (a.open) "• " else ""}${short(a.lane)}: ${a.picks.joinToString(", ") { it.hero.name }}\n")
            }
            append(footer)
        }
        val n = Notification.Builder(context, CH_ADVICE)
            .setSmallIcon(android.R.drawable.star_on)
            .setContentTitle(if (banPhase && bans.isNotEmpty()) "Ban ${bans.first().hero.name} · then ${short(mine.lane)}: ${top.hero.name}"
                else (if (alert) "Your turn! " else "") + "${short(mine.lane)}: ${top.hero.name}")
            .setContentText(if (banPhase && bans.isNotEmpty()) "Ban: " + bans.joinToString(" · ") { it.hero.name }
                else recs.joinToString(" · ") { it.hero.name })
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setOnlyAlertOnce(!alert)
            .setCategory(Notification.CATEGORY_RECOMMENDATION)
            .setContentIntent(openApp())
            .setAutoCancel(false)
            .build()
        if (alert) nm.cancel(ID_ADVICE)   // re-post so it pops up again
        nm.notify(ID_ADVICE, n)
        if (alert) say("Your turn. Pick ${top.hero.name}." +
            recs.drop(1).takeIf { it.isNotEmpty() }?.let { o -> " Or ${o.joinToString(", or ") { it.hero.name }}." }.orEmpty())
    }

    private fun short(l: Lane) = l.label.removeSuffix(" Lane")
    private fun pct(x: Double) = String.format(Locale.US, "%+.1f%%", x * 100)

    fun say(text: String) {
        if (voiceOn && ttsReady) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "advice")
    }

    fun close() {
        tts?.stop(); tts?.shutdown(); tts = null
    }

    companion object {
        const val CH_STATUS = "live_status"
        const val CH_ADVICE = "pick_advice"
        const val ID_STATUS = 1
        const val ID_ADVICE = 2
    }
}
