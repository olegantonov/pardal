package org.danielmarques.pardal.data

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max

/**
 * Índice espacial em grade regular sobre os radares.
 *
 * São ~9 mil pontos no Brasil inteiro: cabem folgados em memória e uma grade
 * simples resolve a consulta em microssegundos, sem precisar de R-tree nem de
 * SQLite. A célula de 0,01° dá cerca de 1,1 km de lado.
 */
class GridIndex(val radares: List<Radar>, private val grauCelula: Double = 0.01) {

    private val celulas: Map<Long, IntArray> = buildMap<Long, MutableList<Int>> {
        radares.forEachIndexed { i, r ->
            getOrPut(chave(r.lat, r.lon)) { mutableListOf() }.add(i)
        }
    }.mapValues { it.value.toIntArray() }

    val tamanho: Int get() = radares.size

    /**
     * Radares a até [raioM] metros do ponto.
     *
     * Varre as células que o raio alcança, não um 3x3 fixo: com o carro a 120
     * km/h o alcance de aviso passa de 660 m e um 3x3 já começa a cortar
     * radares na borda.
     */
    fun proximos(lat: Double, lon: Double, raioM: Double): List<Radar> {
        val grausLat = raioM / 111_320.0
        // Um grau de longitude encurta conforme se afasta do equador.
        val grausLon = raioM / (111_320.0 * max(0.1, cos(Math.toRadians(lat))))
        val alcanceY = (grausLat / grauCelula).toInt() + 1
        val alcanceX = (grausLon / grauCelula).toInt() + 1

        val cy = piso(lat)
        val cx = piso(lon)
        val encontrados = mutableListOf<Radar>()

        for (dy in -alcanceY..alcanceY) {
            for (dx in -alcanceX..alcanceX) {
                val indices = celulas[combina(cy + dy, cx + dx)] ?: continue
                for (i in indices) {
                    val r = radares[i]
                    // Descarte barato por caixa antes da haversine.
                    if (abs(r.lat - lat) > grausLat || abs(r.lon - lon) > grausLon) continue
                    encontrados += r
                }
            }
        }
        return encontrados
    }

    private fun piso(valor: Double): Int = Math.floor(valor / grauCelula).toInt()

    private fun chave(lat: Double, lon: Double): Long = combina(piso(lat), piso(lon))

    private fun combina(y: Int, x: Int): Long = (y.toLong() shl 32) or (x.toLong() and 0xFFFFFFFFL)
}
