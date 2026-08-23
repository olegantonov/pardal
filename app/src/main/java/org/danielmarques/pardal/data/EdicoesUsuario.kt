package org.danielmarques.pardal.data

import org.danielmarques.pardal.alert.Geo
import java.io.File

/**
 * As correções que o usuário faz na base, guardadas fora dela.
 *
 * Dois arquivos ao lado do `importar.csv`, no diretório externo do app: os
 * pontos que ele marcou e os que ele mandou ignorar. Ficam separados do
 * `radares.csv.gz` de propósito — o auto-update substitui aquele arquivo
 * inteiro, e estas edições precisam sobreviver a isso.
 *
 * O descarte casa por proximidade, não por id: uma atualização da base pode
 * renumerar tudo, e um descarte que dependesse do id voltaria a apitar.
 */
class EdicoesUsuario(private val diretorio: File) {

    private val descartados = mutableListOf<Ponto>()
    private val meus = mutableListOf<Radar>()

    data class Ponto(val lat: Double, val lon: Double)

    init {
        carregar()
    }

    /** Os pontos marcados pelo usuário, na ordem em que foram criados. */
    val meusPontos: List<Radar> get() = meus.toList()

    /** Os pontos que o usuário mandou ignorar. */
    val pontosDescartados: List<Ponto> get() = descartados.toList()

    /**
     * Manda ignorar um radar.
     *
     * Ponto próprio é apagado, não vira exceção: se ele virasse descarte
     * permanente, um radar de verdade que aparecesse ali numa atualização da
     * base nasceria mudo.
     */
    fun descartar(radar: Radar) {
        if (radar.fonte == FONTE) {
            meus.removeAll { it.id == radar.id }
            gravaMeus()
            return
        }
        if (foiDescartado(radar.lat, radar.lon)) return
        descartados += Ponto(radar.lat, radar.lon)
        gravaDescartados()
    }

    /**
     * Grava um ponto na posição informada.
     *
     * Sem sentido de propósito: o radar avisa nas duas direções. Gravar o rumo
     * do carro faria o ponto ficar mudo na volta, e marcá-lo de novo esbarraria
     * no dedupe. Avisar demais é melhor que ficar calado.
     */
    fun incluir(lat: Double, lon: Double, limite: Int = Radar.LIMITE_DESCONHECIDO): Radar {
        val radar = Radar(
            id = "meu-${System.currentTimeMillis()}",
            lat = lat,
            lon = lon,
            limite = limite,
            sentido = Radar.SENTIDO_DESCONHECIDO,
            tipo = "meu",
            fonte = FONTE,
        )
        meus += radar
        gravaMeus()
        return radar
    }

    /** Desfaz um descarte, devolvendo o radar da base. */
    fun restaurar(ponto: Ponto) {
        if (descartados.remove(ponto)) gravaDescartados()
    }

    /** Preenche o limite de um ponto próprio depois que ele já existe. */
    fun definirLimite(id: String, limite: Int): Boolean {
        val i = meus.indexOfFirst { it.id == id }
        if (i < 0) return false
        meus[i] = meus[i].copy(limite = limite)
        gravaMeus()
        return true
    }

    /** Aplica as edições sobre a base já fundida. */
    fun aplicar(base: List<Radar>): List<Radar> =
        base.filterNot { radar ->
            foiDescartado(radar.lat, radar.lon) || temMeuPertoDe(radar.lat, radar.lon)
        } + meus

    private fun foiDescartado(lat: Double, lon: Double): Boolean =
        descartados.any { Geo.distancia(lat, lon, it.lat, it.lon) <= RAIO_M }

    private fun temMeuPertoDe(lat: Double, lon: Double): Boolean =
        meus.any { Geo.distancia(lat, lon, it.lat, it.lon) <= RAIO_M }

    private fun carregar() {
        meus.clear()
        descartados.clear()
        arquivoMeus.takeIf { it.exists() }?.forEachLinhaUtil { c ->
            if (c.size >= 3) {
                val lat = c[1].toDoubleOrNull()
                val lon = c[2].toDoubleOrNull()
                if (lat != null && lon != null) {
                    meus += Radar(
                        id = c[0],
                        lat = lat,
                        lon = lon,
                        limite = c.getOrNull(3)?.toIntOrNull() ?: Radar.LIMITE_DESCONHECIDO,
                        sentido = Radar.SENTIDO_DESCONHECIDO,
                        tipo = c.getOrElse(5) { "meu" },
                        fonte = FONTE,
                    )
                }
            }
        }
        arquivoDescartados.takeIf { it.exists() }?.forEachLinhaUtil { c ->
            if (c.size >= 2) {
                val lat = c[0].toDoubleOrNull()
                val lon = c[1].toDoubleOrNull()
                if (lat != null && lon != null) descartados += Ponto(lat, lon)
            }
        }
    }

    private inline fun File.forEachLinhaUtil(acao: (List<String>) -> Unit) {
        runCatching {
            useLines { linhas ->
                linhas.forEach { linha ->
                    if (linha.isNotBlank() && !linha.startsWith("#")) {
                        acao(linha.split(','))
                    }
                }
            }
        }
    }

    private fun gravaMeus() {
        // Double.toString não depende de locale; formatar daria vírgula decimal
        // em pt-BR e quebraria o CSV na leitura seguinte.
        escreve(
            arquivoMeus,
            "# pontos marcados por você no app; pode editar à mão\n" +
                "id,lat,lon,limite,sentido,tipo,fonte,validade\n" +
                meus.joinToString("") {
                    "${it.id},${it.lat},${it.lon},${it.limite},-1,${it.tipo},$FONTE,\n"
                },
        )
    }

    private fun gravaDescartados() {
        escreve(
            arquivoDescartados,
            "# radares que você mandou ignorar; apague a linha para voltar a avisar\n" +
                "lat,lon\n" +
                descartados.joinToString("") { "${it.lat},${it.lon}\n" },
        )
    }

    private fun escreve(arquivo: File, conteudo: String) {
        runCatching {
            arquivo.parentFile?.mkdirs()
            arquivo.writeText(conteudo)
        }
    }

    val arquivoMeus: File get() = File(diretorio, ARQUIVO_MEUS)
    val arquivoDescartados: File get() = File(diretorio, ARQUIVO_DESCARTADOS)

    companion object {
        /** Mesmo raio que o repositório usa para considerar dois pontos o mesmo equipamento. */
        const val RAIO_M = 60.0

        /** Marca a origem na base carregada, para a tela saber o que é editável. */
        const val FONTE = "meu"

        const val ARQUIVO_MEUS = "meus_radares.csv"
        const val ARQUIVO_DESCARTADOS = "descartados.csv"
    }
}
