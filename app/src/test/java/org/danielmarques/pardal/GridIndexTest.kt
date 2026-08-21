package org.danielmarques.pardal

import org.danielmarques.pardal.alert.Geo
import org.danielmarques.pardal.data.GridIndex
import org.danielmarques.pardal.data.Radar
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GridIndexTest {

    private fun radar(id: String, lat: Double, lon: Double) = Radar(id = id, lat = lat, lon = lon)

    @Test
    fun `indice vazio nao quebra`() {
        assertTrue(GridIndex(emptyList()).proximos(-15.8, -47.9, 500.0).isEmpty())
    }

    @Test
    fun `encontra o que esta dentro e ignora o que esta fora`() {
        val indice = GridIndex(
            listOf(
                radar("perto", -15.8000, -47.9000),
                radar("meio", -15.8027, -47.9000),   // ~300 m ao sul
                radar("longe", -15.8500, -47.9000),  // ~5,6 km ao sul
            )
        )
        val achados = indice.proximos(-15.8, -47.9, 500.0).map { it.id }.toSet()
        assertEquals(setOf("perto", "meio"), achados)
    }

    /**
     * O ponto que mais me preocupava: uma varredura fixa de 3x3 células (0,01°
     * cada, ~1,1 km) perde radares quando o raio passa de ~1,1 km — que é
     * exatamente o caso a 120 km/h, onde o alcance de aviso passa de 660 m e o
     * serviço consulta com 833 m.
     */
    @Test
    fun `raio maior que a celula nao perde radares`() {
        val alvos = (1..40).map { i ->
            radar("r$i", -15.8 + i * 0.002, -47.9 + i * 0.001)
        }
        val indice = GridIndex(alvos)

        for (raio in listOf(200.0, 800.0, 2000.0, 5000.0)) {
            val porForcaBruta = alvos.filter {
                Geo.distancia(-15.8, -47.9, it.lat, it.lon) <= raio
            }.map { it.id }.toSet()
            val peloIndice = indice.proximos(-15.8, -47.9, raio).map { it.id }.toSet()

            assertTrue(
                "raio $raio m: o índice perdeu ${porForcaBruta - peloIndice}",
                peloIndice.containsAll(porForcaBruta),
            )
        }
    }

    @Test
    fun `concorda com a forca bruta em nuvem aleatoria`() {
        val aleatorio = Random(42)
        val radares = (1..3000).map { i ->
            radar("r$i", -20.0 + aleatorio.nextDouble() * 10, -50.0 + aleatorio.nextDouble() * 10)
        }
        val indice = GridIndex(radares)

        repeat(30) {
            val lat = -20.0 + aleatorio.nextDouble() * 10
            val lon = -50.0 + aleatorio.nextDouble() * 10
            val raio = 1000.0 + aleatorio.nextDouble() * 4000.0

            val esperado = radares.filter { Geo.distancia(lat, lon, it.lat, it.lon) <= raio }
                .map { it.id }.toSet()
            val obtido = indice.proximos(lat, lon, raio).map { it.id }.toSet()

            assertTrue(
                "faltaram ${esperado - obtido} em ($lat,$lon) r=$raio",
                obtido.containsAll(esperado),
            )
        }
    }

    @Test
    fun `atravessa o antimeridiano de longitude sem explodir`() {
        // Não acontece no Brasil, mas uma célula negativa perto de lon 0 já
        // quebrou o empacotamento de chave em versão anterior.
        val indice = GridIndex(listOf(radar("a", 0.0001, -0.0001), radar("b", -0.0001, 0.0001)))
        assertEquals(2, indice.proximos(0.0, 0.0, 500.0).size)
    }
}
