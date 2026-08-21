package org.danielmarques.pardal

import android.os.Handler
import android.os.SystemClock
import android.util.Log
import org.danielmarques.pardal.alert.Fixo
import java.io.File

/**
 * Reproduz um percurso gravado no lugar do GPS.
 *
 * Formato do arquivo, uma linha por posição:
 *
 *     lat,lon,rumo,velocidade_kmh
 *
 * Se o rumo vier vazio, é calculado a partir do ponto anterior — assim dá para
 * montar um trace só com pares de coordenada tiradas de um mapa.
 *
 * Existe porque testar alerta de radar de verdade exige dirigir até um radar.
 * Com isto a cadeia inteira (índice, motor, áudio, ducking) é validável com o
 * carro parado na garagem.
 */
class TraceReplay(
    private val caminho: String,
    private val manipulador: Handler,
    private val intervaloMs: Long = 1000L,
    private val aoAvancar: (Fixo) -> Unit,
) {

    private var pontos: List<Fixo> = emptyList()
    private var posicao = 0
    private var ativo = false

    fun iniciar() {
        // O replay é ferramenta de diagnóstico: um arquivo faltando ou sem
        // permissão de leitura não pode derrubar o serviço que está vigiando
        // radar. Antes derrubava — o EACCES subia até o onStartCommand.
        pontos = runCatching { carregar() }.getOrElse { erro ->
            Log.w(TAG, "não consegui ler o trace $caminho", erro)
            emptyList()
        }
        if (pontos.isEmpty()) {
            Log.w(TAG, "trace vazio ou ilegível: $caminho")
            return
        }
        Log.i(TAG, "replay de ${pontos.size} pontos")
        posicao = 0
        ativo = true
        agenda()
    }

    fun parar() {
        ativo = false
        manipulador.removeCallbacksAndMessages(null)
    }

    private fun agenda() {
        if (!ativo || posicao >= pontos.size) {
            if (posicao >= pontos.size) Log.i(TAG, "replay terminou")
            ativo = false
            return
        }
        val ponto = pontos[posicao++]
        manipulador.postDelayed({
            aoAvancar(ponto.copy(instanteMs = SystemClock.elapsedRealtime()))
            agenda()
        }, intervaloMs)
    }

    private fun carregar(): List<Fixo> {
        val arquivo = File(caminho)
        if (!arquivo.exists()) return emptyList()

        val brutos = mutableListOf<Triple<Double, Double, Pair<Double?, Double>>>()
        arquivo.forEachLine { linha ->
            val texto = linha.trim()
            if (texto.isEmpty() || texto.startsWith("#") || texto.startsWith("lat")) return@forEachLine
            val c = texto.split(',')
            if (c.size < 2) return@forEachLine
            val lat = c[0].trim().toDoubleOrNull() ?: return@forEachLine
            val lon = c[1].trim().toDoubleOrNull() ?: return@forEachLine
            val rumo = c.getOrNull(2)?.trim()?.toDoubleOrNull()
            val vel = c.getOrNull(3)?.trim()?.toDoubleOrNull() ?: 60.0
            brutos += Triple(lat, lon, rumo to vel)
        }

        return brutos.mapIndexed { i, (lat, lon, resto) ->
            val (rumoInformado, velKmh) = resto
            val rumo = rumoInformado ?: when {
                i + 1 < brutos.size ->
                    org.danielmarques.pardal.alert.Geo.rumo(
                        lat, lon, brutos[i + 1].first, brutos[i + 1].second,
                    )
                i > 0 ->
                    org.danielmarques.pardal.alert.Geo.rumo(
                        brutos[i - 1].first, brutos[i - 1].second, lat, lon,
                    )
                else -> 0.0
            }
            Fixo(lat, lon, rumo, velKmh / 3.6, 0L)
        }
    }

    private companion object {
        const val TAG = "PardalReplay"
    }
}
