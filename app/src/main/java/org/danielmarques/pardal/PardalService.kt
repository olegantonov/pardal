package org.danielmarques.pardal

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import java.io.File
import androidx.core.app.NotificationCompat
import org.danielmarques.pardal.alert.AlertPlayer
import org.danielmarques.pardal.alert.Config
import org.danielmarques.pardal.alert.Fixo
import org.danielmarques.pardal.alert.ProximityEngine
import org.danielmarques.pardal.alert.Geo
import org.danielmarques.pardal.data.EdicoesUsuario
import org.danielmarques.pardal.data.Radar
import org.danielmarques.pardal.data.RadarRepository
import org.danielmarques.pardal.ui.MainActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Serviço em primeiro plano que escuta o GPS e dispara os bipes.
 *
 * Roda sem interface: a ideia é ficar por baixo do Waze ou do Organic Maps.
 * Usa `LocationManager` diretamente porque a central não tem Google Play
 * Services — `FusedLocationProviderClient` não existe neste aparelho.
 */
class PardalService : Service(), LocationListener {

    private lateinit var repositorio: RadarRepository
    private lateinit var tocador: AlertPlayer
    private lateinit var gerenciadorLocal: LocationManager
    private lateinit var motor: ProximityEngine

    private var thread: HandlerThread? = null
    private var manipulador: Handler? = null
    private var replay: TraceReplay? = null

    override fun onCreate() {
        super.onCreate()
        repositorio = RadarRepository(this)
        tocador = AlertPlayer(this)
        gerenciadorLocal = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        motor = ProximityEngine(Config(), hojeIso = { hojeIso() })

        criaCanal()
        startForeground(ID_NOTIFICACAO, notificacao(getString(R.string.servico_sem_gps)))

        thread = HandlerThread("pardal-gps").also { it.start() }
        manipulador = Handler(thread!!.looper)

        manipulador?.post { recarregaBanco() }
    }

