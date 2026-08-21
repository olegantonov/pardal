package org.danielmarques.pardal

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import org.danielmarques.pardal.update.AgendadorAtualizacao

/**
 * Sobe o serviço quando o carro liga.
 *
 * A central reinicia junto com o veículo, então BOOT_COMPLETED é o gancho certo.
 * MY_PACKAGE_REPLACED cobre o outro caso que morde: depois de uma atualização o
 * Android para o serviço e ele só voltaria no próximo boot.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(contexto: Context, intent: Intent) {
        val acao = intent.action ?: return
        if (acao !in ACOES) return

        if (!Preferencias(contexto).iniciarNoBoot) {
            Log.i(TAG, "autostart desligado nas preferências")
            return
        }

        Log.i(TAG, "recebido $acao, subindo o serviço")
        runCatching { PardalService.iniciar(contexto) }
            .onFailure { Log.e(TAG, "falhou ao subir o serviço", it) }

        // O alarme repetido não sobrevive ao reboot; reagendar aqui.
        runCatching { IniciadorJob.agendar(contexto) }
            .onFailure { Log.e(TAG, "falhou ao reagendar o job", it) }

        runCatching { AgendadorAtualizacao.agendar(contexto) }
            .onFailure { Log.e(TAG, "falhou ao agendar a checagem", it) }
    }

    private companion object {
        const val TAG = "PardalBoot"
        val ACOES = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.LOCKED_BOOT_COMPLETED",
        )
    }
}
