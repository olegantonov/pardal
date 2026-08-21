package org.danielmarques.pardal.importer

import android.util.Log
import org.danielmarques.pardal.data.Radar
import java.io.File
import java.io.InputStream

/**
 * Importa bases de radar de terceiros que o usuário obteve por conta própria.
 *
 * Existe por uma razão de licença: as duas melhores bases brasileiras não podem
 * ser redistribuídas neste repositório — o MapaRadar é CC BY-NC-ND (o "ND"
 * proíbe obra derivada) e o SCDB é pago. As duas permitem uso pessoal. Então o
 * app sabe *ler* o formato, e o dado entra pelo seu arquivo, nunca pelo GitHub.
 *
 * Aceita o CSV de POI usado por esses exportadores e por praticamente todo
 * aparelho de GPS:
 *
 *     longitude,latitude,Descrição - 60 kmh@60
 *
 * Detecta sozinho se as colunas vêm como `lon,lat` (convenção de POI, a mais
 * comum) ou `lat,lon`, testando qual ordem coloca os pontos dentro do Brasil.
 */
object CsvPoiImporter {

    private const val TAG = "PardalImport"

    /** Caixa continental do Brasil, com folga. */
    private const val LAT_MIN = -34.0
    private const val LAT_MAX = 6.0
    private const val LON_MIN = -74.5
    private const val LON_MAX = -33.5

    data class Resultado(
        val radares: List<Radar>,
        val linhasLidas: Int,
        val linhasIgnoradas: Int,
        val ordemInvertida: Boolean,
    )

    fun importar(arquivo: File, prefixo: String = "ext"): Resultado =
        arquivo.inputStream().use { importar(it, prefixo) }

    fun importar(entrada: InputStream, prefixo: String = "ext"): Resultado {
        val cruas = entrada.bufferedReader().readLines()
            .mapNotNull { separaColunas(it) }

        if (cruas.isEmpty()) return Resultado(emptyList(), 0, 0, false)

        val invertida = detectaOrdemInvertida(cruas)
        val radares = ArrayList<Radar>(cruas.size)
        var ignoradas = 0

        for ((indice, colunas) in cruas.withIndex()) {
            val (a, b, descricao) = colunas
            val lat = if (invertida) b else a
            val lon = if (invertida) a else b

            if (lat !in LAT_MIN..LAT_MAX || lon !in LON_MIN..LON_MAX) {
                ignoradas++
                continue
            }

            radares += Radar(
                id = "$prefixo-$indice",
                lat = lat,
                lon = lon,
                limite = extraiLimite(descricao),
                sentido = Radar.SENTIDO_DESCONHECIDO,
                tipo = classifica(descricao),
                fonte = prefixo,
            )
        }

        Log.i(TAG, "importados ${radares.size}, ignorados $ignoradas, invertida=$invertida")
        return Resultado(radares, cruas.size, ignoradas, invertida)
    }

    /** Devolve (primeiroNumero, segundoNumero, restoDaLinha) ou null. */
    private fun separaColunas(linha: String): Triple<Double, Double, String>? {
        val texto = linha.trim().removeSuffix("\r")
        if (texto.isEmpty() || texto.startsWith("#")) return null
        val partes = texto.split(',')
        if (partes.size < 2) return null
        val a = partes[0].trim().toDoubleOrNull() ?: return null
        val b = partes[1].trim().toDoubleOrNull() ?: return null
        val descricao = if (partes.size > 2) partes.drop(2).joinToString(",") else ""
        return Triple(a, b, descricao)
    }

    /**
     * Decide a ordem das colunas contando quantos pontos caem no Brasil em cada
     * hipótese. Mais robusto que confiar em cabeçalho, que metade dos
     * exportadores não escreve.
     */
    private fun detectaOrdemInvertida(cruas: List<Triple<Double, Double, String>>): Boolean {
        var comoLatLon = 0
        var comoLonLat = 0
        for ((a, b, _) in cruas.take(500)) {
            if (a in LAT_MIN..LAT_MAX && b in LON_MIN..LON_MAX) comoLatLon++
            if (b in LAT_MIN..LAT_MAX && a in LON_MIN..LON_MAX) comoLonLat++
        }
        return comoLonLat > comoLatLon
    }

    /** "Radar Fixo - 60 kmh@60" -> 60. Tenta o sufixo `@N` antes do texto. */
    private fun extraiLimite(descricao: String): Int {
        val aposArroba = descricao.substringAfterLast('@', "").trim()
        aposArroba.toIntOrNull()?.let { if (it in 10..140) return it }

        val noTexto = Regex("(\\d{2,3})\\s*km").find(descricao)?.groupValues?.get(1)
        noTexto?.toIntOrNull()?.let { if (it in 10..140) return it }

        return Radar.LIMITE_DESCONHECIDO
    }

    private fun classifica(descricao: String): String {
        val d = descricao.lowercase()
        return when {
            "semaforo" in d || "semáforo" in d || "sinal" in d -> "semaforo"
            "lombada" in d || "quebra-mola" in d -> "lombada"
            "movel" in d || "móvel" in d || "policia" in d || "polícia" in d -> "movel"
            else -> "fixo"
        }
    }
}
