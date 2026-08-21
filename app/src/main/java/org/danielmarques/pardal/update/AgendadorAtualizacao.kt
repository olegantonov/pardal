package org.danielmarques.pardal.update

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import org.danielmarques.pardal.Preferencias

/**
 * Verifica atualizações uma vez por dia.
 *
 * Usa `setInexactRepeating`: não há nenhuma urgência em checar no minuto certo,
 * e o alarme inexato deixa o sistema agrupar com outros despertares. A checagem
 * é barata — um `manifest.json` de poucas centenas de bytes — e o 4G da central
 * dá conta sem Wi-Fi.
 */
object AgendadorAtualizacao {

    private const val TAG = "PardalAgenda"
    private const val INTERVALO_MS = AlarmManager.INTERVAL_DAY

    fun agendar(contexto: Context) {
        if (!Preferencias(contexto).atualizarAutomaticamente) {
            cancelar(contexto)
            return
        }
        val gerenciador = contexto.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        gerenciador.setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME,
            SystemClock.elapsedRealtime() + 60_000L,
            INTERVALO_MS,
            pendente(contexto),
        )
        Log.i(TAG, "checagem diária agendada")
    }

    fun cancelar(contexto: Context) {
        val gerenciador = contexto.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        gerenciador.cancel(pendente(contexto))
    }

    private fun pendente(contexto: Context): PendingIntent = PendingIntent.getBroadcast(
        contexto,
        0,
        Intent(contexto, ReceptorAtualizacao::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Dispara a verificação quando o alarme toca. */
    class ReceptorAtualizacao : BroadcastReceiver() {
        override fun onReceive(contexto: Context, intent: Intent) {
            Log.i(TAG, "verificando atualizações")
            Atualizador(contexto).verificarEmSegundoPlano { resumo ->
                Log.i(TAG, resumo.replace('\n', ' '))
            }
        }
    }
}