    private fun recarregaBanco() {
        val total = repositorio.carregar()
        estado = estado.copy(
            radaresCarregados = total,
            origemBanco = repositorio.origem,
            importados = repositorio.importados,
            meusPontos = repositorio.meusPontos,
        )
        atualizaNotificacao()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACAO_PARAR -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACAO_REPLAY -> {
                val caminho = intent.getStringExtra(EXTRA_TRACE)
                if (caminho != null) iniciaReplay(caminho)
                return START_STICKY
            }
            ACAO_RECARREGAR -> {
                // A tela editou os arquivos de pontos; reler para o índice
                // espacial refletir a mudança sem precisar reiniciar o serviço.
                manipulador?.post { recarregaBanco() } ?: recarregaBanco()
                return START_STICKY
            }
        }
        iniciaGps()
        return START_STICKY
    }

    // ------------------------------------------------------------------ GPS

    /**
     * Religa a localização se a central a desligou.
     *
     * O ROM da BYD zera `location_mode` a cada boot — verificado num reboot
     * limpo. Como o carro reinicia a cada viagem, sem isto o app subiria mudo
     * toda vez. Só funciona com WRITE_SECURE_SETTINGS concedida por ADB; sem
     * ela, avisa e segue.
     */
    private fun garanteLocalizacaoLigada() {
        val modo = Settings.Secure.getInt(contentResolver, Settings.Secure.LOCATION_MODE, 0)
        if (modo != Settings.Secure.LOCATION_MODE_OFF) return

        val concedida = checkSelfPermission(
            android.Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED

        if (!concedida) {
            Log.w(TAG, "localização desligada e sem WRITE_SECURE_SETTINGS para religar")
            estado = estado.copy(erro = "Localização desligada — ligue nos Ajustes de GPS")
            return
        }

        val ok = runCatching {
            Settings.Secure.putInt(
                contentResolver,
                Settings.Secure.LOCATION_MODE,
                Settings.Secure.LOCATION_MODE_HIGH_ACCURACY,
            )
        }.isSuccess
        Log.i(TAG, if (ok) "localização religada pelo app" else "falhou ao religar a localização")
    }

    private fun iniciaGps() {
        garanteLocalizacaoLigada()
        if (estado.ouvindo) return
        try {
            gerenciadorLocal.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                INTERVALO_MS,
                0f,
                this,
                thread?.looper ?: return,
            )
            estado = estado.copy(ouvindo = true)
            Log.i(TAG, "escutando o GPS a cada ${INTERVALO_MS}ms")
        } catch (erro: SecurityException) {
            Log.e(TAG, "sem permissão de localização", erro)
            estado = estado.copy(erro = "sem permissão de localização")
            atualizaNotificacao()
        }
    }

    /**
     * Substitui o GPS por um trace gravado. Existe para testar a cadeia inteira
     * com o carro parado na garagem — sem isso, cada ajuste de limiar viraria
     * um passeio de carro.
     */
    private fun iniciaReplay(caminho: String) {
        replay?.parar()
        motor.reiniciar()
        val resolvido = resolveTrace(caminho)
        replay = TraceReplay(resolvido, manipulador ?: return) { fixo ->
            processa(fixo, simulado = true)
        }.also { it.iniciar() }
        Log.i(TAG, "replay iniciado: $resolvido")
    }

    /**
     * Um nome simples ("df.csv") é procurado no diretório externo privado do
     * app, que dispensa READ_EXTERNAL_STORAGE:
     *
     *     adb push df.csv /sdcard/Android/data/org.danielmarques.pardal/files/
     *
     * Caminho absoluto é usado como veio, para quem tiver concedido a permissão.
     */
    private fun resolveTrace(caminho: String): String {
        if (caminho.startsWith("/")) return caminho
        val diretorio = getExternalFilesDir(null) ?: filesDir
        return File(diretorio, caminho).absolutePath
    }

    override fun onLocationChanged(local: Location) {
        if (replay != null) return // durante o replay o GPS real é ignorado
        val velocidade = if (local.hasSpeed()) local.speed.toDouble() else 0.0
        val rumoConfiavel = local.hasBearing() && local.hasSpeed() &&
            velocidade >= VELOCIDADE_MINIMA_RUMO_MS &&
            local.hasBearingAccuracy() &&
            local.bearingAccuracyDegrees <= PRECISAO_MAXIMA_RUMO_GRAUS
        processa(
            Fixo(
                lat = local.latitude,
                lon = local.longitude,
                rumo = if (local.hasBearing()) local.bearing.toDouble() else estado.ultimoRumo,
                velocidade = velocidade,
                instanteMs = SystemClock.elapsedRealtime(),
                rumoConfiavel = rumoConfiavel,
            ),
            simulado = false,
        )
    }

    private fun processa(fixo: Fixo, simulado: Boolean) {
        val indice = repositorio.indice
        val alcance = maxOf(400.0, fixo.velocidade * 25.0)
        val candidatos = indice.proximos(fixo.lat, fixo.lon, alcance)

        val alertas = motor.avaliar(fixo, candidatos)
        for (alerta in alertas) {
            tocador.tocar(alerta.nivel, alerta.acimaDoLimite)
            Log.i(
                TAG,
                "alerta ${alerta.nivel} a ${alerta.distanciaM.toInt()}m " +
                    "limite=${alerta.radar.limite} excesso=${alerta.acimaDoLimite} " +
                    "id=${alerta.radar.id}",
            )
        }

        estado = estado.copy(
            temFixo = true,
            simulado = simulado,
            ultimaLat = fixo.lat,
            ultimaLon = fixo.lon,
            ultimoRumo = fixo.rumo,
            velocidadeKmh = fixo.velocidade * 3.6,
            candidatosNoRaio = candidatos.size,
            ultimoAlerta = alertas.firstOrNull()?.let {
                "${it.radar.limite} km/h a ${it.distanciaM.toInt()} m"
            } ?: estado.ultimoAlerta,
            radarDoUltimoAlerta = alertas.firstOrNull()?.radar ?: estado.radarDoUltimoAlerta,
            pontoSemLimite = pontoPedindoLimite(fixo, candidatos),
        )
        atualizaNotificacao()
    }

    /**
     * O ponto próprio sem limite que o carro está passando agora, se houver.
     *
     * É recalculado a cada fixo em vez de ficar preso no estado: assim a
     * fileira de velocidades some sozinha quando o carro se afasta, e volta a
     * aparecer da próxima vez que ele passar ali — que é o momento em que o
     * motorista sabe qual é o limite da via.
     */
    private fun pontoPedindoLimite(fixo: Fixo, candidatos: List<Radar>): Radar? =
        candidatos
            .filter { it.fonte == EdicoesUsuario.FONTE && !it.temLimite }
            .minByOrNull { Geo.distancia(fixo.lat, fixo.lon, it.lat, it.lon) }
            ?.takeIf { Geo.distancia(fixo.lat, fixo.lon, it.lat, it.lon) <= RAIO_PEDE_LIMITE_M }

    override fun onProviderDisabled(provider: String) {
        estado = estado.copy(temFixo = false, erro = "GPS desligado nos ajustes")
        atualizaNotificacao()
    }

    override fun onProviderEnabled(provider: String) {
        estado = estado.copy(erro = null)
        atualizaNotificacao()
    }

    @Deprecated("obrigatório na API 29")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    // --------------------------------------------------------- notificação

    private fun criaCanal() {
        val canal = NotificationChannel(
            CANAL,
            getString(R.string.canal_servico),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
            enableVibration(false)
        }
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(canal)
    }

    private fun notificacao(texto: String): Notification {
        val abrir = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val parar = PendingIntent.getService(
            this, 1, Intent(this, PardalService::class.java).setAction(ACAO_PARAR),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CANAL)
            .setContentTitle(getString(R.string.app_nome))
            .setContentText(texto)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setContentIntent(abrir)
            .addAction(0, getString(R.string.acao_parar), parar)
            .build()
    }

    private fun atualizaNotificacao() {
        val texto = when {
            estado.erro != null -> estado.erro!!
            !estado.temFixo -> getString(R.string.servico_sem_gps)
            else -> "%.0f km/h · %d radares por perto".format(
                estado.velocidadeKmh, estado.candidatosNoRaio,
            )
        }
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .notify(ID_NOTIFICACAO, notificacao(texto))
    }

    private fun hojeIso(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    // ---------------------------------------------------------------- ciclo

    override fun onDestroy() {
        replay?.parar()
        runCatching { gerenciadorLocal.removeUpdates(this) }
        tocador.liberar()
        thread?.quitSafely()
        estado = Estado()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Instantâneo do que o serviço está fazendo, lido pela tela de status. */
    data class Estado(
        val ouvindo: Boolean = false,
        val temFixo: Boolean = false,
        val simulado: Boolean = false,
        val radaresCarregados: Int = 0,
        val importados: Int = 0,
        val origemBanco: String = "nenhuma",
        val ultimaLat: Double = 0.0,
        val ultimaLon: Double = 0.0,
        val ultimoRumo: Double = 0.0,
        val velocidadeKmh: Double = 0.0,
        val candidatosNoRaio: Int = 0,
        val ultimoAlerta: String? = null,
        /** O radar que disparou o último aviso, para o botão de ignorar. */
        val radarDoUltimoAlerta: Radar? = null,
        /** Ponto próprio sem limite que o carro está passando agora. */
        val pontoSemLimite: Radar? = null,
        val meusPontos: Int = 0,
        val erro: String? = null,
    )

    companion object {
        private const val TAG = "PardalService"
        private const val CANAL = "pardal.servico"
        private const val ID_NOTIFICACAO = 1
        private const val INTERVALO_MS = 1000L
        private const val VELOCIDADE_MINIMA_RUMO_MS = 15.0 / 3.6
        private const val PRECISAO_MAXIMA_RUMO_GRAUS = 15.0f

        /** Alcance em que o app oferece preencher o limite de um ponto próprio. */
        private const val RAIO_PEDE_LIMITE_M = 400.0

        const val ACAO_PARAR = "org.danielmarques.pardal.PARAR"
        const val ACAO_RECARREGAR = "org.danielmarques.pardal.RECARREGAR"
        const val ACAO_REPLAY = "org.danielmarques.pardal.REPLAY"
        const val EXTRA_TRACE = "trace"

        @Volatile
        var estado: Estado = Estado()
            private set

        fun iniciar(contexto: Context) {
            contexto.startForegroundService(Intent(contexto, PardalService::class.java))
        }
    }
}
