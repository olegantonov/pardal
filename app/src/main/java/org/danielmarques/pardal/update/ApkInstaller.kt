package org.danielmarques.pardal.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import java.io.File

/**
 * Instala um APK baixado usando a `PackageInstaller` da própria plataforma.
 *
 * Funciona nesta central porque o instalador de fábrica foi substituído pelo
 * `Unlock_Alx.apk`; no aparelho original o diálogo de confirmação abortava
 * sozinho e nenhum APK entrava pela interface.
 *
 * O usuário ainda precisa confirmar na tela — é o Android que exige, e é
 * desejável: instalar app sozinho com o carro andando seria péssima ideia.
 */
object ApkInstaller {

    private const val TAG = "PardalInstall"
    const val ACAO_RESULTADO = "org.danielmarques.pardal.INSTALL_RESULT"

    /**
     * Recebe o desfecho da sessão de instalação.
     *
     * Sem a permissão privilegiada `INSTALL_PACKAGES`, o `commit()` não abre
     * nada sozinho: ele responde `STATUS_PENDING_USER_ACTION` com um Intent
     * dentro, e cabe ao app disparar esse Intent para a tela de confirmação
     * aparecer. Sem este receptor a sessão era criada e simplesmente não
     * acontecia nada na tela.
     */
    class ReceptorResultado : BroadcastReceiver() {
        override fun onReceive(contexto: Context, intent: Intent) {
            when (val estado = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    val confirmar = @Suppress("DEPRECATION")
                    intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    if (confirmar == null) {
                        Log.e(TAG, "pedido de confirmação veio sem Intent")
                        return
                    }
                    confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    contexto.startActivity(confirmar)
                    Log.i(TAG, "abrindo a confirmação de instalação")
                }
                PackageInstaller.STATUS_SUCCESS ->
                    Log.i(TAG, "instalado com sucesso")
                else -> Log.w(
                    TAG,
                    "instalação falhou (estado $estado): " +
                        intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
                )
            }
        }
    }

    /** Abre o instalador do sistema para o APK em [arquivo]. */
    fun instalar(contexto: Context, arquivo: File): Boolean = runCatching {
        val instalador = contexto.packageManager.packageInstaller
        val parametros = PackageInstaller.SessionParams(
            PackageInstaller.SessionParams.MODE_FULL_INSTALL
        ).apply {
            setAppPackageName(contexto.packageName)
        }

        val idSessao = instalador.createSession(parametros)
        instalador.openSession(idSessao).use { sessao ->
            arquivo.inputStream().use { entrada ->
                sessao.openWrite("pardal", 0, arquivo.length()).use { saida ->
                    entrada.copyTo(saida)
                    sessao.fsync(saida)
                }
            }

            val intencao = Intent(ACAO_RESULTADO).setPackage(contexto.packageName)
            val pendente = android.app.PendingIntent.getBroadcast(
                contexto,
                idSessao,
                intencao,
                android.app.PendingIntent.FLAG_MUTABLE or
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
            sessao.commit(pendente.intentSender)
        }
        Log.i(TAG, "sessão de instalação enviada")
        true
    }.getOrElse {
        Log.e(TAG, "falha ao instalar o APK", it)
        false
    }
}
