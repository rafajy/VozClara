package com.vozclara.app.di

import android.content.Context
import androidx.room.Room
import com.vozclara.app.datos.bd.AudioDao
import com.vozclara.app.datos.bd.BaseDatos
import com.vozclara.app.datos.bd.GestionDao
import com.vozclara.app.datos.bd.MarcadorDao
import com.vozclara.app.datos.bd.TrabajoDao
import com.vozclara.app.datos.bd.TranscripcionDao
import com.vozclara.app.datos.bd.UsoDao
import com.vozclara.app.datos.bd.Migraciones
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object ModuloDatos {
    @Provides @Singleton
    fun baseDatos(@ApplicationContext contexto: Context): BaseDatos =
        Room.databaseBuilder(contexto, BaseDatos::class.java, BaseDatos.NOMBRE)
            .addMigrations(*Migraciones.TODAS)
            .build()

    @Provides
    fun audioDao(bd: BaseDatos): AudioDao = bd.audioDao()

    @Provides
    fun marcadorDao(bd: BaseDatos): MarcadorDao = bd.marcadorDao()

    @Provides
    fun gestionDao(bd: BaseDatos): GestionDao = bd.gestionDao()

    @Provides
    fun transcripcionDao(bd: BaseDatos): TranscripcionDao = bd.transcripcionDao()

    @Provides
    fun hablanteDao(bd: BaseDatos): com.vozclara.app.datos.bd.HablanteDao = bd.hablanteDao()

    @Provides
    fun trabajoDao(bd: BaseDatos): TrabajoDao = bd.trabajoDao()

    @Provides
    fun usoDao(bd: BaseDatos): UsoDao = bd.usoDao()

    @Provides
    fun tratamientoDao(bd: BaseDatos): com.vozclara.app.datos.bd.TratamientoDao = bd.tratamientoDao()

    @Provides
    fun resumenDao(bd: BaseDatos): com.vozclara.app.datos.bd.ResumenDao = bd.resumenDao()

    @Provides
    fun busquedaDao(bd: BaseDatos): com.vozclara.app.datos.bd.BusquedaDao = bd.busquedaDao()

    @Provides
    fun chatDao(bd: BaseDatos): com.vozclara.app.datos.bd.ChatDao = bd.chatDao()
}
