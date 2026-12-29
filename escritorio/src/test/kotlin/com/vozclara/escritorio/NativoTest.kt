package com.vozclara.escritorio

import com.vozclara.escritorio.sistema.Arranque
import com.vozclara.nativo.Dsp
import com.vozclara.nativo.Nativo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** La biblioteca nativa x86_64 (whisper.cpp + DSP) se carga y responde en el PC. */
class NativoTest {
    @Test fun seCargaYResponde() {
        Arranque.prepararNativo()
        assertTrue(Nativo.disponible(), "No se cargó libvozclara_nativo.so")
        assertEquals(5, Nativo.sumar(2, 3))
        assertTrue(Nativo.version().isNotBlank())
    }
}
