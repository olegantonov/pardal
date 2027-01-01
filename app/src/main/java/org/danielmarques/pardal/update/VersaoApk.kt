package org.danielmarques.pardal.update

/** Uma release do GitHub, só com o que interessa para achar o APK. */
data class ReleaseGitHub(val tag: String, val urlApk: String?)

/**
 * Escolha da versão do app entre as releases do repositório.
 *
 * Não usa a marca "latest" do GitHub: a base de radares e as cópias das fontes
 * também são releases, e qualquer uma delas pode ficar com a marca.
 */
object VersaoApk {

    private val TAG_DE_VERSAO = Regex("""v\d+(\.\d+)*""")

    /** A maior versão `v*` que tem APK, ou null se não houver nenhuma. */
    fun maisNova(releases: List<ReleaseGitHub>): ReleaseGitHub? =
        releases
            .filter { TAG_DE_VERSAO.matches(it.tag) && !it.urlApk.isNullOrEmpty() }
            .maxWithOrNull { a, b -> compara(numero(a.tag), numero(b.tag)) }

    fun numero(tag: String): String = tag.removePrefix("v")

    /** Compara "1.2.10" com "1.2.9" numericamente, não como texto. */
    fun compara(a: String, b: String): Int {
        val x = a.split('.').mapNotNull { it.toIntOrNull() }
        val y = b.split('.').mapNotNull { it.toIntOrNull() }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }
}
