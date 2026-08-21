package org.danielmarques.pardal

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * Único caminho de autostart que funciona nesta central.
 *
 * O ROM da BYD descarta `BOOT_COMPLETED` para aplicativo de terceiro — o log do
 * sistema mostra `ssc_skip ... ignored !!!` para todos eles — e também não
 * restaura job persistido do JobScheduler. Serviço de acessibilidade, por
 * outro lado, é vinculado pelo AccessibilityManagerService na inicialização,
 * por um caminho que não passa pela fila de broadcast nem pelo JobScheduler.
 * É o mesmo truque que o OverDrive usa, com o mesmo nome de classe.
 *
 * **Este serviço não observa nada.** Não declara tipo de evento, não pede para
 * ler conteúdo de janela, e está restrito ao próprio pacote. A única coisa que
 * faz é subir o [PardalService] quando o sistema o vincula. O código está
 * inteiro à vista aqui e no XML de configuração.
 */
class KeepAliveService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "vinculado; subindo o serviço de radar")
        runCatching { PardalService.iniciar(this) }
            .onFailure { Log.e(TAG, "falhou ao subir o serviço", it) }
    }

    override fun onAccessibilityEvent(evento: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    private companion object {
        const val TAG = "PardalKeepAlive"
    }
}
