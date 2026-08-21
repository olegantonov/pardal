package org.danielmarques.pardal.alert

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.danielmarques.pardal.R

/**
 * Toca os bipes.
 *
 * A central não tem nenhum motor de TTS instalado (`tts_default_synth` é nulo),
 * então voz sintetizada está fora — o vocabulário é só ritmo e altura:
 *
 *   AVISO    1 bipe
 *   ATENÇÃO  2 bipes
 *   IMINENTE 3 bipes rápidos
 *
 * e a versão grave de qualquer um deles significa "você está acima do limite".
 *
 * Pede foco transitório com ducking para o Waze e a música abaixarem em vez de
 * cortar. Se a central negar o foco, toca assim mesmo: perder o aviso é pior
 * que sobrepor.
 */
class AlertPlayer(contexto: Context) {

    private val gerenciador =
        contexto.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val atributos = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val pool = SoundPool.Builder()
        .setMaxStreams(2)
        .setAudioAttributes(atributos)
        .build()

    private val pedidoFoco = AudioFocusRequest
        .Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(atributos)
        .setWillPauseWhenDucked(false)
        .build()

    private val agudo = pool.load(contexto, R.raw.bip, 1)
    private val grave = pool.load(contexto, R.raw.bip_grave, 1)

    private val prontos = HashSet<Int>()
    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    var volume: Float = 1.0f

    init {
        pool.setOnLoadCompleteListener { _, id, status ->
            if (status == 0) synchronized(prontos) { prontos.add(id) }
        }
    }

    fun tocar(nivel: Nivel, acimaDoLimite: Boolean) {
        val som = if (acimaDoLimite) grave else agudo
        synchronized(prontos) {
            if (som !in prontos) {
                Log.w(TAG, "som $som ainda não carregou; alerta perdido")
                return
            }
        }

        val (repeticoes, intervalo) = when (nivel) {
            Nivel.AVISO -> 1 to 0L
            Nivel.ATENCAO -> 2 to 220L
            Nivel.IMINENTE -> 3 to 130L
        }

        val foco = gerenciador.requestAudioFocus(pedidoFoco)
        if (foco != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            // Não é motivo para desistir: perder o aviso é pior que sobrepor.
            Log.w(TAG, "foco de áudio negado (código $foco), tocando assim mesmo")
        }
        repeat(repeticoes) { i ->
            handler.postDelayed({
                val stream = pool.play(som, volume, volume, 1, 0, 1.0f)
                // streamId 0 significa que o SoundPool recusou a reprodução.
                if (stream == 0) Log.w(TAG, "SoundPool recusou tocar o som $som")
                else Log.i(TAG, "tocando $nivel (stream $stream, grave=$acimaDoLimite)")
            }, i * intervalo)
        }
        // Devolve o foco depois do último bipe, senão o Waze fica abafado.
        handler.postDelayed(
            { gerenciador.abandonAudioFocusRequest(pedidoFoco) },
            repeticoes * intervalo + 600L,
        )
    }

    private companion object {
        const val TAG = "PardalAudio"
    }

    fun liberar() {
        handler.removeCallbacksAndMessages(null)
        gerenciador.abandonAudioFocusRequest(pedidoFoco)
        pool.release()
    }
}
