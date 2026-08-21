package org.danielmarques.pardal

import org.danielmarques.pardal.alert.Alerta
import org.danielmarques.pardal.alert.Config
import org.danielmarques.pardal.alert.Fixo
import org.danielmarques.pardal.alert.Geo
import org.danielmarques.pardal.alert.Nivel
import org.danielmarques.pardal.alert.ProximityEngine
import org.danielmarques.pardal.data.Radar
import kotlin.math.cos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cenários com traces sintéticos. As coordenadas ficam perto do Eixo Monumental
 * em Brasília só para os números serem plausíveis; a lógica não depende disso.
 */
class ProximityEngineTest {

    private val base = -15.8000
    private val baseLon = -47.9000

    /** Move [metros] ao norte de [base] — 1° de latitude são ~111.320 m. */
    private fun aoNorte(metros: Double) = base + metros / 111_320.0

    private fun aoLeste(metros: Double) =
        baseLon + metros / (111_320.0 * cos(Math.toRadians(base)))

    private fun kmh(v: Double) = v / 3.6

    private fun fixo(
        lat: Double = base,
        lon: Double = baseLon,
        rumo: Double = 0.0,
        velocidadeKmh: Double = 60.0,
        instanteMs: Long = 0L,
    ) = Fixo(lat, lon, rumo, kmh(velocidadeKmh), instanteMs)

    private fun radar(
        lat: Double,
        lon: Double = baseLon,
        limite: Int = 60,
        sentido: Int = Radar.SENTIDO_DESCONHECIDO,
        id: String = "r1",
        validade: String = "",
    ) = Radar(id = id, lat = lat, lon = lon, limite = limite, sentido = sentido, validade = validade)

    // ---------------------------------------------------------------- básico

    @Test
    fun `carro parado nao gera alerta`() {
        val motor = ProximityEngine()
        val alertas = motor.avaliar(
            fixo(velocidadeKmh = 3.0),
            listOf(radar(aoNorte(100.0))),
        )
        assertTrue("parado no semáforo não pode bipar", alertas.isEmpty())
    }

    @Test
    fun `radar a frente gera aviso`() {
        val motor = ProximityEngine()
        // A 60 km/h o alcance de aviso é max(300, 16,7*20) = 333 m.
        val alertas = motor.avaliar(fixo(), listOf(radar(aoNorte(320.0))))
        assertEquals(1, alertas.size)
        assertEquals(Nivel.AVISO, alertas[0].nivel)
    }

    @Test
    fun `radar atras nao gera alerta`() {
        val motor = ProximityEngine()
        // Carro apontado ao norte, radar 200 m ao SUL.
        val alertas = motor.avaliar(fixo(rumo = 0.0), listOf(radar(aoNorte(-200.0))))
        assertTrue("radar já ultrapassado não pode avisar", alertas.isEmpty())
    }

    @Test
    fun `radar da pista contraria nao gera alerta`() {
        val motor = ProximityEngine()
        // Radar à frente, mas fiscalizando quem vai ao sul; o carro vai ao norte.
        val alertas = motor.avaliar(
            fixo(rumo = 0.0),
            listOf(radar(aoNorte(250.0), sentido = 180)),
        )
        assertTrue("sentido oposto tem que ser filtrado", alertas.isEmpty())
    }

    @Test
    fun `radar lateral fora do cone nao gera alerta`() {
        val motor = ProximityEngine()
        // 250 m a leste, carro indo ao norte: rumo até o radar é 90°, fora do cone de 40°.
        val alertas = motor.avaliar(fixo(rumo = 0.0), listOf(radar(base, aoLeste(250.0))))
        assertTrue("rua paralela não pode disparar", alertas.isEmpty())
    }

    // ------------------------------------------------------------- distâncias

    @Test
    fun `limiar em tempo escala com a velocidade`() {
        // A 100 km/h (27,8 m/s) o aviso começa a 556 m; a 40 km/h, no piso de 300 m.
        val rapido = ProximityEngine()
        assertEquals(
            1,
            rapido.avaliar(fixo(velocidadeKmh = 100.0), listOf(radar(aoNorte(500.0)))).size,
        )

        val devagar = ProximityEngine()
        assertTrue(
            "a 40 km/h um radar a 500 m ainda está longe demais",
            devagar.avaliar(fixo(velocidadeKmh = 40.0), listOf(radar(aoNorte(500.0)))).isEmpty(),
        )
    }

    @Test
    fun `aproximacao progride aviso atencao iminente uma vez cada`() {
        val motor = ProximityEngine()
        val alvo = radar(aoNorte(600.0))
        val vistos = mutableListOf<Nivel>()

        // Aproxima de 600 m até 10 m, um passo de 10 m por segundo simulado.
        var distancia = 600.0
        var t = 0L
        while (distancia > 10.0) {
            val pos = aoNorte(600.0 - distancia)
            motor.avaliar(fixo(lat = pos, velocidadeKmh = 60.0, instanteMs = t), listOf(alvo))
                .forEach { vistos += it.nivel }
            distancia -= 10.0
            t += 1000L
        }

        assertEquals(
            "cada nível dispara exatamente uma vez, em ordem",
            listOf(Nivel.AVISO, Nivel.ATENCAO, Nivel.IMINENTE),
            vistos,
        )
    }

