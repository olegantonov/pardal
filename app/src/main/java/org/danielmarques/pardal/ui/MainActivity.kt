package org.danielmarques.pardal.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.danielmarques.pardal.IniciadorJob
import org.danielmarques.pardal.PardalService
import org.danielmarques.pardal.Preferencias
import org.danielmarques.pardal.R
import org.danielmarques.pardal.data.EdicoesUsuario
import org.danielmarques.pardal.update.Atualizador

/**
 * Tela de status e configuração.
 *
 * O app é de áudio: esta tela existe para conferir se está tudo de pé e ajustar
 * as poucas opções, não para ser olhada dirigindo. Layout deliberadamente
 * simples — a central é 1280x720 a 160 dpi, o que dá sw720dp, e é exatamente
 * nesse bucket que o Waze quebra. Nada de esconder barras de sistema aqui.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Preferencias
    private lateinit var status: TextView
    private val relogio = Handler(Looper.getMainLooper())

    /**
     * Resultado da última verificação de atualização.
     *
     * Precisa ser guardado: o status se redesenha a cada segundo, e escrever a
     * resposta direto no TextView fazia ela piscar e sumir antes de dar tempo
     * de ler.
     */
    private var resumoAtualizacao: String? = null

    /** Mantido entre toques para que o segundo instale em vez de rechecar. */
    private val atualizador by lazy { Atualizador(this) }

    private val atualizarStatus = object : Runnable {
        override fun run() {
            mostraStatus()
            relogio.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Preferencias(this)

        status = findViewById(R.id.status)

        findViewById<Button>(R.id.iniciar).setOnClickListener {
            garantePermissao()
            PardalService.iniciar(this)
        }
        findViewById<Button>(R.id.parar).setOnClickListener {
            startService(
                Intent(this, PardalService::class.java).setAction(PardalService.ACAO_PARAR)
            )
        }
        findViewById<Button>(R.id.ajustes_gps).setOnClickListener {
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
        findViewById<Button>(R.id.atualizar).setOnClickListener { verificaAtualizacoes() }
        findViewById<Button>(R.id.meus_pontos).setOnClickListener {
            startActivity(Intent(this, PontosActivity::class.java))
        }

        findViewById<Button>(R.id.marcar_radar).setOnClickListener { marcaRadarAqui() }
        findViewById<Button>(R.id.ignorar_radar).setOnClickListener { ignoraUltimoRadar() }
        ligaBotoesDeLimite()

        findViewById<CheckBox>(R.id.autostart).apply {
            isChecked = prefs.iniciarNoBoot
            setOnCheckedChangeListener { _, marcado ->
                prefs.iniciarNoBoot = marcado
                if (marcado) IniciadorJob.agendar(this@MainActivity)
                else IniciadorJob.cancelar(this@MainActivity)
            }
        }
        findViewById<CheckBox>(R.id.filtrar_vencidos).apply {
            isChecked = prefs.ignorarAfericaoVencida
            setOnCheckedChangeListener { _, marcado -> prefs.ignorarAfericaoVencida = marcado }
        }

        // Abrir o app já liga a vigilância. Num carro, exigir um toque a mais
        // só cria a chance de sair dirigindo com o serviço parado.
        if (temPermissao()) PardalService.iniciar(this) else garantePermissao()
        IniciadorJob.agendar(this)

        tratarReplay(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        tratarReplay(intent)
    }

    /**
     * Ponte para o modo replay:
     *
     *     adb shell am start -n org.danielmarques.pardal/.ui.MainActivity \
     *         --es trace /sdcard/trace.csv
     *
     * Passa pela activity porque o shell não tem permissão para iniciar um
     * serviço em primeiro plano diretamente, mas a activity em foco tem.
     */
    private fun tratarReplay(intent: Intent?) {
        val trace = intent?.getStringExtra("trace") ?: return
        startService(
            Intent(this, PardalService::class.java)
                .setAction(PardalService.ACAO_REPLAY)
                .putExtra(PardalService.EXTRA_TRACE, trace)
        )
        Log.i("PardalUI", "replay pedido: $trace")
    }

    override fun onRequestPermissionsResult(
        codigo: Int,
        permissoes: Array<out String>,
        resultados: IntArray,
    ) {
        super.onRequestPermissionsResult(codigo, permissoes, resultados)
        if (temPermissao()) PardalService.iniciar(this)
    }

    private fun temPermissao(): Boolean = ContextCompat.checkSelfPermission(
        this, Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED

    override fun onResume() {
        super.onResume()
        relogio.post(atualizarStatus)
    }

    override fun onPause() {
        relogio.removeCallbacks(atualizarStatus)
        super.onPause()
    }

    private fun garantePermissao() {
        if (!temPermissao()) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 1,
            )
        }
    }

    // ------------------------------------------------------- pontos do usuário

    /**
     * As edições são feitas aqui e o serviço só é avisado para reler.
     *
     * Mais simples que mandar cada operação por Intent: a tela não precisa de
     * canal de resposta, e o arquivo em disco continua sendo a única verdade.
     *
     * Relida a cada operação de propósito: a tela de Meus pontos edita os
     * mesmos arquivos, e guardar a lista aqui faria a volta daquela tela
     * gravar por cima do que ela acabou de mudar.
     */
    private fun edicoes() = EdicoesUsuario(getExternalFilesDir(null) ?: filesDir)

    private fun marcaRadarAqui() {
        val e = PardalService.estado
        if (!e.temFixo) {
            resumoAtualizacao = "Sem posição do GPS ainda — não dá para marcar."
            mostraStatus()
            return
        }
        edicoes().incluir(e.ultimaLat, e.ultimaLon)
        avisaServico()
        resumoAtualizacao = "Ponto marcado. Toque o limite, se souber."
        mostraStatus()
    }

    private fun ignoraUltimoRadar() {
        val radar = PardalService.estado.radarDoUltimoAlerta
        if (radar == null) {
            resumoAtualizacao = "Nenhum radar alertou ainda."
            mostraStatus()
            return
        }
        edicoes().descartar(radar)
        avisaServico()
        resumoAtualizacao = "Radar ignorado. Dá para desfazer em Meus pontos."
        mostraStatus()
    }

    private fun ligaBotoesDeLimite() {
        LIMITES.forEach { (id, kmh) ->
            findViewById<Button>(id).setOnClickListener { defineLimite(kmh) }
        }
    }

    private fun defineLimite(kmh: Int) {
        val id = PardalService.estado.pontoSemLimite?.id ?: return
        if (edicoes().definirLimite(id, kmh)) {
            avisaServico()
            resumoAtualizacao = "Limite de $kmh km/h gravado."
            mostraStatus()
        }
    }

    /**
     * Mostra a fileira enquanto o carro está perto de um ponto próprio sem
     * limite — inclusive o que acabou de ser marcado, que está a zero metro.
     * Quem decide é o serviço, então ela some sozinha quando o carro se afasta.
     */
    private fun atualizaFileiraDeLimites() {
        val visivel =
            if (PardalService.estado.pontoSemLimite != null) View.VISIBLE else View.GONE
        findViewById<View>(R.id.limites).visibility = visivel
        findViewById<View>(R.id.rotulo_limite).visibility = visivel
    }

    private fun avisaServico() {
        startService(
            Intent(this, PardalService::class.java).setAction(PardalService.ACAO_RECARREGAR)
        )
    }

    private fun verificaAtualizacoes() {
        // Se a verificação anterior já achou um APK, o segundo toque instala.
        if (atualizador.apkDisponivel != null) {
            val kmh = PardalService.estado.velocidadeKmh
            if (kmh > 3.0) {
                resumoAtualizacao = "Pare o carro para instalar (%.0f km/h agora).".format(kmh)
                mostraStatus()
                return
            }
            resumoAtualizacao = "baixando o APK…"
            mostraStatus()
            atualizador.baixarEInstalar { resumo ->
                runOnUiThread {
                    resumoAtualizacao = resumo
                    mostraStatus()
                }
            }
            return
        }

        resumoAtualizacao = "verificando…"
        mostraStatus()
        atualizador.verificarEmSegundoPlano { resumo ->
            runOnUiThread {
                resumoAtualizacao = resumo
                mostraStatus()
            }
        }
    }

    private fun mostraStatus() {
        atualizaFileiraDeLimites()
        val e = PardalService.estado
        val temPermissao = temPermissao()

        status.text = buildString {
            appendLine("Serviço: ${if (e.ouvindo) "ativo" else "parado"}")
            appendLine("Permissão de localização: ${if (temPermissao) "ok" else "FALTANDO"}")
            appendLine("Banco: ${e.radaresCarregados} radares (${e.origemBanco})")
            if (e.importados > 0) appendLine("  incluindo ${e.importados} de base importada")
            if (e.meusPontos > 0) appendLine("  incluindo ${e.meusPontos} marcados por você")
            appendLine("Versão do banco: ${prefs.versaoBanco.ifEmpty { "—" }}")
            appendLine()
            if (e.erro != null) {
                appendLine("ERRO: ${e.erro}")
            } else if (e.temFixo) {
                appendLine("Posição: %.5f, %.5f".format(e.ultimaLat, e.ultimaLon))
                appendLine("Rumo: %.0f°".format(e.ultimoRumo))
                appendLine("Velocidade: %.0f km/h".format(e.velocidadeKmh))
                appendLine("Radares no raio: ${e.candidatosNoRaio}")
                if (e.simulado) appendLine("(replay de trace, não é GPS real)")
            } else {
                appendLine("Aguardando o primeiro fix do GPS…")
            }
            e.ultimoAlerta?.let {
                appendLine()
                appendLine("Último alerta: $it")
            }
            resumoAtualizacao?.let {
                appendLine()
                appendLine("Atualização: $it")
            }
        }
    }

    private companion object {
        /** Velocidades oferecidas na fileira, cobrindo via urbana e rodovia. */
        val LIMITES = listOf(
            R.id.limite_40 to 40,
            R.id.limite_50 to 50,
            R.id.limite_60 to 60,
            R.id.limite_70 to 70,
            R.id.limite_80 to 80,
            R.id.limite_100 to 100,
            R.id.limite_120 to 120,
        )
    }
}
