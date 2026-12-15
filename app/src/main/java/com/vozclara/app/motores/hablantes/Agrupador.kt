package com.vozclara.app.motores.hablantes

import kotlin.math.sqrt

/**
 * Agrupamiento jerárquico aglomerativo por enlace medio con distancia coseno (lógica pura, con tests).
 * Se usa en lugar del agrupamiento interno de sherpa-onnx porque permite rango mín–máx y, con los audios de
 * prueba, separa mejor voces parecidas (docs/DECISIONES.md, fase 08).
 */
object Agrupador {

    fun normalizar(v: FloatArray): FloatArray {
        var s = 0.0
        for (x in v) s += x * x
        val n = sqrt(s).toFloat()
        return if (n > 0f) FloatArray(v.size) { v[it] / n } else v.copyOf()
    }

    fun similitud(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in 0 until minOf(a.size, b.size)) s += a[i] * b[i]
        return s
    }

    /** Centroide normalizado de varios vectores normalizados. */
    fun centroide(vs: List<FloatArray>): FloatArray {
        if (vs.isEmpty()) return FloatArray(0)
        val c = FloatArray(vs[0].size)
        for (v in vs) for (i in c.indices) c[i] += v[i]
        return normalizar(c)
    }

    /**
     * Etiqueta cada vector (normalizado) con su grupo, numerados 0..k-1 por orden de primera aparición.
     * - [numFijo]: exactamente ese número (o menos si no hay tantos vectores).
     * - si no: se une mientras la distancia media sea ≤ [umbral]; el número resultante se ajusta a [minimo, maximo].
     */
    fun agrupar(
        vectores: List<FloatArray>, umbral: Float, numFijo: Int? = null, minimo: Int? = null, maximo: Int? = null,
        maxVectores: Int = MAX_VECTORES,
    ): IntArray {
        // Audios muy largos: la matriz de distancias es n×n (2.000 → 16 MB). Por encima se promedian huellas
        // consecutivas (de k en k), se agrupan esas y cada ventana hereda el grupo de su bloque.
        if (vectores.size > maxVectores) {
            val k = (vectores.size + maxVectores - 1) / maxVectores
            val bloques = vectores.chunked(k).map { normalizar(centroide(it)) }
            val e = agrupar(bloques, umbral, numFijo, minimo, maximo, maxVectores)
            return IntArray(vectores.size) { e[it / k] }
        }
        val n = vectores.size
        if (n == 0) return IntArray(0)
        if (n == 1) return IntArray(1)
        val objetivo: Int? = when {
            numFijo != null -> numFijo.coerceIn(1, n)
            minimo != null || maximo != null -> {
                val k = contar(ejecutar(vectores, umbral, null))
                k.coerceIn(minimo ?: 1, (maximo ?: n).coerceAtLeast(minimo ?: 1)).coerceAtMost(n).takeIf { it != k }
            }
            else -> null
        }
        return renumerar(ejecutar(vectores, umbral, objetivo))
    }

    /** Máximo de huellas que se agrupan una a una (memoria de la matriz de distancias). */
    const val MAX_VECTORES = 2_000

    private fun contar(etiquetas: IntArray) = etiquetas.distinct().size

    private fun renumerar(e: IntArray): IntArray {
        val mapa = HashMap<Int, Int>()
        return IntArray(e.size) { mapa.getOrPut(e[it]) { mapa.size } }
    }

    /** Une hasta que la distancia mínima supere [umbral] (si [objetivo] es null) o queden [objetivo] grupos. */
    private fun ejecutar(v: List<FloatArray>, umbral: Float, objetivo: Int?): IntArray {
        val n = v.size
        val d = Array(n) { FloatArray(n) }
        for (i in 0 until n) for (j in i + 1 until n) {
            val x = 1f - similitud(v[i], v[j]); d[i][j] = x; d[j][i] = x
        }
        val tam = IntArray(n) { 1 }
        val activo = BooleanArray(n) { true }
        val grupo = IntArray(n) { it }
        val vecino = IntArray(n)
        val dv = FloatArray(n)
        fun recalcular(i: Int) {
            var mejor = -1; var md = Float.MAX_VALUE
            for (k in 0 until n) if (k != i && activo[k] && d[i][k] < md) { md = d[i][k]; mejor = k }
            vecino[i] = mejor; dv[i] = md
        }
        for (i in 0 until n) recalcular(i)
        var activos = n
        while (activos > 1) {
            var i = -1; var md = Float.MAX_VALUE
            for (k in 0 until n) if (activo[k] && vecino[k] >= 0 && dv[k] < md) { md = dv[k]; i = k }
            if (i < 0) break
            if (objetivo == null && md > umbral) break
            if (objetivo != null && activos <= objetivo) break
            val j = vecino[i]
            for (k in 0 until n) if (activo[k] && k != i && k != j) {
                val x = (tam[i] * d[i][k] + tam[j] * d[j][k]) / (tam[i] + tam[j])
                d[i][k] = x; d[k][i] = x
            }
            tam[i] += tam[j]; activo[j] = false; activos--
            for (k in 0 until n) if (grupo[k] == j) grupo[k] = i
            recalcular(i)
            for (k in 0 until n) if (activo[k] && k != i && (vecino[k] == i || vecino[k] == j)) recalcular(k)
        }
        return grupo
    }

    /**
     * Empareja grupos con voces conocidas: cada voz, con el grupo más parecido si la similitud llega a [minimo]
     * (de mayor a menor similitud; una voz por grupo). Devuelve grupo → id de la voz.
     */
    fun emparejar(centroides: List<FloatArray>, conocidas: List<Pair<Long, FloatArray>>, minimo: Float = SIMILITUD_CONOCIDA): Map<Int, Long> {
        val pares = ArrayList<Triple<Int, Long, Float>>()
        for ((g, c) in centroides.withIndex()) for ((id, e) in conocidas) {
            if (c.size != e.size) continue
            val s = similitud(c, e)
            if (s >= minimo) pares += Triple(g, id, s)
        }
        val res = HashMap<Int, Long>()
        val usadas = HashSet<Long>()
        for ((g, id, _) in pares.sortedByDescending { it.third }) {
            if (g in res || id in usadas) continue
            res[g] = id; usadas += id
        }
        return res
    }

    /** Similitud mínima con una voz conocida (las mismas voces dan ≥ 0,8; voces distintas parecidas ≈ 0,65). */
    const val SIMILITUD_CONOCIDA = 0.7f
}
