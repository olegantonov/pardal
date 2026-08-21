package org.danielmarques.pardal

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log

/**
 * Sobe o serviço no boot por um caminho que o ROM da BYD não bloqueia.
 *
 * A central descarta `BOOT_COMPLETED` para app de terceiro — o log do sistema
 * mostra `ssc_skip ... ignored !!!` para todos eles (Google, Aurora, ABRP e
 * este app). O `ssc_whitelist` de `settings global` não muda isso; é
 * configuração do OverDrive, não do ROM. O OverDrive contorna com um serviço
 * de acessibilidade, que exige o usuário habilitar à mão.
 *
 * Um job persistido é restaurado pelo próprio JobSchedulerService na
 * inicialização, sem passar pela fila de broadcast — e, enquanto executa, o app
 * fica isento da restrição de start em segundo plano, então pode subir o
 * serviço em primeiro plano.
 *
 * É de disparo único e se reagenda: periódico na API 29 tem piso de 15 minutos,
 * o que poderia deixar o carro sem alerta a viagem inteira.
 */
class IniciadorJob : JobService() {

    override fun onStartJob(parametros: JobParameters?): Boolean {
        Log.i(TAG, "job disparou; subindo o serviço")
        runCatching { PardalService.iniciar(this) }
            .onFailure { Log.e(TAG, "falhou ao subir o serviço pelo job", it) }
        agendar(this)
        return false // trabalho concluído de forma síncrona
    }

    override fun onStopJob(parametros: JobParameters?): Boolean = false

    companion object {
        private const val TAG = "PardalJob"
        private const val ID = 4711

        /** (Re)agenda o disparo. Idempotente. */
        fun agendar(contexto: Context) {
            if (!Preferencias(contexto).iniciarNoBoot) {
                cancelar(contexto)
                return
            }
            val agendador =
                contexto.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val info = JobInfo.Builder(ID, ComponentName(contexto, IniciadorJob::class.java))
                .setPersisted(true)
                .setMinimumLatency(10_000L)
                .setOverrideDeadline(60_000L)
                .build()
            val resultado = agendador.schedule(info)
            Log.i(
                TAG,
                if (resultado == JobScheduler.RESULT_SUCCESS) "job agendado"
                else "JobScheduler recusou o agendamento ($resultado)",
            )
        }

        fun cancelar(contexto: Context) {
            (contexto.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).cancel(ID)
        }
    }
}
