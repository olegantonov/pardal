package org.danielmarques.pardal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IniciadorJobTest {

    @Test
    fun `nao reagenda quando o servico ja esta de pe`() {
        // O trabalho do job é subir o serviço. Com ele de pé não há o que
        // fazer, e reagendar aqui era o que mantinha o disparo a cada 10 s
        // pela viagem inteira.
        assertNull(IniciadorJob.proximoAtrasoMs(servicoAtivo = true))
    }

    @Test
    fun `reagenda com folga enquanto o servico nao sobe`() {
        val atraso = IniciadorJob.proximoAtrasoMs(servicoAtivo = false)
        assertEquals(IniciadorJob.RETENTATIVA_MS, atraso)
    }
}
