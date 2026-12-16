package com.vozclara.app

import com.vozclara.app.datos.bd.Migraciones
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** El SQL de la migración manual v8→v9 debe coincidir con lo que Room espera (app/schemas/…/9.json). */
class MigracionTest {
    @Test fun sql8a9CoincideConElEsquema9() {
        val bd = Json.parseToJsonElement(File("schemas/com.vozclara.app.datos.bd.BaseDatos/9.json").readText())
            .jsonObject.getValue("database").jsonObject
        val sql = Migraciones.SQL_8_9.toSet()
        for (e in bd.getValue("entities").jsonArray.map { it.jsonObject }) {
            val tabla = e.getValue("tableName").jsonPrimitive.content
            if (tabla !in setOf("audio_fts", "segmento_fts", "resumen_fts", "mensaje_chat")) continue
            val esperado = buildList {
                add(e.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", tabla))
                e["indices"]?.jsonArray?.forEach { add(it.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", tabla)) }
                e["contentSyncTriggers"]?.jsonArray?.forEach { add(it.jsonPrimitive.content) }
            }
            esperado.forEach { assertTrue("Falta en SQL_8_9: $it", it in sql) }
            if (tabla.endsWith("_fts")) assertTrue(sql.any { it.contains("`$tabla`(`$tabla`) VALUES('rebuild')") })
        }
    }
}
