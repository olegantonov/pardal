package org.danielmarques.pardal

import org.danielmarques.pardal.data.Radar
import org.danielmarques.pardal.importer.CsvPoiImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvPoiImporterTest {

    private fun importa(texto: String) =
        CsvPoiImporter.importar(texto.byteInputStream(), "teste")

    @Test
    fun `le o formato do maparadar com lon lat e sufixo arroba`() {
        // Formato real do export: longitude primeiro, CRLF, velocidade após @.
        val resultado = importa(
            "-43.030287,-22.665031,Radar Fixo - 30 kmh@30\r\n" +
                "-46.549897,-23.120720,Semaforo com Radar - 60 kmh@60\r\n"
        )
        assertTrue("o exportador escreve lon,lat", resultado.ordemInvertida)
        assertEquals(2, resultado.radares.size)

        val primeiro = resultado.radares[0]
        assertEquals(-22.665031, primeiro.lat, 1e-6)
        assertEquals(-43.030287, primeiro.lon, 1e-6)
        assertEquals(30, primeiro.limite)
        assertEquals("fixo", primeiro.tipo)
        assertEquals("semaforo", resultado.radares[1].tipo)
    }

    @Test
    fun `le tambem lat lon quando e essa a ordem`() {
        val resultado = importa("-22.665031,-43.030287,Radar Fixo@60\n")
        assertFalse(resultado.ordemInvertida)
        assertEquals(-22.665031, resultado.radares[0].lat, 1e-6)
    }

    @Test
    fun `classifica movel e policia como movel`() {
        val resultado = importa(
            "-43.0,-22.6,Radar Movel - 80 kmh@80\n" +
                "-43.1,-22.7,Policia Rodoviaria - 40 kmh@40\n"
        )
        assertTrue(resultado.radares.all { it.tipo == "movel" })
    }

    @Test
    fun `semaforo sem radar fica sem limite`() {
        // "Semaforo com Camera - 0 kmh@0": não fiscaliza velocidade.
        val resultado = importa("-43.0,-22.6,Semaforo com Camera - 0 kmh@0\n")
        assertEquals(Radar.LIMITE_DESCONHECIDO, resultado.radares[0].limite)
    }

    @Test
    fun `descarta coordenada fora do Brasil`() {
        val resultado = importa(
            "-43.030287,-22.665031,Radar Fixo@60\n" +
                "2.349014,48.864716,Radar em Paris@50\n"
        )
        assertEquals(1, resultado.radares.size)
        assertEquals(1, resultado.linhasIgnoradas)
    }

    @Test
    fun `ignora cabecalho comentario e linha quebrada`() {
        val resultado = importa(
            "# exportado em 2026-08-21\n" +
                "\n" +
                "lixo,sem,numero\n" +
                "-43.030287,-22.665031,Radar Fixo@60\n"
        )
        assertEquals(1, resultado.radares.size)
    }

    @Test
    fun `extrai velocidade do texto quando nao ha sufixo arroba`() {
        val resultado = importa("-43.030287,-22.665031,Radar Fixo 80 km/h\n")
        assertEquals(80, resultado.radares[0].limite)
    }

    @Test
    fun `arquivo vazio nao quebra`() {
        val resultado = importa("")
        assertTrue(resultado.radares.isEmpty())
    }
}
