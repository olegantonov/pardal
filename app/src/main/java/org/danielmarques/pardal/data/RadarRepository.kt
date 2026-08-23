package org.danielmarques.pardal.data

import android.content.Context
import android.util.Log
import org.danielmarques.pardal.alert.Geo
import org.danielmarques.pardal.importer.CsvPoiImporter
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

/**
 * Carrega `radares.csv.gz` e mantém o índice espacial em memória.
 *
 * Procura o banco em duas camadas: primeiro o baixado pelo auto-update em
 * `filesDir`, depois o embutido no APK. Assim uma atualização de dados nunca
 * deixa o app sem base, e um arquivo corrompido cai de volta no do APK.
 */
class RadarRepository(private val contexto: Context) {

    @Volatile
    var indice: GridIndex = GridIndex(emptyList())
        private set

    @Volatile
    var origem: String = "nenhuma"
        private set

    val arquivoBaixado: File
        get() = File(contexto.filesDir, ARQUIVO)

    @Volatile
    var importados: Int = 0
        private set

    @Volatile
    var meusPontos: Int = 0
        private set

    /** Recarrega do disco. Devolve quantos radares ficaram carregados. */
    fun carregar(): Int {
        val base = carregarBase()
        val extras = carregarImportados()
        importados = extras.size

        val fundidos = if (extras.isEmpty()) base else funde(base, extras)

        // As edições vêm por último: o que o usuário corrigiu à mão manda em
        // qualquer base, e o descarte precisa alcançar também o importado.
        // Relidas do disco a cada carga, que é como as telas comunicam mudança.
        val edicoes = EdicoesUsuario(diretorioEdicoes)
        meusPontos = edicoes.meusPontos.size

        val todos = edicoes.aplicar(fundidos)
        indice = GridIndex(todos)
        return todos.size
    }

    /** Onde ficam `meus_radares.csv` e `descartados.csv`. */
    private val diretorioEdicoes: File
        get() = contexto.getExternalFilesDir(null) ?: contexto.filesDir

    /**
     * Junta a base pública com a importada, descartando o que já existe.
     *
     * O importado ganha na sobreposição: se o usuário se deu ao trabalho de
     * trazer outra base, é porque confia mais nela. O que ele não tem, a base
     * pública continua cobrindo.
     */
    private fun funde(base: List<Radar>, extras: List<Radar>): List<Radar> {
        val grade = GridIndex(extras)
        val sobreviventes = base.filter { r ->
            grade.proximos(r.lat, r.lon, RAIO_DEDUPE_M).none {
                Geo.distancia(r.lat, r.lon, it.lat, it.lon) <= RAIO_DEDUPE_M
            }
        }
        Log.i(TAG, "fusão: ${extras.size} importados + ${sobreviventes.size} da base pública")
        return sobreviventes + extras
    }

    /**
     * Lê a base de terceiros que o usuário colocou em
     * `Android/data/org.danielmarques.pardal/files/importar.csv`.
     *
     * Não vem do GitHub de propósito: MapaRadar e SCDB não permitem
     * redistribuição. Ver DADOS.md.
     */
    private fun carregarImportados(): List<Radar> {
        val arquivo = arquivoImportacao ?: return emptyList()
        if (!arquivo.exists()) return emptyList()
        return runCatching {
            CsvPoiImporter.importar(arquivo, "importado").also {
                Log.i(TAG, "importados ${it.radares.size} de ${arquivo.name} " +
                    "(${it.linhasIgnoradas} descartados)")
            }.radares
        }.getOrElse {
            Log.w(TAG, "falha ao importar ${arquivo.name}", it)
            emptyList()
        }
    }

    val arquivoImportacao: File?
        get() = contexto.getExternalFilesDir(null)?.let { File(it, ARQUIVO_IMPORTACAO) }

    private fun carregarBase(): List<Radar> {
        val baixado = arquivoBaixado
        if (baixado.exists()) {
            runCatching { baixado.inputStream().use { leCsv(it) } }
                .onSuccess { radares ->
                    if (radares.isNotEmpty()) {
                        origem = "baixado"
                        Log.i(TAG, "banco baixado: ${radares.size} radares")
                        return radares
                    }
                }
                .onFailure { Log.w(TAG, "banco baixado ilegível, usando o do APK", it) }
        }

        val radares = runCatching {
            contexto.assets.open(ASSET).use { leCsv(it) }
        }.getOrElse {
            Log.e(TAG, "sem banco utilizável", it)
            emptyList()
        }
        origem = if (radares.isEmpty()) "nenhuma" else "embutido"
        Log.i(TAG, "banco embutido: ${radares.size} radares")
        return radares
    }

    private fun leCsv(entrada: InputStream): List<Radar> {
        val radares = ArrayList<Radar>(11_000)
        BufferedReader(InputStreamReader(descomprimeSePreciso(entrada), Charsets.UTF_8)).use { leitor ->
            var primeira = true
            leitor.forEachLine { linha ->
                if (primeira) {
                    primeira = false
                    return@forEachLine
                }
                if (linha.isBlank()) return@forEachLine
                converte(linha)?.let(radares::add)
            }
        }
        return radares
    }

    /** id,lat,lon,limite,sentido,tipo,fonte,validade,eixo */
    private fun converte(linha: String): Radar? {
        val c = linha.split(',')
        if (c.size < 7) return null
        val lat = c[1].toDoubleOrNull() ?: return null
        val lon = c[2].toDoubleOrNull() ?: return null
        return Radar(
            id = c[0],
            lat = lat,
            lon = lon,
            limite = c[3].toIntOrNull() ?: Radar.LIMITE_DESCONHECIDO,
            sentido = c[4].toIntOrNull() ?: Radar.SENTIDO_DESCONHECIDO,
            tipo = c[5],
            fonte = c[6],
            validade = c.getOrElse(7) { "" },
            eixo = c.getOrElse(8) { "" }.toIntOrNull() ?: Radar.EIXO_DESCONHECIDO,
        )
    }

    /**
     * Aceita CSV puro ou gzipado, decidindo pelos bytes mágicos.
     *
     * Necessário porque o aapt2 descomprime sozinho qualquer asset terminado em
     * `.gz` na hora de empacotar o APK — o arquivo embutido chega aqui em texto
     * puro, enquanto o baixado do GitHub chega comprimido. Farejar é mais
     * confiável que confiar no nome.
     */
    private fun descomprimeSePreciso(entrada: InputStream): InputStream {
        val buffer = BufferedInputStream(entrada, 4096)
        buffer.mark(2)
        val primeiro = buffer.read()
        val segundo = buffer.read()
        buffer.reset()
        val ehGzip = primeiro == 0x1f && segundo == 0x8b
        return if (ehGzip) GZIPInputStream(buffer) else buffer
    }

    companion object {
        /** Nome do arquivo baixado pelo auto-update, em filesDir. */
        const val ARQUIVO = "radares.csv.gz"

        /**
         * Nome do embutido no APK. Deliberadamente sem `.gz`: o aapt2 trata
         * essa extensão de forma especial e desfaz a compressão.
         */
        const val ASSET = "radares.bin"

        /** Base de terceiros trazida pelo usuário; ver DADOS.md. */
        const val ARQUIVO_IMPORTACAO = "importar.csv"

        /** Radares mais próximos que isto são o mesmo equipamento. */
        private const val RAIO_DEDUPE_M = 60.0

        private const val TAG = "PardalRepo"
    }
}
