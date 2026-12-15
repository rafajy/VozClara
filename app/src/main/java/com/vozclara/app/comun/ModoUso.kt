package com.vozclara.app.comun

/** Modo de uso global (docs/01_ESPECIFICACION.md §0.1). */
enum class ModoUso { SIMPLE, MEDIO, AVANZADO }

/** Tema de la app (Ajustes › Apariencia). */
enum class TemaApp { SISTEMA, CLARO, OSCURO }

/** true si el modo actual es al menos [minimo] (Simple < Medio < Avanzado). */
fun ModoUso.alMenos(minimo: ModoUso): Boolean = ordinal >= minimo.ordinal
