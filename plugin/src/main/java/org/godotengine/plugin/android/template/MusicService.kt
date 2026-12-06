package org.godotengine.plugin.android.template

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import java.io.File

class MusicService : Service() {

    companion object {
        var instance: MusicService? = null
        var nombreActual: String = ""
        var pausado: Boolean = false

        private const val CANAL = "musica"
        private const val NOTIF_ID = 1
    }

    private var player: MediaPlayer? = null
    private var lista: List<String> = emptyList()
    private var indice = 0
    private var sesion: MediaSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this

        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(
                NotificationChannel(CANAL, "Música", NotificationManager.IMPORTANCE_LOW)
            )

        // Sesión multimedia: botones en notificación y pantalla de bloqueo
        sesion = MediaSession(this, "GodotReproductor").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { if (pausado) alternarPausa() }
                override fun onPause() { if (!pausado) alternarPausa() }
                override fun onSkipToNext() { siguiente() }
                override fun onSkipToPrevious() { anterior() }
                override fun onSeekTo(pos: Long) {
                    try { player?.seekTo(pos.toInt()) } catch (e: Exception) {}
                    actualizarSesion()
                }
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        iniciarPrimerPlano()
        when (intent?.action) {
            "INICIAR" -> {
                lista = intent.getStringArrayListExtra("lista") ?: emptyList()
                indice = intent.getIntExtra("indice", 0)
                reproducir()
            }
            "PAUSA" -> alternarPausa()
            "SIGUIENTE" -> siguiente()
            "ANTERIOR" -> anterior()
            "SALTAR" -> saltar(intent.getIntExtra("ms", 0))
            "DETENER" -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun reproducir() {
        player?.release()
        player = null
        if (lista.isEmpty()) return

        indice = indice.coerceIn(0, lista.size - 1)
        val ruta = lista[indice]
        nombreActual = File(ruta).nameWithoutExtension
        pausado = false

        try {
            player = MediaPlayer().apply {
                setDataSource(ruta)
                setOnCompletionListener { siguiente() }
                prepare()
                start()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        actualizarNotificacion()
    }

    private fun siguiente() {
        if (lista.isEmpty()) return
        indice = (indice + 1) % lista.size
        reproducir()
    }

    private fun anterior() {
        if (lista.isEmpty()) return
        indice = if (indice > 0) indice - 1 else lista.size - 1
        reproducir()
    }

    private fun alternarPausa() {
        val p = player ?: return
        if (p.isPlaying) {
            p.pause()
            pausado = true
        } else {
            p.start()
            pausado = false
        }
        actualizarNotificacion()
    }

    private fun saltar(ms: Int) {
        val p = player ?: return
        try {
            p.seekTo((p.currentPosition + ms).coerceIn(0, p.duration))
        } catch (e: Exception) {}
        actualizarSesion()
    }

    fun posicionMs(): Int = try { player?.currentPosition ?: 0 } catch (e: Exception) { 0 }

    fun duracionMs(): Int = try { player?.duration ?: 0 } catch (e: Exception) { 0 }

    // ---- Notificación y sesión multimedia ----

    private fun accion(icono: Int, texto: String, accion: String, codigo: Int): Notification.Action {
        val i = Intent(this, MusicService::class.java).setAction(accion)
        val pi = PendingIntent.getService(
            this, codigo, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Action.Builder(Icon.createWithResource(this, icono), texto, pi).build()
    }

    private fun notificacion(): Notification {
        val abrir = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }

        val estilo = Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2)
        sesion?.let { estilo.setMediaSession(it.sessionToken) }

        return Notification.Builder(this, CANAL)
            .setContentTitle(nombreActual.ifEmpty { "Reproductor" })
            .setContentText(if (pausado) "Pausado" else "Reproduciendo")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(abrir)
            .setOngoing(true)
            .addAction(accion(android.R.drawable.ic_media_previous, "Anterior", "ANTERIOR", 1))
            .addAction(
                accion(
                    if (pausado) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
                    if (pausado) "Reproducir" else "Pausar", "PAUSA", 2
                )
            )
            .addAction(accion(android.R.drawable.ic_media_next, "Siguiente", "SIGUIENTE", 3))
            .setStyle(estilo)
            .build()
    }

    private fun iniciarPrimerPlano() {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notificacion(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notificacion())
        }
    }

    private fun actualizarNotificacion() {
        actualizarSesion()
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notificacion())
    }

    private fun actualizarSesion() {
        val s = sesion ?: return
        s.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, nombreActual)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duracionMs().toLong())
                .build()
        )
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO
                )
                .setState(
                    if (pausado) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING,
                    posicionMs().toLong(),
                    if (pausado) 0f else 1f
                )
                .build()
        )
    }

    override fun onDestroy() {
        player?.release()
        player = null
        sesion?.release()
        sesion = null
        instance = null
        nombreActual = ""
        pausado = false
        super.onDestroy()
    }
}
