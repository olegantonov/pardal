package org.danielmarques.pardal.update

import android.content.Context
import android.util.Log
import org.danielmarques.pardal.BuildConfig
import org.danielmarques.pardal.Preferencias
import org.danielmarques.pardal.data.RadarRepository
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Busca atualizações no GitHub. Dois canais independentes:
 *
 *  - **Banco de radares**: a tag `dados` é movida a cada rodada do pipeline, o
 *    que dá uma URL estável. Basta ler o `manifest.json` e comparar a versão —
 *    nem precisa da API do GitHub, nem de autenticação.
 *  - **APK**: aí sim usa a API de releases, para descobrir a `tag_name` e o
 *    asset da versão mais nova.
 *
 * O download do banco é verificado por sha256 e trocado por rename atômico, de
 * modo que uma queda de rede no meio nunca deixa um arquivo pela metade no
 * lugar do bom.
 */
class Atualizador(private val contexto: Context) {

    private val prefs = Preferencias(contexto)
    private val executor = Executors.newSingleThreadExecutor()

    fun verificarEmSegundoPlano(aoTerminar: (String) -> Unit) {
        executor.execute {
            val resumo = runCatching { verificar() }
                .getOrElse { erro ->
                    Log.w(TAG, "falha ao verificar atualizações", erro)
                    "Falha ao verificar: ${erro.message}"
                }
            prefs.ultimaChecagemMs = System.currentTimeMillis()
            aoTerminar(resumo)
        }
    }

    /** Executa a verificação. Chamar fora da thread principal. */
    fun verificar(): String {
        val partes = mutableListOf<String>()
        partes += verificarBanco()
        partes += verificarApk()
        return partes.joinToString("\n")
    }

    // ---------------------------------------------------------------- banco

    private fun verificarBanco(): String {
        val manifesto = JSONObject(baixaTexto("$BASE_DADOS/manifest.json"))
        val versao = manifesto.getString("versao")
        val sha = manifesto.getString("sha256")

        if (versao == prefs.versaoBanco && File(contexto.filesDir, RadarRepository.ARQUIVO).exists()) {
            return "Banco já está na versão $versao."
        }

        val temporario = File(contexto.filesDir, "${RadarRepository.ARQUIVO}.parcial")
        baixaArquivo("$BASE_DADOS/${RadarRepository.ARQUIVO}", temporario)

        val calculado = sha256(temporario)
        if (!calculado.equals(sha, ignoreCase = true)) {
            temporario.delete()
            return "Banco baixado com sha256 divergente — descartado."
        }

        val destino = File(contexto.filesDir, RadarRepository.ARQUIVO)
        if (!temporario.renameTo(destino)) {
            temporario.delete()
            return "Não foi possível instalar o banco baixado."
        }

        prefs.versaoBanco = versao
        val total = manifesto.optInt("total", 0)
        return "Banco atualizado para $versao ($total radares)."
    }

    // ------------------------------------------------------------------ apk

    private fun verificarApk(): String {
        val release = JSONObject(baixaTexto(API_RELEASE))
        val tag = release.optString("tag_name").removePrefix("v")
        if (tag.isEmpty()) return "Nenhum release de APK publicado."

        if (!versaoMaior(tag, BuildConfig.VERSION_NAME)) {
            return "App já está na versão ${BuildConfig.VERSION_NAME}."
        }
        return "Versão $tag disponível — toque em Atualizar com o carro parado."
    }

    /** Compara "1.2.10" com "1.2.9" numericamente, não como texto. */
    private fun versaoMaior(candidata: String, atual: String): Boolean {
        val a = candidata.split('.').mapNotNull { it.toIntOrNull() }
        val b = atual.split('.').mapNotNull { it.toIntOrNull() }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    // ------------------------------------------------------------------ rede

    private fun abre(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "pardal/${BuildConfig.VERSION_NAME}")
            setRequestProperty("Accept", "application/vnd.github+json")
        }

    private fun baixaTexto(url: String): String {
        val conexao = abre(url)
        try {
            if (conexao.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conexao.responseCode} em $url")
            }
            return conexao.inputStream.bufferedReader().readText()
        } finally {
            conexao.disconnect()
        }
    }

    private fun baixaArquivo(url: String, destino: File) {
        val conexao = abre(url)
        try {
            if (conexao.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conexao.responseCode} em $url")
            }
            destino.outputStream().use { saida -> conexao.inputStream.copyTo(saida) }
        } finally {
            conexao.disconnect()
        }
    }

    private fun sha256(arquivo: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        arquivo.inputStream().use { entrada ->
            val buffer = ByteArray(8192)
            while (true) {
                val lidos = entrada.read(buffer)
                if (lidos <= 0) break
                digest.update(buffer, 0, lidos)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "PardalUpdate"
        private const val REPO = "olegantonov/pardal"
        const val BASE_DADOS = "https://github.com/$REPO/releases/download/dados"
        const val API_RELEASE = "https://api.github.com/repos/$REPO/releases/latest"
    }
}