    @Test
    fun `mesmo radar nao repete no mesmo nivel`() {
        val motor = ProximityEngine()
        val alvo = radar(aoNorte(320.0))
        val primeiro = motor.avaliar(fixo(instanteMs = 0), listOf(alvo))
        val segundo = motor.avaliar(fixo(instanteMs = 1000), listOf(alvo))
        assertEquals(1, primeiro.size)
        assertTrue("repetir o mesmo nível é ruído", segundo.isEmpty())
    }

    // ----------------------------------------------------------------- limite

    @Test
    fun `marca excesso apenas acima do limite mais tolerancia`() {
        val alvo = radar(aoNorte(320.0), limite = 60)

        // 65 km/h com tolerância de 7: ainda dentro.
        assertFalse(
            ProximityEngine().avaliar(fixo(velocidadeKmh = 65.0), listOf(alvo))[0].acimaDoLimite,
        )
        // 80 km/h: excesso.
        assertTrue(
            ProximityEngine().avaliar(fixo(velocidadeKmh = 80.0), listOf(alvo))[0].acimaDoLimite,
        )
    }

    @Test
    fun `radar sem limite conhecido nunca marca excesso`() {
        val alvo = radar(aoNorte(320.0), limite = Radar.LIMITE_DESCONHECIDO)
        val alerta = ProximityEngine().avaliar(fixo(velocidadeKmh = 120.0), listOf(alvo))[0]
        assertFalse("sem limite na base não dá para afirmar excesso", alerta.acimaDoLimite)
    }

    // ------------------------------------------------------------- aferição

    @Test
    fun `afericao vencida so e ignorada quando configurado`() {
        val vencido = radar(aoNorte(320.0), validade = "2020-01-01")

        val padrao = ProximityEngine(hojeIso = { "2026-08-21" })
        assertEquals(
            "por padrão avisa mesmo vencido: a base pode estar atrasada",
            1,
            padrao.avaliar(fixo(), listOf(vencido)).size,
        )

        val filtrando = ProximityEngine(
            config = Config(ignorarAfericaoVencida = true),
            hojeIso = { "2026-08-21" },
        )
        assertTrue(filtrando.avaliar(fixo(), listOf(vencido)).isEmpty())
    }

    // ------------------------------------------------------------- reentrada

    @Test
    fun `afastar do radar libera novo alerta na volta`() {
        val motor = ProximityEngine()
        val alvo = radar(aoNorte(320.0))

        assertEquals(1, motor.avaliar(fixo(instanteMs = 0), listOf(alvo)).size)

        // Recua 100 m: a distância cresce, o motor esquece o radar.
        motor.avaliar(fixo(lat = aoNorte(-100.0), instanteMs = 5_000), listOf(alvo))

        // Volta ao ponto de partida — tem que avisar de novo.
        val revisita = motor.avaliar(fixo(instanteMs = 10_000), listOf(alvo))
        assertEquals("dar a volta e passar de novo precisa avisar", 1, revisita.size)
    }

    @Test
    fun `curva antes do radar cancela o alerta pendente`() {
        val motor = ProximityEngine()
        val alvo = radar(aoNorte(320.0))
        assertEquals(1, motor.avaliar(fixo(instanteMs = 0), listOf(alvo)).size)

        // Vira à direita e segue a leste: o radar sai do cone.
        val depoisDaCurva = motor.avaliar(
            fixo(lat = aoNorte(50.0), rumo = 90.0, instanteMs = 3_000),
            listOf(alvo),
        )
        assertTrue("saiu da via do radar, não deve insistir", depoisDaCurva.isEmpty())
    }

    // ------------------------------------------------------------ ordenação

    @Test
    fun `dois radares proximos saem do mais perto para o mais longe`() {
        val motor = ProximityEngine()
        val alertas: List<Alerta> = motor.avaliar(
            fixo(velocidadeKmh = 100.0),
            listOf(radar(aoNorte(500.0), id = "longe"), radar(aoNorte(200.0), id = "perto")),
        )
        assertEquals(2, alertas.size)
        assertEquals("perto", alertas[0].radar.id)
        assertEquals("longe", alertas[1].radar.id)
    }
}

class GeoTest {

    @Test
    fun `distancia confere com valor conhecido`() {
        // Um centésimo de grau de latitude são ~1113 m em qualquer lugar.
        val d = Geo.distancia(-15.80, -47.90, -15.81, -47.90)
        assertEquals(1113.0, d, 5.0)
    }

    @Test
    fun `rumo ao norte e zero e ao leste e noventa`() {
        assertEquals(0.0, Geo.rumo(-15.80, -47.90, -15.79, -47.90), 0.5)
        assertEquals(90.0, Geo.rumo(-15.80, -47.90, -15.80, -47.89), 0.5)
    }

    @Test
    fun `diferenca angular atravessa o zero`() {
        assertEquals("350° e 10° distam 20°, não 340°", 20.0, Geo.diferencaAngular(350.0, 10.0), 0.01)
        assertEquals(180.0, Geo.diferencaAngular(0.0, 180.0), 0.01)
        assertEquals(0.0, Geo.diferencaAngular(42.0, 42.0), 0.01)
    }
}
