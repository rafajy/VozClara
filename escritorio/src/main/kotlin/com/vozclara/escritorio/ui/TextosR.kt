package com.vozclara.escritorio.ui

import androidx.compose.runtime.Composable
import com.vozclara.escritorio.recursos.TablaR
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Textos a partir de los enteros R.string.x / R.plurals.x del código compartido con Android. */
@Composable fun textoR(id: Int, vararg args: Any): String = stringResource(TablaR.string[id], *args)
@Composable fun pluralR(id: Int, cantidad: Int, vararg args: Any): String = pluralStringResource(TablaR.plurals[id], cantidad, *args)
suspend fun textoRAsync(id: Int, vararg args: Any): String = getString(TablaR.string[id], *args)
suspend fun pluralRAsync(id: Int, cantidad: Int, vararg args: Any): String = getPluralString(TablaR.plurals[id], cantidad, *args)
