package org.danielmarques.pardal

import org.danielmarques.pardal.data.EdicoesUsuario
import org.danielmarques.pardal.data.Radar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EdicoesUsuarioTest {

    private fun pasta(): File =
        File.createTempFile("pardal", "").let {
            it.delete()
            it.mkdirs()
            it
        }

    private fun radar(id: String, lat: Double, lon: Double, limite: Int = 60) =
        Radar(id = id, lat = lat, lon = lon, limite = limite, fonte = "base")

    @Test
    fun `descarte apaga o radar da base que esta no mesmo lugar`() {
        val edicoes = EdicoesUsuario(pasta())
        val alvo = radar("a", -15.7801, -47.9292)
        val outro = radar("b", -15.7900, -47.9400)

        edicoes.descartar(alvo)

        val resultado = edicoes.aplicar(listOf(alvo, outro))
        assertEquals(listOf("b"), resultado.map { it.id })
    }

    @Test
    fun `ponto incluido entra na base`() {
        val edicoes = EdicoesUsuario(pasta())

        edicoes.incluir(lat = -15.7801, lon = -47.9292, limite = 80)

        val resultado = edicoes.aplicar(emptyList())
        assertEquals(1, resultado.size)
        assertEquals(-15.7801, resultado[0].lat, 1e-6)
        assertEquals(80, resultado[0].limite)
        assertEquals(Radar.SENTIDO_DESCONHECIDO, resultado[0].sentido)
    }

    @Test
    fun `edicoes sobrevivem ao reinicio do app`() {
        val dir = pasta()
        EdicoesUsuario(dir).apply {
            incluir(lat = -15.7801, lon = -47.9292, limite = 80)
            descartar(radar("a", -20.0, -40.0))
        }

        val depois = EdicoesUsuario(dir)

        val resultado = depois.aplicar(listOf(radar("a", -20.0, -40.0)))
        assertEquals("o descarte tinha que persistir", 1, resultado.size)
        assertEquals(-15.7801, resultado[0].lat, 1e-6)
        assertEquals(80, resultado[0].limite)
    }

    @Test
    fun `meu ponto substitui o da base no mesmo lugar`() {
        val edicoes = EdicoesUsuario(pasta())
        val daBase = radar("a", -15.7801, -47.9292, limite = 60)

        edicoes.incluir(lat = -15.78015, lon = -47.92925, limite = 80)

        val resultado = edicoes.aplicar(listOf(daBase))
        assertEquals("não pode alertar duas vezes no mesmo radar", 1, resultado.size)
        assertEquals(80, resultado[0].limite)
    }

    @Test
    fun `limite pode ser preenchido depois que o ponto ja existe`() {
        val dir = pasta()
        val edicoes = EdicoesUsuario(dir)
        val ponto = edicoes.incluir(lat = -15.7801, lon = -47.9292)
        assertEquals(Radar.LIMITE_DESCONHECIDO, ponto.limite)

        assertTrue(edicoes.definirLimite(ponto.id, 60))

        assertEquals(60, EdicoesUsuario(dir).aplicar(emptyList())[0].limite)
    }

    @Test
    fun `descartar um ponto meu apaga o ponto em vez de criar excecao`() {
        val edicoes = EdicoesUsuario(pasta())
        val meu = edicoes.incluir(lat = -15.7801, lon = -47.9292, limite = 60)

        edicoes.descartar(meu)

        assertTrue("o ponto tinha que sumir", edicoes.aplicar(emptyList()).isEmpty())
        // Se tivesse virado descarte permanente, um radar real que aparecesse
        // ali na próxima atualização da base ficaria mudo para sempre.
        val daBase = radar("novo", -15.7801, -47.9292)
        assertEquals(listOf("novo"), edicoes.aplicar(listOf(daBase)).map { it.id })
    }

    @Test
    fun `restaurar um descarte devolve o radar da base`() {
        val edicoes = EdicoesUsuario(pasta())
        val daBase = radar("a", -15.7801, -47.9292)
        edicoes.descartar(daBase)

        edicoes.restaurar(edicoes.pontosDescartados.single())

        assertEquals(listOf("a"), edicoes.aplicar(listOf(daBase)).map { it.id })
    }
}
