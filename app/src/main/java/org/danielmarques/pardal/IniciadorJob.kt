package org.danielmarques.pardal

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log

/**
 * Caminho redundante para subir o serviço no boot.
 *
 * A central pode descartar `BOOT_COMPLETED` para app de terceiro — o log mostra
 * `ssc_skip ... ignored !!!`. Isso é a preferência "Desativar Inicialização
 * Automática" (`com.byd.appstartmanagement`), que vem ligada de fábrica; com
 * ela desligada para este app o `BootReceiver` já basta. Este job é o cinto de
 * segurança para quando ela estiver ligada de novo.
 *
 * Um job persistido é restaurado pelo próprio JobSchedulerService na
 * inicialização, sem passar pela fila de broadcast — e, enquanto executa, o app
 * fica isento da restrição de start em segundo plano, então pode subir o
 * serviço em primeiro plano.
 *
 * É de disparo único e só se reagenda enquanto o serviço não subiu: periódico
 * na API 29 tem piso de 15 minutos, o que poderia deixar o carro sem alerta a
 * viagem inteira, e reagendar incondicionalmente o fazia disparar a cada 10 s
 * para sempre.
 */
class IniciadorJob : JobService() {

    override fun onStartJob(parametros: JobParameters?): Boolean {
        val jaAtivo = PardalService.estado.ouvindo
        if (!jaAtivo) {
            Log.i(TAG, "job disparou; subindo o serviço")
            runCatching { PardalService.iniciar(this) }
                .onFailure { Log.e(TAG, "falhou ao subir o serviço pelo job", it) }
        }

        val atraso = proximoAtrasoMs(jaAtivo)
        if (atraso == null) Log.i(TAG, "serviço de pé; job não se reagenda")
        else agendar(this, atraso)

        return false // trabalho concluído de forma síncrona
    }

    override fun onStopJob(parametros: JobParameters?): Boolean = false

    companion object {
        private const val TAG = "PardalJob"
        private const val ID = 4711

        /** Espera do primeiro disparo depois do boot. */
        private const val PRIMEIRO_ATRASO_MS = 10_000L

        /**
         * Espera entre tentativas enquanto o serviço não sobe. Bem maior que a
         * primeira: se ele não subiu, insistir de dez em dez segundos só queima
         * bateria — o motivo costuma ser permissão faltando, que só o usuário
         * resolve.
         */
        const val RETENTATIVA_MS = 60_000L

        /**
         * Quando tentar de novo, ou `null` para parar.
         *
         * Com o serviço de pé o job cumpriu o que tinha para fazer. Reagendar
         * assim mesmo era o que o mantinha disparando a cada 10 s pela viagem
         * inteira, ressubindo um serviço que já estava rodando.
         */
        fun proximoAtrasoMs(servicoAtivo: Boolean): Long? =
            if (servicoAtivo) null else RETENTATIVA_MS

        /** (Re)agenda o disparo. Idempotente. */
        fun agendar(contexto: Context, atrasoMs: Long = PRIMEIRO_ATRASO_MS) {
            if (!Preferencias(contexto).iniciarNoBoot) {
                cancelar(contexto)
                return
            }
            val agendador =
                contexto.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val info = JobInfo.Builder(ID, ComponentName(contexto, IniciadorJob::class.java))
                .setPersisted(true)
                .setMinimumLatency(atrasoMs)
                .setOverrideDeadline(atrasoMs * 6)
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
