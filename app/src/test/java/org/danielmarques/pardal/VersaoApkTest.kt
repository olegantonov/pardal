package org.danielmarques.pardal

import org.danielmarques.pardal.update.ReleaseGitHub
import org.danielmarques.pardal.update.VersaoApk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersaoApkTest {

    private fun comApk(tag: String) = ReleaseGitHub(tag, "https://exemplo/pardal-$tag.apk")
    private fun semApk(tag: String) = ReleaseGitHub(tag, null)

    @Test
    fun `releases de dados na frente nao escondem o app`() {
        val lista = listOf(
            semApk("fonte-osm"), semApk("fonte-inmetro"), semApk("dados"),
            comApk("v0.1.9"), comApk("v0.1.8"),
        )
        assertEquals("v0.1.9", VersaoApk.maisNova(lista)?.tag)
    }

    @Test
    fun `escolhe pelo numero e nao pela ordem da lista`() {
        val lista = listOf(comApk("v0.1.9"), comApk("v0.1.10"), comApk("v0.1.2"))
        assertEquals("v0.1.10", VersaoApk.maisNova(lista)?.tag)
    }

    @Test
    fun `versao ainda sem APK cede lugar a anterior`() {
        val lista = listOf(semApk("v0.2.0"), comApk("v0.1.9"))
        assertEquals("v0.1.9", VersaoApk.maisNova(lista)?.tag)
    }

    @Test
    fun `APK em tag que nao e de versao fica de fora`() {
        assertNull(VersaoApk.maisNova(listOf(comApk("dados"), comApk("v0.2.0-teste"))))
        assertNull(VersaoApk.maisNova(emptyList()))
    }

    @Test
    fun `compara versoes de tamanhos diferentes`() {
        assertEquals(0, VersaoApk.compara("0.2", "0.2.0"))
        assertTrue(VersaoApk.compara("0.2.0", "0.1.9") > 0)
        assertTrue(VersaoApk.compara("0.1.9", "0.1.10") < 0)
    }
}
