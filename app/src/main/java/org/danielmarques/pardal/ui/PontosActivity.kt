package org.danielmarques.pardal.ui

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.danielmarques.pardal.PardalService
import org.danielmarques.pardal.data.EdicoesUsuario
import org.danielmarques.pardal.data.Radar

/**
 * Revisão das edições, para usar com o carro parado.
 *
 * Existe para desfazer: sem ela, um toque errado em "IGNORAR ESTE" silenciaria
 * um radar de verdade para sempre, sem caminho de volta que não fosse editar o
 * CSV por ADB.
 *
 * Montada em código em vez de XML: são duas listas de tamanho variável, e um
 * adapter aqui só acrescentaria cerimônia.
 */
class PontosActivity : AppCompatActivity() {

    /** Relida a cada desenho, pelo mesmo motivo da tela principal. */
    private fun edicoes() = EdicoesUsuario(getExternalFilesDir(null) ?: filesDir)

    private lateinit var coluna: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Meus pontos"
        coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp, 20.dp, 20.dp, 20.dp)
        }
        setContentView(ScrollView(this).apply { addView(coluna) })
        desenha()
    }

    private fun desenha() {
        coluna.removeAllViews()
        val edicoes = edicoes()

        titulo("Pontos que você marcou")
        val meus = edicoes.meusPontos
        if (meus.isEmpty()) {
            texto("Nenhum. Use o botão RADAR AQUI na tela principal.")
        } else {
            meus.forEach { linhaDoMeuPonto(it) }
        }

        titulo("Radares que você mandou ignorar")
        val descartados = edicoes.pontosDescartados
        if (descartados.isEmpty()) {
            texto("Nenhum.")
        } else {
            descartados.forEach { linhaDoDescarte(it) }
        }
    }

    private fun linhaDoMeuPonto(radar: Radar) {
        linha(
            rotulo = "%.5f, %.5f — %s".format(
                radar.lat,
                radar.lon,
                if (radar.temLimite) "${radar.limite} km/h" else "sem limite",
            ),
            acao = "Apagar",
        ) {
            edicoes().descartar(radar)
            aplicaEredesenha()
        }
        if (!radar.temLimite) fileiraDeLimites(radar)
    }

    private fun linhaDoDescarte(ponto: EdicoesUsuario.Ponto) {
        linha(
            rotulo = "%.5f, %.5f".format(ponto.lat, ponto.lon),
            acao = "Voltar a avisar",
        ) {
            edicoes().restaurar(ponto)
            aplicaEredesenha()
        }
    }

    /** Preenche o limite parado, para quem não quis tocar dirigindo. */
    private fun fileiraDeLimites(radar: Radar) {
        val fileira = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(40, 50, 60, 70, 80, 100, 120).forEach { kmh ->
            fileira.addView(
                Button(this).apply {
                    text = kmh.toString()
                    layoutParams = LinearLayout.LayoutParams(0, 52.dp, 1f)
                    setOnClickListener {
                        edicoes().definirLimite(radar.id, kmh)
                        aplicaEredesenha()
                    }
                }
            )
        }
        coluna.addView(fileira)
    }

    private fun linha(rotulo: String, acao: String, aoTocar: () -> Unit) {
        val fileira = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fileira.addView(
            TextView(this).apply {
                text = rotulo
                textSize = 16f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        fileira.addView(
            Button(this).apply {
                text = acao
                minHeight = 52.dp
                setOnClickListener { aoTocar() }
            }
        )
        coluna.addView(fileira)
    }

    private fun titulo(texto: String) {
        coluna.addView(
            TextView(this).apply {
                text = texto
                textSize = 18f
                setPadding(0, 24.dp, 0, 8.dp)
            }
        )
    }

    private fun texto(conteudo: String) {
        coluna.addView(TextView(this).apply { text = conteudo; textSize = 16f })
    }

    /** Toda edição precisa chegar ao serviço, que é quem tem o índice em memória. */
    private fun aplicaEredesenha() {
        startService(
            Intent(this, PardalService::class.java).setAction(PardalService.ACAO_RECARREGAR)
        )
        desenha()
    }

    private val Int.dp: Int get() = (this * resources.displayMetrics.density).toInt()
}
