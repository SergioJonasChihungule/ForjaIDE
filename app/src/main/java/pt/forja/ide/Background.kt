package pt.forja.ide

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.PowerManager
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import pt.forja.core.BuildNotice

/**
 * Guarda o estado do IDE para lá do ecrã. Enquanto há trabalho em curso, ou um resultado por ver, fechar a Forja
 * não o apaga: a compilação continua e, ao voltar, está tudo como ficou. Só se usa no fio principal.
 */
class Keep private constructor() {
    private val store = ViewModelStore()
    private var users = 0
    private var started = 0
    private var vm: IdeViewModel? = null

    fun enter(app: Application): IdeViewModel { users++; return ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[IdeViewModel::class.java].also { vm = it } }
    fun leave(again: Boolean) { users--; if (!again) free() }
    /** Dois ecrãs cruzam-se por momentos quando um substitui o outro: só se saiu quando não resta nenhum. */
    fun start() { started++; vm?.resume() }
    fun stop() { if (--started == 0) vm?.pause() }
    private fun free() { if (users == 0 && vm?.working != true) { if (now === this) now = null; vm = null; store.clear() } }

    companion object {
        private var now: Keep? = null
        /** Numa abertura de novo começa-se com um estado novo, que volta a abrir o último projeto, a não ser que haja trabalho para mostrar. */
        fun of(again: Boolean): Keep = now?.takeIf { again || it.vm?.working == true } ?: Keep().also { now = it }
        fun release() { now?.free() }
        fun stopBuild() { now?.vm?.let { if (it.phase == BuildPhase.RUNNING) it.cancelBuild() } }
    }
}

/**
 * Mantém a Forja viva enquanto compila. Sem um serviço em primeiro plano, o Android congela a app fora do ecrã
 * e, a partir do 12, mata o processo do compilador por gastar processador.
 */
class BuildService : Service() {
    private var lock: PowerManager.WakeLock? = null
    private val since = System.currentTimeMillis()

    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        // primeiro que tudo: o Android fecha a app se um serviço destes não mostrar logo a notificação
        startForeground(RUNNING, ongoing(this, wanted ?: BuildNotice.building("", tr(R.string.finishing), 1f), since))
        live = this
        if (i?.action == STOP) Keep.stopBuild()
        if (wanted == null) { end(); return START_NOT_STICKY }
        // com o ecrã apagado o processador adormecia a meio
        if (lock == null) lock = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "forja:compilar").apply { setReferenceCounted(false); acquire(60 * 60_000L) }
        return START_NOT_STICKY
    }
    private fun end() { if (live === this) live = null; free(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    private fun free() { lock?.let { if (it.isHeld) it.release() }; lock = null }
    override fun onDestroy() { if (live === this) live = null; free(); super.onDestroy() }

    companion object {
        const val RUNNING = 1
        const val RESULT = 2
        /** O ecrã foi aberto por um toque na notificação. */
        const val FOLLOW = "pt.forja.ide.SEGUIR"
        /** Um toque enquanto compila só abre a Forja. */
        private const val OPEN = "pt.forja.ide.ABRIR"
        private const val STOP = "pt.forja.ide.PARAR"
        private const val WORK = "compilar"
        private const val END = "resultado"
        private var live: BuildService? = null
        private var wanted: BuildNotice? = null

        private fun manager(c: Context) = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        /** O que está a acontecer, ou nulo quando já não há nada em curso. [visible]: a Forja está no ecrã. */
        fun show(c: Context, n: BuildNotice?, visible: Boolean) {
            val before = wanted; wanted = n
            if (n == null) { live?.end(); return }
            live?.let { manager(c).notify(RUNNING, ongoing(c, n, it.since)); return }
            if (before != null) return
            clear(c)
            // no Android 13 ou superior é aqui que o sistema pergunta se a Forja pode enviar notificações
            manager(c).createNotificationChannels(listOf(
                NotificationChannel(WORK, tr(R.string.build_in_progress), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
                NotificationChannel(END, tr(R.string.build_result), NotificationManager.IMPORTANCE_HIGH)
            ))
            val i = Intent(c, BuildService::class.java)
            // recusado, a compilação segue na mesma enquanto o Android a deixar
            try { if (visible) c.startService(i) else c.startForegroundService(i) } catch (_: IllegalStateException) { } catch (_: SecurityException) { }
        }

        /** O fim, que fica na gaveta até a pessoa voltar. */
        fun result(c: Context, n: BuildNotice) {
            val b = base(c, END, n, FOLLOW).setAutoCancel(true).setShowWhen(true)
            if (n.lines.size > 1) b.setStyle(Notification.InboxStyle().also { s -> n.lines.forEach { s.addLine(it) } }) else b.setStyle(Notification.BigTextStyle().bigText(n.text))
            manager(c).notify(RESULT, b.build())
        }
        fun clear(c: Context) = manager(c).cancel(RESULT)

        private fun base(c: Context, channel: String, n: BuildNotice, action: String) = Notification.Builder(c, channel)
            .setSmallIcon(R.drawable.ic_notificacao).setColor(0xFF5B63D3.toInt()).setContentTitle(n.title).setContentText(n.text)
            .setContentIntent(PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))

        private fun ongoing(c: Context, n: BuildNotice, since: Long): Notification {
            val b = base(c, WORK, n, OPEN).setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_PROGRESS).setShowWhen(true).setWhen(since).setUsesChronometer(true)
            if (n.progress >= 0) b.setProgress(100, n.progress, false)
            if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            // a instalação é do sistema: já não se pode parar
            if (n.stage == BuildNotice.Stage.BUILDING) b.addAction(Notification.Action.Builder(null as Icon?, tr(R.string.stop), PendingIntent.getForegroundService(c, 1, Intent(c, BuildService::class.java).setAction(STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build())
            return b.build()
        }
    }
}
